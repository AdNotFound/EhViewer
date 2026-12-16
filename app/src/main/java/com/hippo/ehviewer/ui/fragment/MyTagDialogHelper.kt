/*
 * Copyright 2026 EhViewer Contributors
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
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with EhViewer.
 * If not, see <https://www.gnu.org/licenses/>.
 */
package com.hippo.ehviewer.ui.fragment

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.textfield.TextInputLayout
import com.hippo.ehviewer.R
import com.hippo.ehviewer.client.parser.MyTagsParser
import com.hippo.yorozuya.LayoutUtils
import rikka.core.res.resolveColor

internal object MyTagDialogHelper {
    val PRESET_COLORS = listOf(
        "#009688",
        "#2196F3",
        "#4CAF50",
        "#FF9800",
        "#E91E63",
        "#9C27B0",
        "#F44336",
        "#607D8B",
    )

    fun contrastTextColor(backgroundColor: Int): Int {
        val contrastWithWhite = ColorUtils.calculateContrast(Color.WHITE, backgroundColor)
        return if (contrastWithWhite >= 4.5) Color.WHITE else Color.parseColor("#121212")
    }

    fun setupColorSwatches(
        ctx: Context,
        container: LinearLayout,
        colorEditText: EditText,
        colorInputLayout: TextInputLayout,
        primaryColor: Int,
        dividerColor: Int,
        secondaryTextColor: Int,
    ) {
        container.removeAllViews()
        val swatchSize = LayoutUtils.dp2pix(ctx, 32f)
        val touchSize = LayoutUtils.dp2pix(ctx, 48f)
        val margin = LayoutUtils.dp2pix(ctx, 2f)
        val strokeSelected = LayoutUtils.dp2pix(ctx, 2.5f).coerceAtLeast(2)
        val strokeUnselected = LayoutUtils.dp2pix(ctx, 1.5f).coerceAtLeast(1)

        val entries = listOf("") + PRESET_COLORS
        val swatchHolders = mutableListOf<Pair<String, GradientDrawable>>()

        fun refreshSelection(currentHex: String) {
            val normalized = MyTagsParser.normalizeColor(currentHex)
            for ((hex, bg) in swatchHolders) {
                val isSelected = normalized == hex
                if (hex.isEmpty()) {
                    bg.setColor(Color.TRANSPARENT)
                    bg.setStroke(
                        if (isSelected) strokeSelected else strokeUnselected,
                        if (isSelected) primaryColor else dividerColor,
                    )
                } else {
                    bg.setColor(Color.parseColor(hex))
                    bg.setStroke(
                        if (isSelected) strokeSelected else 0,
                        if (isSelected) primaryColor else Color.TRANSPARENT,
                    )
                }
            }
        }

        for (hex in entries) {
            val wrapper = FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(touchSize, touchSize).apply {
                    marginEnd = margin
                }
                val outValue = android.util.TypedValue()
                ctx.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true)
                if (outValue.resourceId != 0) {
                    setBackgroundResource(outValue.resourceId)
                }
                isClickable = true
                isFocusable = true
                contentDescription = if (hex.isEmpty()) {
                    ctx.getString(R.string.my_tags_color_default)
                } else {
                    hex
                }
            }

            val circle = View(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(swatchSize, swatchSize, Gravity.CENTER)
            }
            val drawable = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
            }
            circle.background = drawable
            wrapper.addView(circle)

            if (hex.isEmpty()) {
                val clearIcon = ImageView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        LayoutUtils.dp2pix(ctx, 18f),
                        LayoutUtils.dp2pix(ctx, 18f),
                        Gravity.CENTER,
                    )
                    setImageDrawable(ContextCompat.getDrawable(ctx, R.drawable.v_close_dark_x24))
                    setColorFilter(secondaryTextColor)
                }
                wrapper.addView(clearIcon)
            }

            swatchHolders.add(hex to drawable)
            wrapper.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                colorInputLayout.error = null
                colorEditText.setText(hex)
                colorEditText.setSelection(hex.length)
                refreshSelection(hex)
            }
            container.addView(wrapper)
        }

        refreshSelection(colorEditText.text?.toString().orEmpty())

        colorEditText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                colorInputLayout.error = null
                refreshSelection(s?.toString().orEmpty())
            }
        })
    }

    fun resolveDividerColor(ctx: Context): Int = ctx.theme.resolveColor(R.attr.dividerColor)
}
