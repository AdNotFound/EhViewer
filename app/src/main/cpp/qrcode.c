/*
 * Copyright 2025 EhViewer
 *
 * This file is part of EhViewer
 *
 * EhViewer is free software: you can redistribute it and/or
 * modify it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * EhViewer is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License
 * for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * EhViewer. If not, see <https://www.gnu.org/licenses/>.
 */

#include <jni.h>
#include <android/bitmap.h>
#include <limits.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include "quirc.h"

#define SMALL_IMAGE_MAX_SIDE 600
#define SMALL_IMAGE_MAX_PIXELS ((size_t)600U * 600U)
#define LARGE_1X_FALLBACK_MAX_PIXELS ((size_t)1600U * 1600U)
#define COLOR_PIXEL_DIFF_THRESHOLD 48U
#define COLOR_PIXEL_MIN_COUNT 64U

/*
 * Geometric sanity gate for fallback DATA_ECC / FORMAT_ECC detections.
 * Full QUIRC_SUCCESS passes unconditionally; ECC-failed candidates must form
 * a convex, near-square quadrilateral inside the scanned image bounds to
 * reject distorted false grids from periodic manga textures/wallpapers.
 */
static int is_valid_qr_quad(const struct quirc_code *code, int scan_w, int scan_h) {
    int margin_x = scan_w / 16 + 8;
    int margin_y = scan_h / 16 + 8;
    int64_t vx[4], vy[4], esq[4];

    for (int k = 0; k < 4; k++) {
        int x = code->corners[k].x;
        int y = code->corners[k].y;
        if (x < -margin_x || x > scan_w + margin_x ||
            y < -margin_y || y > scan_h + margin_y) {
            return 0;
        }
        int nx = code->corners[(k + 1) & 3].x;
        int ny = code->corners[(k + 1) & 3].y;
        vx[k] = (int64_t)(nx - x);
        vy[k] = (int64_t)(ny - y);
        esq[k] = vx[k] * vx[k] + vy[k] * vy[k];
        if (esq[k] < 64) {
            return 0;
        }
    }

    int sign = 0;
    int64_t emax = esq[0];
    int64_t emin = esq[0];
    for (int k = 0; k < 4; k++) {
        if (esq[k] > emax) emax = esq[k];
        if (esq[k] < emin) emin = esq[k];

        int nk = (k + 1) & 3;
        int64_t cross = vx[k] * vy[nk] - vy[k] * vx[nk];
        if (cross == 0) {
            return 0;
        }
        int s = (cross > 0) ? 1 : -1;
        if (sign == 0) {
            sign = s;
        } else if (s != sign) {
            return 0;
        }

        /* Interior angle within ~54..126 deg (cos^2(theta) <= 0.35); swept on the
         * 2861-image bench: tighter limits lose curved/damaged true codes whose
         * ECC already failed, looser ones stop rejecting texture phantoms. */
        double dot = (double)(vx[k] * vx[nk] + vy[k] * vy[nk]);
        if (dot * dot * 100.0 > (double)esq[k] * (double)esq[nk] * 35.0) {
            return 0;
        }
    }

    /* Side ratio <= 2.20 (2.20^2 = 4.84) */
    if ((double)emax * 100.0 > (double)emin * 484.0) {
        return 0;
    }

    int64_t d0x = (int64_t)(code->corners[2].x - code->corners[0].x);
    int64_t d0y = (int64_t)(code->corners[2].y - code->corners[0].y);
    int64_t d1x = (int64_t)(code->corners[3].x - code->corners[1].x);
    int64_t d1y = (int64_t)(code->corners[3].y - code->corners[1].y);
    int64_t d0 = d0x * d0x + d0y * d0y;
    int64_t d1 = d1x * d1x + d1y * d1y;
    int64_t dmax = d0 > d1 ? d0 : d1;
    int64_t dmin = d0 < d1 ? d0 : d1;
    /* Diagonal ratio <= 1.80 (1.80^2 = 3.24) */
    if (dmin < 64 || (double)dmax * 100.0 > (double)dmin * 324.0) {
        return 0;
    }

    return 1;
}

static inline int qr_cell(const struct quirc_code *code, int x, int y) {
    int i = y * code->size + x;
    return (code->cell_bitmap[i >> 3] >> (i & 7)) & 1;
}

/*
 * Verify intrinsic QR structural invariants on ECC-failed candidates:
 * 1) Horizontal/vertical timing patterns (row 6 / col 6, modules 8..size-9)
 *    must alternate dark/light (1, 0, 1, 0, ...) with >= timing_pct% match.
 * 2) White 1-module separators bordering the three 7x7 finder patterns
 *    must be light (0) with >= sep_pct% match.
 */
