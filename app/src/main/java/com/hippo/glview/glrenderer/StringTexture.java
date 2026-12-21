/*
 * Copyright (C) 2010 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.hippo.glview.glrenderer;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint.FontMetricsInt;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;

// StringTexture is a texture shows the content of a specified String.
//
// To create a StringTexture, use the newInstance() method and specify
// the String, the font size, and the color.
public class StringTexture extends CanvasTexture {
    private static final int MULTILINE_SHADOW_PADDING = 4;
    private static final float MULTILINE_SPACING_MULT = 1.2f;
    private static final int MULTILINE_COMPACT_LINE_THRESHOLD = 3;
    private static final float MULTILINE_COMPACT_TEXT_SCALE = 0.75f;

    private final String mText;
    private final TextPaint mPaint;
    private final FontMetricsInt mMetrics;
    private final StaticLayout mLayout;
    private final float mLayoutOffsetX;
    private final float mLayoutOffsetY;

    private StringTexture(String text, TextPaint paint,
                          FontMetricsInt metrics, int width, int height) {
        super(width, height);
        mText = text;
        mPaint = paint;
        mMetrics = metrics;
        mLayout = null;
        mLayoutOffsetX = 0f;
        mLayoutOffsetY = 0f;
    }

    private StringTexture(StaticLayout layout, float offsetX, float offsetY,
                          int width, int height) {
        super(width, height);
        mText = null;
        mPaint = null;
        mMetrics = null;
        mLayout = layout;
        mLayoutOffsetX = offsetX;
        mLayoutOffsetY = offsetY;
    }

    public static TextPaint getDefaultPaint(float textSize, int color) {
        TextPaint paint = new TextPaint();
        paint.setTextSize(textSize);
        paint.setAntiAlias(true);
        paint.setColor(color);
        paint.setShadowLayer(2f, 0f, 0f, Color.BLACK);
        return paint;
    }

    public static StringTexture newInstance(
            String text, float textSize, int color) {
        return newInstance(text, getDefaultPaint(textSize, color));
    }

    public static StringTexture newInstance(
            String text, float textSize, int color,
            float lengthLimit, boolean isBold) {
        return newInstance(text, textSize, color, lengthLimit, isBold, 1);
    }

    public static StringTexture newInstance(
            String text, float textSize, int color,
            float lengthLimit, boolean isBold, int maxLines) {
        if (text == null) {
            text = "";
        }
        TextPaint paint = getDefaultPaint(textSize, color);
        if (isBold) {
            paint.setTypeface(Typeface.defaultFromStyle(Typeface.BOLD));
        }
        if (maxLines > 1 && lengthLimit > 0) {
            int maxWidth = Math.max(1, (int) Math.floor(lengthLimit));
            StaticLayout layout = buildMultilineLayout(text, paint, maxWidth, maxLines);
            if (layout.getLineCount() >= MULTILINE_COMPACT_LINE_THRESHOLD) {
                paint.setTextSize(textSize * MULTILINE_COMPACT_TEXT_SCALE);
                layout = buildMultilineLayout(text, paint, maxWidth, maxLines);
            }
            int lineCount = layout.getLineCount();
            float maxLineWidth = 0f;
            for (int i = 0; i < lineCount; i++) {
                maxLineWidth = Math.max(maxLineWidth, layout.getLineWidth(i));
            }
            int contentWidth = Math.min(maxWidth, Math.max(1, (int) Math.ceil(maxLineWidth)));
            int textureWidth = contentWidth + MULTILINE_SHADOW_PADDING * 2;
            int textureHeight = Math.max(1, layout.getHeight() + MULTILINE_SHADOW_PADDING * 2);
            float offsetX = (textureWidth - maxWidth) / 2f;
            return new StringTexture(layout, offsetX, MULTILINE_SHADOW_PADDING, textureWidth, textureHeight);
        }
        if (lengthLimit > 0) {
            text = TextUtils.ellipsize(
                    text, paint, lengthLimit, TextUtils.TruncateAt.END).toString();
        }
        return newInstance(text, paint);
    }

    private static StaticLayout buildMultilineLayout(
            String text, TextPaint paint, int maxWidth, int maxLines) {
        return StaticLayout.Builder
                .obtain(text, 0, text.length(), paint, maxWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setLineSpacing(0f, MULTILINE_SPACING_MULT)
                .setIncludePad(true)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setMaxLines(maxLines)
                .build();
    }

    private static StringTexture newInstance(String text, TextPaint paint) {
        FontMetricsInt metrics = paint.getFontMetricsInt();
        int width = (int) Math.ceil(paint.measureText(text));
        int height = metrics.bottom - metrics.top;
        // The texture size needs to be at least 1x1.
        if (width <= 0) width = 1;
        if (height <= 0) height = 1;
        return new StringTexture(text, paint, metrics, width, height);
    }

    @Override
    protected void onDraw(Canvas canvas, Bitmap backing) {
        if (mLayout != null) {
            canvas.translate(mLayoutOffsetX, mLayoutOffsetY);
            mLayout.draw(canvas);
        } else {
            canvas.translate(0, -mMetrics.ascent);
            canvas.drawText(mText, 0, 0, mPaint);
        }
    }
}
