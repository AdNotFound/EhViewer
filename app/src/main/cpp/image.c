/*
 * Copyright 2022 Tarsin Norbin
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

#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include <android/bitmap.h>
#include <android/data_space.h>
#include <android/log.h>

#include <GLES3/gl3.h>
#include <jni.h>

#define TAG "ImageDecoder_wrapper"

#include "ehviewer.h"

#define IMAGE_TILE_MAX_SIZE (512 * 512)

static char tile_buffer[IMAGE_TILE_MAX_SIZE * 8];

// Sized internal formats such as GL_RGBA8 are not part of OpenGL ES 2.0
static bool is_es3_context() {
    static int cached = -1;
    if (cached < 0) {
        const char *version = (const char *) glGetString(GL_VERSION);
        cached = version != NULL && strstr(version, "OpenGL ES 3") != NULL;
    }
    return cached;
}

bool copy_pixels(const void *src, int src_w, int src_h, size_t src_stride, int src_x, int src_y,
                 void *dst, int dst_w, int dst_h, int dst_x, int dst_y,
                 int width, int height, int stride) {
    int left;
    int line;
    size_t line_stride;
    size_t src_pos;
    size_t dst_pos;
    size_t dst_blank_length;

    // Sanitize
    if (src_x < 0) {
        width -= src_x;
        dst_x -= src_x;
        src_x = 0;
    }
    if (dst_x < 0) {
        width -= dst_x;
        src_x -= dst_x;
        dst_x = 0;
    }
    if (width <= 0) {
        return false;
    }
    if (src_y < 0) {
        height -= src_y;
        dst_y -= src_y;
        src_y = 0;
    }
    if (dst_y < 0) {
        height -= dst_y;
        src_y -= dst_y;
        dst_y = 0;
    }
    if (height <= 0) {
        return false;
    }
    left = src_x + width - src_w;
    if (left > 0) {
        width -= left;
    }
    left = dst_x + width - dst_w;
    if (left > 0) {
        width -= left;
    }
    if (width <= 0) {
        return false;
    }
    left = src_y + height - src_h;
    if (left > 0) {
        height -= left;
    }
    left = dst_y + height - dst_h;
    if (left > 0) {
        height -= left;
    }
    if (height <= 0) {
        return false;
    }

    // Init
    line_stride = (size_t) width * (size_t) stride;
    if ((size_t) src_x * (size_t) stride + line_stride > src_stride) {
        return false;
    }
    const uint8_t *src_bytes = (const uint8_t *) src;
    uint8_t *dst_bytes = (uint8_t *) dst;
    src_pos = (size_t) src_y * src_stride + (size_t) src_x * (size_t) stride;
    dst_pos = 0;

    dst_blank_length = ((size_t) dst_y * (size_t) dst_w + (size_t) dst_x) * (size_t) stride;

    // First line
    dst_pos += dst_blank_length;
    memcpy(dst_bytes + dst_pos, src_bytes + src_pos, line_stride);
    dst_pos += line_stride;
    src_pos += src_stride;

    // Other lines
    dst_blank_length = (size_t) (dst_w - width) * (size_t) stride;
    for (line = 1; line < height; line++) {
        dst_pos += dst_blank_length;
        memcpy(dst_bytes + dst_pos, src_bytes + src_pos, line_stride);
        dst_pos += line_stride;
        src_pos += src_stride;
    }

    return true;
}

JNIEXPORT void JNICALL
Java_com_hippo_ehviewer_jni_ImageKt_nativeTexImage(JNIEnv *env, jclass clazz, jobject bitmap, jboolean init,
                                          jint offset_x, jint offset_y, jint width, jint height) {
    if (width <= 0 || height <= 0 || (int64_t) width * height > IMAGE_TILE_MAX_SIZE)
        return;
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) < 0)
        return;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 &&
        info.format != ANDROID_BITMAP_FORMAT_RGBA_F16) {
        __android_log_print(ANDROID_LOG_WARN, TAG,
                            "nativeTexImage: unsupported bitmap format %d, tile not uploaded",
                            info.format);
        return;
    }
    void *pixels = NULL;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) < 0 || !pixels)
        return;
    bool is_f16 = info.format == ANDROID_BITMAP_FORMAT_RGBA_F16;
    int stride = is_f16 ? 8 : 4;
    memset(tile_buffer, 0, (size_t) width * (size_t) height * (size_t) stride);
    copy_pixels(pixels, (int) info.width, (int) info.height, (size_t) info.stride,
                offset_x, offset_y, tile_buffer, width, height, 0, 0, width, height, stride);
    AndroidBitmap_unlockPixels(env, bitmap);
    GLint internal_format = is_f16 ? GL_RGBA16F : (is_es3_context() ? GL_RGBA8 : GL_RGBA);
    if (init) {
        glTexImage2D(GL_TEXTURE_2D, 0, internal_format, width, height, 0, GL_RGBA,
                     is_f16 ? GL_HALF_FLOAT : GL_UNSIGNED_BYTE, tile_buffer);
    } else {
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_RGBA,
                        is_f16 ? GL_HALF_FLOAT : GL_UNSIGNED_BYTE, tile_buffer);
    }
}