static int has_valid_qr_structure(const struct quirc_code *code, int timing_pct, int sep_pct) {
    int n = code->size;
    if (n < 21 || n > 177 || ((n - 17) & 3) != 0) {
        return 0;
    }

    int t_total = 0;
    int t_match = 0;
    for (int i = 8; i < n - 8; i++) {
        int expected = (i & 1) == 0 ? 1 : 0;
        if (qr_cell(code, i, 6) == expected) t_match++;
        if (qr_cell(code, 6, i) == expected) t_match++;
        t_total += 2;
    }
    if (t_total == 0 || t_match * 100 < t_total * timing_pct) {
        return 0;
    }

    int s_total = 0;
    int s_light = 0;
    for (int i = 0; i < 8; i++) {
        /* Top-left finder separator: row 7 (x=0..7) and col 7 (y=0..6) */
        if (qr_cell(code, i, 7) == 0) s_light++;
        s_total++;
        if (i < 7) {
            if (qr_cell(code, 7, i) == 0) s_light++;
            s_total++;
        }
        /* Top-right finder separator: row 7 (x=n-8..n-1) and col n-8 (y=0..6) */
        if (qr_cell(code, n - 8 + i, 7) == 0) s_light++;
        s_total++;
        if (i < 7) {
            if (qr_cell(code, n - 8, i) == 0) s_light++;
            s_total++;
        }
        /* Bottom-left finder separator: row n-8 (x=0..7) and col 7 (y=n-7..n-1) */
        if (qr_cell(code, i, n - 8) == 0) s_light++;
        s_total++;
        if (i < 7) {
            if (qr_cell(code, 7, n - 7 + i) == 0) s_light++;
            s_total++;
        }
    }
    if (s_light * 100 < s_total * sep_pct) {
        return 0;
    }

    return 1;
}

static int check_qr_ex(struct quirc *qr, int scan_w, int scan_h, int relaxed_ecc) {
    int count = quirc_count(qr);
    for (int i = 0; i < count; i++) {
        struct quirc_code code;
        struct quirc_data data;
        quirc_extract(qr, i, &code);
        quirc_decode_error_t err = quirc_decode(&code, &data);
        if (err == QUIRC_SUCCESS) {
            return 1;
        }
        if ((err == QUIRC_ERROR_DATA_ECC ||
             (relaxed_ecc && err == QUIRC_ERROR_FORMAT_ECC)) &&
            is_valid_qr_quad(&code, scan_w, scan_h) &&
            (relaxed_ecc || has_valid_qr_structure(&code, 70, 75))) {
            return 1;
        }
    }
    return 0;
}

