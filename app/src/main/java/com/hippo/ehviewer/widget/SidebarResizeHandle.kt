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
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.hippo.ehviewer.R
import com.hippo.ehviewer.util.SidebarWidthUtils
import kotlin.math.abs
import kotlin.math.roundToInt

class SidebarResizeHandle(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handleColor = context.obtainStyledAttributes(intArrayOf(android.R.attr.colorControlNormal)).let {
        val color = it.getColor(0, 0)
        it.recycle()
        color
    }
    private val activeHandleColor = TypedValue().let { tv ->
        if (context.theme.resolveAttribute(androidx.appcompat.R.attr.colorPrimary, tv, true)) {
            if (tv.resourceId != 0) ContextCompat.getColor(context, tv.resourceId) else tv.data
        } else {
            handleColor
        }
    }
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downCoord = 0f
    private var startSize = 0
    private var originalPercent = 0
    private var previewPercent = 0
    private var dragging = false
    private var tracking = false
    private var longPressTriggered = false
    private var dialog: AlertDialog? = null
    private var getPercent: () -> Int = { 0 }
    private var getPaneWidth: () -> Int = { 0 }
    private var getAvailableWidth: () -> Int = { 0 }
    private var getDirection: () -> Int = { 1 }
    private var preview: (Int) -> Unit = {}
    private var commit: (Int) -> Unit = {}
    private var percentRange = 0..0
    private var titleRes = 0

    var subtleIdleHandle: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var openDialogOnLongClick: Boolean = false

    var isHorizontalDivider: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val longPressRunnable = Runnable {
        if (tracking && !dragging) {
            longPressTriggered = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            finishTracking()
            showWidthDialog()
        }
    }

    init {
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(R.string.sidebar_resize_handle)
    }

    fun bind(
        @StringRes title: Int,
        range: IntRange,
        percent: () -> Int,
        paneWidth: () -> Int,
        availableWidth: () -> Int,
        direction: () -> Int,
        onPreview: (Int) -> Unit,
        onCommit: (Int) -> Unit,
    ) {
        titleRes = title
        percentRange = range
        getPercent = percent
        getPaneWidth = paneWidth
        getAvailableWidth = availableWidth
        getDirection = direction
        preview = onPreview
        commit = onCommit
        setOnClickListener { showWidthDialog() }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val active = isPressed || isFocused || dragging
        paint.color = if (active && subtleIdleHandle) activeHandleColor else handleColor
        paint.alpha = when {
            active && subtleIdleHandle -> 120
            subtleIdleHandle -> 38
            else -> 50
        }
        if (isHorizontalDivider) {
            val centerY = height / 2f
            canvas.drawRect(0f, centerY - density / 2, width.toFloat(), centerY + density / 2, paint)
            if (!subtleIdleHandle || active) {
                paint.color = if (active && subtleIdleHandle) activeHandleColor else handleColor
                paint.alpha = if (active) 255 else 160
                val centerX = width / 2f
                val halfH = if (subtleIdleHandle) 1.5f * density else 2f * density
                canvas.drawRoundRect(
                    centerX - 24 * density,
                    centerY - halfH,
                    centerX + 24 * density,
                    centerY + halfH,
                    halfH,
                    halfH,
                    paint,
                )
            }
        } else {
            val centerX = width / 2f
            canvas.drawRect(centerX - density / 2, 0f, centerX + density / 2, height.toFloat(), paint)
            if (!subtleIdleHandle || active) {
                paint.color = if (active && subtleIdleHandle) activeHandleColor else handleColor
                paint.alpha = if (active) 255 else 160
                val centerY = height / 2f
                val halfW = if (subtleIdleHandle) 1.5f * density else 2f * density
                canvas.drawRoundRect(
                    centerX - halfW,
                    centerY - 24 * density,
                    centerX + halfW,
                    centerY + 24 * density,
                    halfW,
                    halfW,
                    paint,
                )
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val rawCoord = if (isHorizontalDivider) event.rawY else event.rawX
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downCoord = rawCoord
                startSize = getPaneWidth()
                originalPercent = getPercent()
                previewPercent = originalPercent
                dragging = false
                tracking = true
                longPressTriggered = false
                isPressed = true
                invalidate()
                parent?.requestDisallowInterceptTouchEvent(true)
                if (openDialogOnLongClick) {
                    removeCallbacks(longPressRunnable)
                    postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (tracking) {
                    val delta = rawCoord - downCoord
                    if (!dragging && abs(delta) > touchSlop) {
                        dragging = true
                        removeCallbacks(longPressRunnable)
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        invalidate()
                    }
                    if (dragging) updatePreview(delta)
                }
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressRunnable)
                if (tracking) {
                    if (dragging) {
                        updatePreview(rawCoord - downCoord)
                        commit(previewPercent)
                    } else if (!openDialogOnLongClick && !longPressTriggered) {
                        performClick()
                    }
                }
                finishTracking()
            }

            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                removeCallbacks(longPressRunnable)
                if (tracking && dragging) preview(originalPercent)
                finishTracking()
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    private fun updatePreview(delta: Float) {
        val percent = SidebarWidthUtils.draggedPercent(startSize, delta, getAvailableWidth(), getDirection(), percentRange)
        if (percent != previewPercent) {
            previewPercent = percent
            preview(percent)
        }
    }

    private fun finishTracking() {
        removeCallbacks(longPressRunnable)
        tracking = false
        dragging = false
        isPressed = false
        parent?.requestDisallowInterceptTouchEvent(false)
        invalidate()
    }

    private fun showWidthDialog() {
        if (dialog != null) return
        val original = getPercent()
        var selected = original.coerceIn(percentRange)
        var saved = false
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * density).roundToInt(), (12 * density).roundToInt(), (24 * density).roundToInt(), 0)
        }
        val valueText = TextView(context)
        fun updateLabel() {
            val percent = (getPaneWidth() * 100f / getAvailableWidth().coerceAtLeast(1)).roundToInt()
            valueText.text = context.getString(R.string.sidebar_width_percent, percent)
        }
        val seekBar = SeekBar(context).apply {
            max = percentRange.last - percentRange.first
            progress = selected - percentRange.first
            contentDescription = context.getString(titleRes)
        }
        content.addView(valueText)
        content.addView(seekBar)
        updateLabel()
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                selected = percentRange.first + progress
                preview(selected)
                updateLabel()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
        dialog = AlertDialog.Builder(context)
            .setTitle(titleRes)
            .setView(content)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                saved = true
                commit(selected)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create().also { widthDialog ->
                widthDialog.setOnDismissListener {
                    if (!saved) preview(original)
                    dialog = null
                }
                widthDialog.show()
            }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        if (tracking && dragging) preview(originalPercent)
        finishTracking()
        dialog?.dismiss()
        super.onDetachedFromWindow()
    }
}
