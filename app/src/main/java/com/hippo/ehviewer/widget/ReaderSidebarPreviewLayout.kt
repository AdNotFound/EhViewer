/*
 * Copyright 2026 AdNotFound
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
package com.hippo.ehviewer.widget

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout
import com.hippo.ehviewer.R
import com.hippo.ehviewer.util.ReaderSidebarLayoutUtils

class ReaderSidebarPreviewLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {
    var isDoublePageMode = false
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
            }
        }

    var isHorizontalStrip = false
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
            }
        }

    private lateinit var primarySlot: View
    private lateinit var secondarySlot: View
    private lateinit var primaryImage: ReaderSidebarThumb
    private lateinit var secondaryImage: ReaderSidebarThumb
    private lateinit var leadingSpace: View
    private lateinit var trailingSpace: View
    private lateinit var imageGap: View

    override fun onFinishInflate() {
        super.onFinishInflate()
        primarySlot = findViewById(R.id.image_slot)
        secondarySlot = findViewById(R.id.image_secondary_slot)
        primaryImage = findViewById(R.id.image)
        secondaryImage = findViewById(R.id.image_secondary)
        leadingSpace = findViewById(R.id.image_leading_space)
        trailingSpace = findViewById(R.id.image_trailing_space)
        imageGap = findViewById(R.id.image_gap)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (isHorizontalStrip) {
            val contentHeight = (MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom).coerceAtLeast(0)
            val layout = ReaderSidebarLayoutUtils.calculateHorizontal(
                height = contentHeight,
                gap = imageGap.layoutParams.width,
                primaryAspect = primaryImage.aspect,
                secondaryAspect = secondaryImage.aspect.takeIf { secondarySlot.visibility != GONE },
            )
            setChildWidth(primarySlot, layout.primaryWidth)
            setChildWidth(secondarySlot, layout.secondaryWidth)
            setChildWidth(leadingSpace, 0)
            setChildWidth(trailingSpace, 0)
            val width = resolveSize(layout.width + paddingLeft + paddingRight, widthMeasureSpec)
            super.onMeasure(
                MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(layout.height + paddingTop + paddingBottom, MeasureSpec.EXACTLY),
            )
            return
        }
        val contentWidth = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
        val layout = ReaderSidebarLayoutUtils.calculate(
            width = contentWidth,
            gap = imageGap.layoutParams.width,
            isDoublePageMode = isDoublePageMode,
            primaryAspect = primaryImage.aspect,
            secondaryAspect = secondaryImage.aspect.takeIf { secondarySlot.visibility != GONE },
        )
        setChildWidth(primarySlot, layout.primaryWidth)
        setChildWidth(secondarySlot, layout.secondaryWidth)
        setChildWidth(leadingSpace, layout.leadingSpace)
        setChildWidth(trailingSpace, layout.trailingSpace)
        val height = resolveSize(layout.height + paddingTop + paddingBottom, heightMeasureSpec)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
    }

    private fun setChildWidth(view: View, width: Int) {
        // Measurement consumes these params immediately; avoid requesting another layout here.
        (view.layoutParams as LayoutParams).apply {
            this.width = width
            weight = 0f
        }
    }
}