static uint8_t *build_half_luma(
    const uint8_t *src,
    int width,
    int height,
    size_t stride,
    int format,
    int *out_sw,
    int *out_sh
) {
    int sw = width / 2;
    int sh = height / 2;
    if (sw < 1) sw = 1;
    if (sh < 1) sh = 1;
    if ((size_t)sw > SIZE_MAX / (size_t)sh) {
        return NULL;
    }
    uint8_t *half = (uint8_t *)malloc((size_t)sw * (size_t)sh);
    if (!half) {
        return NULL;
    }

    if (format == ANDROID_BITMAP_FORMAT_RGBA_8888) {
        if (width >= 2 && height >= 2) {
#if defined(__BYTE_ORDER__) && (__BYTE_ORDER__ == __ORDER_LITTLE_ENDIAN__)
            if ((((uintptr_t)src | stride) & 3U) == 0U) {
                for (int y = 0; y < sh; y++) {
                    const uint32_t * restrict u0 = (const uint32_t *)(src + (size_t)(y * 2) * stride);
                    const uint32_t * restrict u1 = (const uint32_t *)(src + (size_t)(y * 2 + 1) * stride);
                    uint8_t * restrict dst = half + (size_t)y * (size_t)sw;
                    for (int x = 0; x < sw; x++) {
                        uint32_t a = u0[x * 2];
                        uint32_t b = u0[x * 2 + 1];
                        uint32_t c = u1[x * 2];
                        uint32_t d = u1[x * 2 + 1];
                        uint32_t sr = (a & 0xFFU) + (b & 0xFFU) + (c & 0xFFU) + (d & 0xFFU);
                        uint32_t sg = ((a >> 8) & 0xFFU) + ((b >> 8) & 0xFFU) + ((c >> 8) & 0xFFU) + ((d >> 8) & 0xFFU);
                        uint32_t sb = ((a >> 16) & 0xFFU) + ((b >> 16) & 0xFFU) + ((c >> 16) & 0xFFU) + ((d >> 16) & 0xFFU);
                        dst[x] = (uint8_t)((77U * sr + 150U * sg + 29U * sb + 512U) >> 10);
                    }
                }
            } else
#endif
            {
                for (int y = 0; y < sh; y++) {
                    const uint8_t * restrict r0 = src + (size_t)(y * 2) * stride;
                    const uint8_t * restrict r1 = r0 + stride;
                    uint8_t * restrict dst = half + (size_t)y * (size_t)sw;
                    for (int x = 0; x < sw; x++) {
                        const uint8_t *p0 = r0 + (size_t)x * 8U;
                        const uint8_t *p1 = r1 + (size_t)x * 8U;
                        uint32_t sr = (uint32_t)p0[0] + p0[4] + p1[0] + p1[4];
                        uint32_t sg = (uint32_t)p0[1] + p0[5] + p1[1] + p1[5];
                        uint32_t sb = (uint32_t)p0[2] + p0[6] + p1[2] + p1[6];
                        dst[x] = (uint8_t)((77U * sr + 150U * sg + 29U * sb + 512U) >> 10);
                    }
                }
            }
        } else {
            for (int y = 0; y < sh; y++) {
                int sy0 = y * 2;
                if (sy0 >= height) sy0 = height - 1;
                int sy1 = (sy0 + 1 < height) ? (sy0 + 1) : sy0;
                const uint8_t *r0 = src + (size_t)sy0 * stride;
                const uint8_t *r1 = src + (size_t)sy1 * stride;
                uint8_t *dst = half + (size_t)y * (size_t)sw;
                for (int x = 0; x < sw; x++) {
                    int sx0 = x * 2;
                    if (sx0 >= width) sx0 = width - 1;
                    int sx1 = (sx0 + 1 < width) ? (sx0 + 1) : sx0;
                    const uint8_t *p00 = r0 + (size_t)sx0 * 4U;
                    const uint8_t *p01 = r0 + (size_t)sx1 * 4U;
                    const uint8_t *p10 = r1 + (size_t)sx0 * 4U;
                    const uint8_t *p11 = r1 + (size_t)sx1 * 4U;
                    uint32_t sr = (uint32_t)p00[0] + p01[0] + p10[0] + p11[0];
                    uint32_t sg = (uint32_t)p00[1] + p01[1] + p10[1] + p11[1];
                    uint32_t sb = (uint32_t)p00[2] + p01[2] + p10[2] + p11[2];
                    dst[x] = (uint8_t)((77U * sr + 150U * sg + 29U * sb + 512U) >> 10);
                }
            }
        }
    } else if (format == ANDROID_BITMAP_FORMAT_RGB_565) {
        for (int y = 0; y < sh; y++) {
            int sy0 = y * 2;
            if (sy0 >= height) sy0 = height - 1;
            int sy1 = (sy0 + 1 < height) ? (sy0 + 1) : sy0;
            const uint16_t *r0 = (const uint16_t *)(src + (size_t)sy0 * stride);
            const uint16_t *r1 = (const uint16_t *)(src + (size_t)sy1 * stride);
            uint8_t *dst = half + (size_t)y * (size_t)sw;
            for (int x = 0; x < sw; x++) {
                int sx0 = x * 2;
                if (sx0 >= width) sx0 = width - 1;
                int sx1 = (sx0 + 1 < width) ? (sx0 + 1) : sx0;
                uint16_t a = r0[sx0], b = r0[sx1], c = r1[sx0], d = r1[sx1];
                uint32_t sr = (((a >> 11) + (b >> 11) + (c >> 11) + (d >> 11)) << 3);
                uint32_t sg = ((((a >> 5) & 0x3f) + ((b >> 5) & 0x3f) + ((c >> 5) & 0x3f) + ((d >> 5) & 0x3f)) << 2);
                uint32_t sb = (((a & 0x1f) + (b & 0x1f) + (c & 0x1f) + (d & 0x1f)) << 3);
                dst[x] = (uint8_t)((77U * sr + 150U * sg + 29U * sb + 512U) >> 10);
            }
        }
    } else {
        free(half);
        return NULL;
    }

    *out_sw = sw;
    *out_sh = sh;
    return half;
}

