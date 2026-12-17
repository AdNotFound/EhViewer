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
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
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

static int check_qr(struct quirc *qr) {
    int count = quirc_count(qr);
    for (int i = 0; i < count; i++) {
        struct quirc_code code;
        struct quirc_data data;
        quirc_extract(qr, i, &code);
        quirc_decode_error_t err = quirc_decode(&code, &data);
        if (err == QUIRC_SUCCESS || err == QUIRC_ERROR_DATA_ECC || err == QUIRC_ERROR_FORMAT_ECC) {
            return 1;
        }
    }
    return 0;
}

static uint8_t *build_base_gray(const uint8_t *src, int width, int height, int stride, int format) {
    if (width <= 0 || height <= 0 || (size_t)width > SIZE_MAX / (size_t)height) {
        return NULL;
    }
    uint8_t *gray = (uint8_t *)malloc((size_t)width * (size_t)height);
    if (!gray) {
        return NULL;
    }

    if (format == ANDROID_BITMAP_FORMAT_RGBA_8888) {
        for (int y = 0; y < height; y++) {
            const uint8_t *row = src + (size_t)y * (size_t)stride;
            uint8_t *dst = gray + (size_t)y * (size_t)width;
            for (int x = 0; x < width; x++) {
                const uint8_t *p = row + (size_t)x * 4U;
                dst[x] = (uint8_t)((77U * p[0] + 150U * p[1] + 29U * p[2]) >> 8);
            }
        }
    } else if (format == ANDROID_BITMAP_FORMAT_RGB_565) {
        for (int y = 0; y < height; y++) {
            const uint16_t *row = (const uint16_t *)(src + (size_t)y * (size_t)stride);
            uint8_t *dst = gray + (size_t)y * (size_t)width;
            for (int x = 0; x < width; x++) {
                uint16_t p = row[x];
                uint32_t r = (uint32_t)((p >> 11) << 3);
                uint32_t g = (uint32_t)(((p >> 5) & 0x3f) << 2);
                uint32_t b = (uint32_t)((p & 0x1f) << 3);
                dst[x] = (uint8_t)((77U * r + 150U * g + 29U * b) >> 8);
            }
        }
    } else {
        free(gray);
        return NULL;
    }
    return gray;
}

static void fill_gray_half_box(struct quirc *qr, const uint8_t *base_gray, int width, int height, int invert) {
    int w, h;
    uint8_t *gray = quirc_begin(qr, &w, &h);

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
            uint8_t val = (uint8_t)(((unsigned int)row0[sx0] + row0[sx1] + row1[sx0] + row1[sx1] + 2U) >> 2);
            if (invert) val = (uint8_t)(255U - val);
            dst_row[x] = val;
        }
    }
    quirc_end(qr);
}

static void fill_gray_1x(struct quirc *qr, const uint8_t *base_gray, int width, int height, int invert) {
    int w, h;
    uint8_t *gray = quirc_begin(qr, &w, &h);
    size_t total = (size_t)width * (size_t)height;

    if (!invert) {
        memcpy(gray, base_gray, total);
    } else {
        for (size_t i = 0; i < total; i++) {
            gray[i] = (uint8_t)(255U - base_gray[i]);
        }
    }
    quirc_end(qr);
}

static void fill_gray_2x_mode(struct quirc *qr, const uint8_t *base_gray, int width, int height, int invert, int th) {
    int w, h;
    uint8_t *gray = quirc_begin(qr, &w, &h);

    for (int y = 0; y < height; y++) {
        const uint8_t *src_row = base_gray + (size_t)y * (size_t)width;
        uint8_t *dst_row0 = gray + (size_t)(y * 2) * (size_t)w;
        uint8_t *dst_row1 = dst_row0 + (size_t)w;
        for (int x = 0; x < width; x++) {
            uint8_t val = src_row[x];
            if (th >= 0) {
                val = (val < th) ? 0 : 255;
            } else if (invert) {
                val = (uint8_t)(255U - val);
            }
            dst_row0[x * 2] = val;
            dst_row0[x * 2 + 1] = val;
        }
        memcpy(dst_row1, dst_row0, (size_t)w);
    }
    quirc_end(qr);
}

JNIEXPORT jboolean JNICALL
Java_com_hippo_ehviewer_jni_QrCodeKt_hasQrCode(JNIEnv *env, jclass clazz, jobject bitmap) {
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
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) < 0) {
        return JNI_FALSE;
    }

    int width = (int)info.width;
    int height = (int)info.height;
    uint8_t *base_gray = build_base_gray((const uint8_t *)pixels, width, height, (int)info.stride, info.format);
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
    size_t pixel_count = (size_t)width * (size_t)height;

    // Small image / thumbnail strategy: DO NOT downsample, scan 1.0x and upscale 2.0x
    if ((width < SMALL_IMAGE_MAX_SIDE || height < SMALL_IMAGE_MAX_SIDE) &&
        pixel_count <= SMALL_IMAGE_MAX_PIXELS) {
        // Pass 1: 1.0x normal
        if (quirc_resize(qr, width, height) >= 0) {
            fill_gray_1x(qr, base_gray, width, height, 0);
            if (check_qr(qr)) {
                found = JNI_TRUE;
                goto cleanup;
            }
            // Pass 2: 1.0x inverted
            fill_gray_1x(qr, base_gray, width, height, 1);
            if (check_qr(qr)) {
                found = JNI_TRUE;
                goto cleanup;
            }
        }

        // Pass 3: 2.0x NN upscale normal
        if (width <= INT_MAX / 2 && height <= INT_MAX / 2 && quirc_resize(qr, width * 2, height * 2) >= 0) {
            fill_gray_2x_mode(qr, base_gray, width, height, 0, -1);
            if (check_qr(qr)) {
                found = JNI_TRUE;
                goto cleanup;
            }
            // Pass 4: 2.0x NN upscale inverted
            fill_gray_2x_mode(qr, base_gray, width, height, 1, -1);
            if (check_qr(qr)) {
                found = JNI_TRUE;
                goto cleanup;
            }
            // Pass 5: 2.0x with targeted thresholding to overcome Otsu background bias
            int ths[] = {100, 120, 140};
            for (int t = 0; t < 3; t++) {
                fill_gray_2x_mode(qr, base_gray, width, height, 0, ths[t]);
                if (check_qr(qr)) {
                    found = JNI_TRUE;
                    goto cleanup;
                }
            }
        }
    } else {
        // Large image / full page strategy: 0.5x fast path first, then 1.0x fallback
        int sw = width / 2;
        int sh = height / 2;
        if (sw < 1) sw = 1;
        if (sh < 1) sh = 1;
        if (quirc_resize(qr, sw, sh) >= 0) {
            // Normal 0.5x
            fill_gray_half_box(qr, base_gray, width, height, 0);
            if (check_qr(qr)) {
                found = JNI_TRUE;
                goto cleanup;
            }
            // Inverted 0.5x
            fill_gray_half_box(qr, base_gray, width, height, 1);
            if (check_qr(qr)) {
                found = JNI_TRUE;
                goto cleanup;
            }
        }

        // 1.0x Fallback (skip for very large / tall images where 0.5x is already high enough)
        if (pixel_count <= LARGE_1X_FALLBACK_MAX_PIXELS && quirc_resize(qr, width, height) >= 0) {
            fill_gray_1x(qr, base_gray, width, height, 0);
            if (check_qr(qr)) {
                found = JNI_TRUE;
                goto cleanup;
            }
            fill_gray_1x(qr, base_gray, width, height, 1);
            if (check_qr(qr)) {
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