static uint8_t *build_luma(
    const uint8_t *src,
    int width,
    int height,
    size_t stride,
    int format,
    uint8_t *out_min_y,
    uint8_t *out_max_y,
    int *out_has_color
) {
    if (width <= 0 || height <= 0 || (size_t)width > SIZE_MAX / (size_t)height) {
        return NULL;
    }
    size_t total = (size_t)width * (size_t)height;
    uint8_t *luma = (uint8_t *)malloc(total);
    if (!luma) {
        return NULL;
    }

    uint8_t min_y = 255;
    uint8_t max_y = 0;
    size_t color_count = 0;

    if (format == ANDROID_BITMAP_FORMAT_RGBA_8888) {
        if (out_min_y && out_max_y) {
            for (int y = 0; y < height; y++) {
                const uint8_t * restrict row = src + (size_t)y * stride;
                uint8_t * restrict dst_y = luma + (size_t)y * (size_t)width;
                for (int x = 0; x < width; x++) {
                    const uint8_t *p = row + (size_t)x * 4U;
                    uint8_t yv = (uint8_t)((77U * p[0] + 150U * p[1] + 29U * p[2]) >> 8);
                    dst_y[x] = yv;
                    if (yv < min_y) min_y = yv;
                    if (yv > max_y) max_y = yv;
                }
            }
        } else {
            for (int y = 0; y < height; y++) {
                const uint8_t * restrict row = src + (size_t)y * stride;
                uint8_t * restrict dst_y = luma + (size_t)y * (size_t)width;
                if (out_has_color && color_count < COLOR_PIXEL_MIN_COUNT) {
                    for (int x = 0; x < width; x++) {
                        const uint8_t *p = row + (size_t)x * 4U;
                        uint32_t r = p[0], g = p[1], b = p[2];
                        dst_y[x] = (uint8_t)((77U * r + 150U * g + 29U * b) >> 8);
                        uint32_t mn = r < g ? r : g;
                        if (b < mn) mn = b;
                        uint32_t mx = r > g ? r : g;
                        if (b > mx) mx = b;
                        if (mx - mn >= COLOR_PIXEL_DIFF_THRESHOLD) {
                            color_count++;
                        }
                    }
                } else {
                    for (int x = 0; x < width; x++) {
                        const uint8_t *p = row + (size_t)x * 4U;
                        dst_y[x] = (uint8_t)((77U * p[0] + 150U * p[1] + 29U * p[2]) >> 8);
                    }
                }
            }
        }
    } else if (format == ANDROID_BITMAP_FORMAT_RGB_565) {
        for (int y = 0; y < height; y++) {
            const uint16_t *row = (const uint16_t *)(src + (size_t)y * stride);
            uint8_t *dst_y = luma + (size_t)y * (size_t)width;
            if (out_has_color && color_count < COLOR_PIXEL_MIN_COUNT) {
                for (int x = 0; x < width; x++) {
                    uint16_t p = row[x];
                    uint32_t r = (uint32_t)((p >> 11) << 3);
                    uint32_t g = (uint32_t)(((p >> 5) & 0x3f) << 2);
                    uint32_t b = (uint32_t)((p & 0x1f) << 3);
                    uint8_t yv = (uint8_t)((77U * r + 150U * g + 29U * b) >> 8);
                    dst_y[x] = yv;
                    if (yv < min_y) min_y = yv;
                    if (yv > max_y) max_y = yv;
                    uint32_t mn = r < g ? r : g;
                    if (b < mn) mn = b;
                    uint32_t mx = r > g ? r : g;
                    if (b > mx) mx = b;
                    if (mx - mn >= COLOR_PIXEL_DIFF_THRESHOLD) {
                        color_count++;
                    }
                }
            } else {
                for (int x = 0; x < width; x++) {
                    uint16_t p = row[x];
                    uint32_t r = (uint32_t)((p >> 11) << 3);
                    uint32_t g = (uint32_t)(((p >> 5) & 0x3f) << 2);
                    uint32_t b = (uint32_t)((p & 0x1f) << 3);
                    uint8_t yv = (uint8_t)((77U * r + 150U * g + 29U * b) >> 8);
                    dst_y[x] = yv;
                    if (yv < min_y) min_y = yv;
                    if (yv > max_y) max_y = yv;
                }
            }
        }
    } else {
        free(luma);
        return NULL;
    }

    if (out_min_y) *out_min_y = min_y;
    if (out_max_y) *out_max_y = max_y;
    if (out_has_color) *out_has_color = (color_count >= COLOR_PIXEL_MIN_COUNT);
    return luma;
}

/*
 * Lazily extracts min(R, G, B) directly into quirc's image buffer so colored QR
 * fallback requires zero extra heap allocation and zero work when earlier passes hit.
 */
static int scan_min_rgb_lazy(
    JNIEnv *env,
    jobject bitmap,
    struct quirc *qr,
    int width,
    int height,
    size_t stride,
    int format,
    int relaxed_ecc
) {
    void *pixels = NULL;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) < 0) {
        return 0;
    }

    int w, h;
    uint8_t *gray = quirc_begin(qr, &w, &h);
    const uint8_t *src = (const uint8_t *)pixels;

    if (format == ANDROID_BITMAP_FORMAT_RGBA_8888) {
        for (int y = 0; y < height; y++) {
            const uint8_t *row = src + (size_t)y * stride;
            uint8_t *dst = gray + (size_t)y * (size_t)width;
            for (int x = 0; x < width; x++) {
                const uint8_t *p = row + (size_t)x * 4U;
                uint8_t mn = p[0] < p[1] ? p[0] : p[1];
                if (p[2] < mn) mn = p[2];
                dst[x] = mn;
            }
        }
    } else if (format == ANDROID_BITMAP_FORMAT_RGB_565) {
        for (int y = 0; y < height; y++) {
            const uint16_t *row = (const uint16_t *)(src + (size_t)y * stride);
            uint8_t *dst = gray + (size_t)y * (size_t)width;
            for (int x = 0; x < width; x++) {
                uint16_t p = row[x];
                uint32_t r = (uint32_t)((p >> 11) << 3);
                uint32_t g = (uint32_t)(((p >> 5) & 0x3f) << 2);
                uint32_t b = (uint32_t)((p & 0x1f) << 3);
                uint32_t mn = r < g ? r : g;
                if (b < mn) mn = b;
                dst[x] = (uint8_t)mn;
            }
        }
    } else {
        AndroidBitmap_unlockPixels(env, bitmap);
        return 0;
    }

    AndroidBitmap_unlockPixels(env, bitmap);
    quirc_end(qr);
    return check_qr_ex(qr, width, height, relaxed_ecc);
}

static uint8_t scan_buf_otsu_and_get_inv_th(struct quirc *qr, const uint8_t *buf, size_t total) {
    int w, h;
    uint8_t *gray = quirc_begin(qr, &w, &h);
    memcpy(gray, buf, total);
    uint8_t inv_th = 0;
    quirc_end_with_inv_threshold(qr, &inv_th);
    return inv_th;
}

static void scan_buf_inverted_th(struct quirc *qr, const uint8_t * restrict buf, size_t total, uint8_t inv_th) {
    int w, h;
    uint8_t * restrict gray = quirc_begin(qr, &w, &h);
    /* (255 - buf[i]) < inv_th  <=>  buf[i] > 255 - inv_th */
    uint8_t cutoff = (uint8_t)(255U - (unsigned int)inv_th);
    for (size_t i = 0; i < total; i++) {
        gray[i] = (uint8_t)(buf[i] > cutoff);
    }
    quirc_end_binarized(qr);
}

static void fill_gray_half_box(struct quirc *qr, const uint8_t * restrict base_gray, int width, int height) {
    int w, h;
    uint8_t * restrict gray = quirc_begin(qr, &w, &h);

    if (width >= 2 && height >= 2) {
        for (int y = 0; y < h; y++) {
            const uint8_t * restrict row0 = base_gray + (size_t)(y * 2) * (size_t)width;
            const uint8_t * restrict row1 = row0 + (size_t)width;
            uint8_t * restrict dst_row = gray + (size_t)y * (size_t)w;
            for (int x = 0; x < w; x++) {
                size_t sx = (size_t)x * 2U;
                dst_row[x] = (uint8_t)(((unsigned int)row0[sx] + row0[sx + 1] + row1[sx] + row1[sx + 1] + 2U) >> 2);
            }
        }
    } else {
        for (int y = 0; y < h; y++) {
            int sy0 = y * 2;
            if (sy0 >= height) sy0 = height - 1;
            int sy1 = (sy0 + 1 < height) ? (sy0 + 1) : sy0;
            const uint8_t *row0 = base_gray + (size_t)sy0 * (size_t)width;
            const uint8_t *row1 = base_gray + (size_t)sy1 * (size_t)width;
            uint8_t *dst_row = gray + (size_t)y * (size_t)w;
            for (int x = 0; x < w; x++) {
                int sx0 = x * 2;
                if (sx0 >= width) sx0 = width - 1;
                int sx1 = (sx0 + 1 < width) ? (sx0 + 1) : sx0;
                dst_row[x] = (uint8_t)(((unsigned int)row0[sx0] + row0[sx1] + row1[sx0] + row1[sx1] + 2U) >> 2);
            }
        }
    }
    quirc_end(qr);
}

/*
 * Pure-C 8x8 block local adaptive binarizer (ZXing HybridBinarizer style).
 * Computes per-8x8-block black points with flat-region smoothing and 5x5 block
 * neighborhood averaging. Runs normal (<= th) pass and optionally reuses the
 * same threshold grid for inverted (> th) pass. Falls back to global Otsu if
 * the image is smaller than 40x40 or allocation fails.
 */
static int scan_buf_local_avg_ex(
    struct quirc *qr,
    const uint8_t * restrict gray,
    int w,
    int h,
    int try_invert,
    int relaxed_ecc
) {
    if (w < 40 || h < 40) {
        size_t count = (size_t)w * (size_t)h;
        uint8_t inv_th = scan_buf_otsu_and_get_inv_th(qr, gray, count);
        if (check_qr_ex(qr, w, h, relaxed_ecc)) return 1;
        if (!try_invert) return 0;
        scan_buf_inverted_th(qr, gray, count, inv_th);
        return check_qr_ex(qr, w, h, relaxed_ecc);
    }

    int bw = (w + 7) >> 3;
    int bh = (h + 7) >> 3;
    size_t bcount = (size_t)bw * (size_t)bh;
    uint8_t *bp = (uint8_t *)malloc(bcount);
    uint8_t *th_grid = (uint8_t *)malloc(bcount);
    if (!bp || !th_grid) {
        free(bp);
        free(th_grid);
        size_t count = (size_t)w * (size_t)h;
        uint8_t inv_th = scan_buf_otsu_and_get_inv_th(qr, gray, count);
        if (check_qr_ex(qr, w, h, relaxed_ecc)) return 1;
        if (!try_invert) return 0;
        scan_buf_inverted_th(qr, gray, count, inv_th);
        return check_qr_ex(qr, w, h, relaxed_ecc);
    }

    int max_x = w - 8;
    int max_y = h - 8;
    for (int by = 0; by < bh; by++) {
        int y0 = by << 3;
        if (y0 > max_y) y0 = max_y;
        uint8_t *bp_row = bp + (size_t)by * (size_t)bw;
        for (int bx = 0; bx < bw; bx++) {
            int x0 = bx << 3;
            if (x0 > max_x) x0 = max_x;
            uint32_t sum = 0;
            uint8_t mn = 255, mx = 0;
            for (int dy = 0; dy < 8; dy++) {
                const uint8_t *row = gray + (size_t)(y0 + dy) * (size_t)w + x0;
                for (int dx = 0; dx < 8; dx++) {
                    uint8_t v = row[dx];
                    sum += v;
                    if (v < mn) mn = v;
                    if (v > mx) mx = v;
                }
            }
            uint32_t avg = sum >> 6;
            if ((uint32_t)(mx - mn) <= 24U) {
                avg = (uint32_t)mn >> 1;
                if (by > 0 && bx > 0) {
                    uint32_t nb = ((uint32_t)bp[(size_t)(by - 1) * (size_t)bw + bx] +
                                   2U * (uint32_t)bp_row[bx - 1] +
                                   (uint32_t)bp[(size_t)(by - 1) * (size_t)bw + bx - 1]) >> 2;
                    if ((uint32_t)mn < nb) {
                        avg = nb;
                    }
                }
            }
            bp_row[bx] = (uint8_t)avg;
        }
    }

    for (int by = 0; by < bh; by++) {
        int cy = by < 2 ? 2 : (by > bh - 3 ? bh - 3 : by);
        uint8_t *trow = th_grid + (size_t)by * (size_t)bw;
        for (int bx = 0; bx < bw; bx++) {
            int cx = bx < 2 ? 2 : (bx > bw - 3 ? bw - 3 : bx);
            uint32_t tsum = 0;
            for (int oy = -2; oy <= 2; oy++) {
                const uint8_t *br = bp + (size_t)(cy + oy) * (size_t)bw + (cx - 2);
                tsum += br[0] + br[1] + br[2] + br[3] + br[4];
            }
            trow[bx] = (uint8_t)((tsum * 5243U) >> 17);
        }
    }
    free(bp);

    /* Pass 1: normal (dark <= th) */
    uint8_t * restrict dst = quirc_begin(qr, NULL, NULL);
    for (int by = 0; by < bh; by++) {
        int y0 = by << 3;
        int y1 = y0 + 8;
        if (y1 > h) y1 = h;
        const uint8_t *trow = th_grid + (size_t)by * (size_t)bw;
        for (int y = y0; y < y1; y++) {
            const uint8_t * restrict sr = gray + (size_t)y * (size_t)w;
            uint8_t * restrict dr = dst + (size_t)y * (size_t)w;
            int full_bw = w >> 3;
            for (int bx = 0; bx < full_bw; bx++) {
                uint8_t th = trow[bx];
                const uint8_t * restrict s8 = sr + (bx << 3);
                uint8_t * restrict d8 = dr + (bx << 3);
                for (int dx = 0; dx < 8; dx++) {
                    d8[dx] = (uint8_t)(s8[dx] <= th);
                }
            }
            if ((full_bw << 3) < w) {
                uint8_t th = trow[full_bw];
                for (int x = full_bw << 3; x < w; x++) {
                    dr[x] = (uint8_t)(sr[x] <= th);
                }
            }
        }
    }
    quirc_end_binarized(qr);
    if (check_qr_ex(qr, w, h, relaxed_ecc)) {
        free(th_grid);
        return 1;
    }

    if (!try_invert) {
        free(th_grid);
        return 0;
    }

    /* Pass 2: inverted (bright > th) reusing th_grid */
    dst = quirc_begin(qr, NULL, NULL);
    for (int by = 0; by < bh; by++) {
        int y0 = by << 3;
        int y1 = y0 + 8;
        if (y1 > h) y1 = h;
        const uint8_t *trow = th_grid + (size_t)by * (size_t)bw;
        for (int y = y0; y < y1; y++) {
            const uint8_t * restrict sr = gray + (size_t)y * (size_t)w;
            uint8_t * restrict dr = dst + (size_t)y * (size_t)w;
            int full_bw = w >> 3;
            for (int bx = 0; bx < full_bw; bx++) {
                uint8_t th = trow[bx];
                const uint8_t * restrict s8 = sr + (bx << 3);
                uint8_t * restrict d8 = dr + (bx << 3);
                for (int dx = 0; dx < 8; dx++) {
                    d8[dx] = (uint8_t)(s8[dx] > th);
                }
            }
            if ((full_bw << 3) < w) {
                uint8_t th = trow[full_bw];
                for (int x = full_bw << 3; x < w; x++) {
                    dr[x] = (uint8_t)(sr[x] > th);
                }
            }
        }
    }
    free(th_grid);
    quirc_end_binarized(qr);
    return check_qr_ex(qr, w, h, relaxed_ecc);
}

static void scan_buf_fixed_th(struct quirc *qr, const uint8_t * restrict buf, size_t total, uint8_t th) {
    int w, h;
    uint8_t * restrict gray = quirc_begin(qr, &w, &h);
    for (size_t i = 0; i < total; i++) {
        gray[i] = (uint8_t)(buf[i] < th);
    }
    quirc_end_binarized(qr);
}

/* Division-free exact midpoint 2x bilinear upscale (preserves exact source pixels on even coords) */
static void build_2x_midpoint(const uint8_t *src, int width, int height, uint8_t *dst) {
    int dw = width * 2;
    for (int y = 0; y < height; y++) {
        const uint8_t *r0 = src + (size_t)y * (size_t)width;
        const uint8_t *r1 = src + (size_t)(y + 1 < height ? y + 1 : height - 1) * (size_t)width;
        uint8_t *d0 = dst + (size_t)(y * 2) * (size_t)dw;
        uint8_t *d1 = d0 + (size_t)dw;
        for (int x = 0; x < width - 1; x++) {
            unsigned int a = r0[x], b = r0[x + 1];
            unsigned int c = r1[x], d = r1[x + 1];
            d0[x * 2]     = (uint8_t)a;
            d0[x * 2 + 1] = (uint8_t)((a + b + 1U) >> 1);
            d1[x * 2]     = (uint8_t)((a + c + 1U) >> 1);
            d1[x * 2 + 1] = (uint8_t)((a + b + c + d + 2U) >> 2);
        }
        unsigned int a = r0[width - 1], c = r1[width - 1];
        d0[(width - 1) * 2]     = (uint8_t)a;
        d0[(width - 1) * 2 + 1] = (uint8_t)a;
        d1[(width - 1) * 2]     = (uint8_t)((a + c + 1U) >> 1);
        d1[(width - 1) * 2 + 1] = (uint8_t)((a + c + 1U) >> 1);
    }
}

/* Streaming fallback used only if temporary up2x buffer allocation fails */
static void fill_gray_2x_stream(struct quirc *qr, const uint8_t *base_gray, int width, int height, int invert, int th) {
    int w, h;
    uint8_t *gray = quirc_begin(qr, &w, &h);
    build_2x_midpoint(base_gray, width, height, gray);
    size_t total = (size_t)w * (size_t)h;
    if (th >= 0) {
        uint8_t t = (uint8_t)th;
        for (size_t i = 0; i < total; i++) {
            gray[i] = (gray[i] < t) ? 1 : 0;
        }
        quirc_end_binarized(qr);
        return;
    } else if (invert) {
        for (size_t i = 0; i < total; i++) {
            gray[i] = (uint8_t)(255U - gray[i]);
        }
    }
    quirc_end(qr);
}

JNIEXPORT jboolean JNICALL
Java_com_hippo_ehviewer_jni_QrCodeKt_hasQrCode(JNIEnv *env, jclass clazz, jobject bitmap) {
    (void)clazz;
    AndroidBitmapInfo info;
    void *pixels;

    if (AndroidBitmap_getInfo(env, bitmap, &info) < 0) {
        return JNI_FALSE;
    }
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 && info.format != ANDROID_BITMAP_FORMAT_RGB_565) {
        return JNI_FALSE;
    }
    if (info.width == 0 || info.height == 0 || info.width > INT_MAX || info.height > INT_MAX) {
        return JNI_FALSE;
    }
    int width = (int)info.width;
    int height = (int)info.height;
    if ((size_t)width > SIZE_MAX / (size_t)height) {
        return JNI_FALSE;
    }
    size_t bpp = (info.format == ANDROID_BITMAP_FORMAT_RGBA_8888) ? 4U : 2U;
    size_t stride = (size_t)info.stride;
    if ((size_t)width > SIZE_MAX / bpp || stride < (size_t)width * bpp) {
        return JNI_FALSE;
    }
    size_t pixel_count = (size_t)width * (size_t)height;

    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) < 0) {
        return JNI_FALSE;
    }

    int is_small = (width < SMALL_IMAGE_MAX_SIDE || height < SMALL_IMAGE_MAX_SIDE) &&
                   pixel_count <= SMALL_IMAGE_MAX_PIXELS;

    /* Very large / very tall images (>1600^2): direct 0.5x luma extraction (1/4 memory, zero full-res buffer) */
    if (!is_small && pixel_count > LARGE_1X_FALLBACK_MAX_PIXELS) {
        int sw = 0, sh = 0;
        uint8_t *half_gray = build_half_luma(
            (const uint8_t *)pixels, width, height, stride, info.format, &sw, &sh);
        AndroidBitmap_unlockPixels(env, bitmap);
        if (!half_gray) {
            return JNI_FALSE;
        }
        struct quirc *qr = quirc_new();
        if (!qr) {
            free(half_gray);
            return JNI_FALSE;
        }
        jboolean found = JNI_FALSE;
        size_t half_count = (size_t)sw * (size_t)sh;
        if (quirc_resize(qr, sw, sh) >= 0) {
            uint8_t inv_th = scan_buf_otsu_and_get_inv_th(qr, half_gray, half_count);
            if (check_qr_ex(qr, sw, sh, 0)) {
                found = JNI_TRUE;
            } else {
                scan_buf_inverted_th(qr, half_gray, half_count, inv_th);
                if (check_qr_ex(qr, sw, sh, 0)) {
                    found = JNI_TRUE;
                }
            }
        }
        quirc_destroy(qr);
        free(half_gray);
        return found;
    }

    uint8_t min_y = 255, max_y = 0;
    int has_color = 1;
    uint8_t *base_gray = build_luma(
        (const uint8_t *)pixels, width, height, stride, info.format,
        is_small ? &min_y : NULL, is_small ? &max_y : NULL,
        is_small ? NULL : &has_color);
    AndroidBitmap_unlockPixels(env, bitmap);
    if (!base_gray) {
        return JNI_FALSE;
    }

    struct quirc *qr = quirc_new();
    if (!qr) {
        free(base_gray);
        return JNI_FALSE;
    }

    jboolean found = JNI_FALSE;

    if (is_small) {
        /* 1.0x local adaptive (normal + inverted) + min_rgb before 2.0x resize */
        if (quirc_resize(qr, width, height) >= 0) {
            if (scan_buf_local_avg_ex(qr, base_gray, width, height, 1, 1)) {
                found = JNI_TRUE;
                goto cleanup;
            }
            if (scan_min_rgb_lazy(env, bitmap, qr, width, height, stride, info.format, 1)) {
                found = JNI_TRUE;
                goto cleanup;
            }
        }

        /* 2.0x midpoint bilinear upscale: local adaptive (normal only) + fixed thresholds */
        if (width <= INT_MAX / 2 && height <= INT_MAX / 2 &&
            quirc_resize(qr, width * 2, height * 2) >= 0) {
            static const uint8_t ths[] = {50, 85, 115, 145, 170};
            size_t total2x = pixel_count * 4U;
            uint8_t *up2x = (uint8_t *)malloc(total2x);
            if (up2x) {
                build_2x_midpoint(base_gray, width, height, up2x);
                if (scan_buf_local_avg_ex(qr, up2x, width * 2, height * 2, 0, 1)) { free(up2x); found = JNI_TRUE; goto cleanup; }
                for (size_t t = 0; t < sizeof(ths) / sizeof(ths[0]); t++) {
                    if (min_y >= ths[t] || max_y < ths[t]) continue;
                    scan_buf_fixed_th(qr, up2x, total2x, ths[t]);
                    if (check_qr_ex(qr, width * 2, height * 2, 1)) { free(up2x); found = JNI_TRUE; goto cleanup; }
                }
                free(up2x);
            } else {
                for (size_t t = 0; t < sizeof(ths) / sizeof(ths[0]); t++) {
                    if (min_y >= ths[t] || max_y < ths[t]) continue;
                    fill_gray_2x_stream(qr, base_gray, width, height, 0, (int)ths[t]);
                    if (check_qr_ex(qr, width * 2, height * 2, 1)) { found = JNI_TRUE; goto cleanup; }
                }
            }
        }
    } else {
        /* Large / tall image strategy (<= 1600^2): 0.5x fast path first, then 1.0x fallback */
        int sw = width / 2;
        int sh = height / 2;
        if (sw < 1) sw = 1;
        if (sh < 1) sh = 1;
        if (quirc_resize(qr, sw, sh) >= 0) {
            fill_gray_half_box(qr, base_gray, width, height);
            if (check_qr_ex(qr, sw, sh, 0)) { found = JNI_TRUE; goto cleanup; }
        }

        if (quirc_resize(qr, width, height) >= 0) {
            if (scan_buf_local_avg_ex(qr, base_gray, width, height, 1, 0)) {
                found = JNI_TRUE;
                goto cleanup;
            }
            if (has_color && scan_min_rgb_lazy(env, bitmap, qr, width, height, stride, info.format, 0)) {
                found = JNI_TRUE;
                goto cleanup;
            }
        }
    }

cleanup:
    quirc_destroy(qr);
    free(base_gray);
    return found;
}
