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

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs
import kotlin.math.roundToInt

class ReaderSidebarScrollIndicator @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val normalBarWidth = 2.5f * density
    private val draggingBarWidth = 4f * density
    private val minimumThumbLength = 28f * density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val idleColor = context.obtainStyledAttributes(intArrayOf(android.R.attr.colorControlNormal)).let {
        val color = it.getColor(0, 0)
        it.recycle()
        color
    }
    private val activeColor = TypedValue().let { tv ->
        if (context.theme.resolveAttribute(androidx.appcompat.R.attr.colorPrimary, tv, true)) {
            if (tv.resourceId != 0) ContextCompat.getColor(context, tv.resourceId) else tv.data
        } else {
            idleColor
        }
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = idleColor
        alpha = 0
    }

    var isHorizontal: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var isReversedHorizontal: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private var recyclerView: RecyclerView? = null
    private var isDragging = false
    private var isListScrolling = false
    private var downCoord = 0f
    private var isDragPending = false
    private var lastScrubbedPosition = RecyclerView.NO_POSITION
    private var barAlpha = 0f
    private var fadeAnimator: ValueAnimator? = null

    private val hideRunnable = Runnable {
        if (!isDragging && !isListScrolling) {
            animateAlphaTo(0f, FADE_OUT_DURATION_MS)
        }
    }

    var onDragStateChanged: ((isDragging: Boolean) -> Unit)? = null
    var onScrubPositionChanged: ((position: Int, thumbCenterCoord: Float) -> Unit)? = null

    private val scrollListener = object : RecyclerView.OnScrollListener() {
        override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
            isListScrolling = newState != RecyclerView.SCROLL_STATE_IDLE
            if (isListScrolling) {
                showBar()
            } else {
                scheduleHide()
            }
        }

        override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
            val delta = if (isHorizontal) dx else dy
            if (delta != 0) {
                showBar()
                if (!isListScrolling && !isDragging) {
                    scheduleHide()
                }
            }
            postInvalidateOnAnimation()
        }
    }
    private val layoutListener = OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> invalidate() }

    init {
        isClickable = true
        isFocusable = false
    }

    fun bind(view: RecyclerView) {
        removeListeners()
        recyclerView = view
        if (isAttachedToWindow) addListeners()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        addListeners()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(hideRunnable)
        fadeAnimator?.cancel()
        fadeAnimator = null
        removeListeners()
        super.onDetachedFromWindow()
    }

    private fun addListeners() {
        recyclerView?.addOnScrollListener(scrollListener)
        recyclerView?.addOnLayoutChangeListener(layoutListener)
    }

    private fun removeListeners() {
        recyclerView?.removeOnScrollListener(scrollListener)
        recyclerView?.removeOnLayoutChangeListener(layoutListener)
    }

    private fun showBar(targetAlpha: Float = IDLE_ALPHA.toFloat()) {
        removeCallbacks(hideRunnable)
        if (barAlpha < targetAlpha) {
            animateAlphaTo(targetAlpha, FADE_IN_DURATION_MS)
        } else if (barAlpha > targetAlpha && !isDragging) {
            animateAlphaTo(targetAlpha, FADE_IN_DURATION_MS)
        } else {
            invalidate()
        }
    }

    private fun scheduleHide() {
        removeCallbacks(hideRunnable)
        if (!isDragging && !isListScrolling && barAlpha > 0f) {
            postDelayed(hideRunnable, AUTO_HIDE_DELAY_MS)
        }
    }

    private fun animateAlphaTo(target: Float, durationMs: Long) {
        fadeAnimator?.cancel()
        if (abs(barAlpha - target) < 0.5f) {
            barAlpha = target
            invalidate()
            return
        }
        fadeAnimator = ValueAnimator.ofFloat(barAlpha, target).apply {
            duration = durationMs
            addUpdateListener { anim ->
                barAlpha = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun scrollRange(view: RecyclerView): Int =
        if (isHorizontal) view.computeHorizontalScrollRange() else view.computeVerticalScrollRange()

    private fun scrollExtent(view: RecyclerView): Int =
        if (isHorizontal) view.computeHorizontalScrollExtent() else view.computeVerticalScrollExtent()

    private fun scrollOffset(view: RecyclerView): Int =
        if (isHorizontal) view.computeHorizontalScrollOffset() else view.computeVerticalScrollOffset()

    private fun trackLength(): Int = if (isHorizontal) width else height

    private fun computeThumbStart(track: Int, thumbLen: Float, offset: Int, range: Int, extent: Int): Float {
        val progress = offset.toFloat() / (range - extent)
        val visualProgress = if (isHorizontal && isReversedHorizontal) 1f - progress else progress
        return (track - thumbLen) * visualProgress
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val view = recyclerView ?: return
        val alphaInt = barAlpha.roundToInt().coerceIn(0, 255)
        if (alphaInt <= 0 && !isDragging) return
        val range = scrollRange(view)
        val extent = scrollExtent(view)
        val track = trackLength()
        if (extent <= 0 || range <= extent || track <= 0) return

        val thumbLen = (track.toFloat() * extent / range).coerceIn(
            minimumThumbLength.coerceAtMost(track.toFloat()),
            track.toFloat(),
        )
        val offset = scrollOffset(view).coerceIn(0, range - extent)
        val start = computeThumbStart(track, thumbLen, offset, range, extent)

        paint.color = if (isDragging) activeColor else idleColor
        paint.alpha = if (isDragging) DRAGGING_ALPHA else alphaInt
        val thickness = if (isDragging) draggingBarWidth else normalBarWidth
        val radius = thickness / 2f

        if (isHorizontal) {
            val top = (height - thickness) / 2f
            canvas.drawRoundRect(start, top, start + thumbLen, top + thickness, radius, radius, paint)
        } else {
            val left = (width - thickness) / 2f
            canvas.drawRoundRect(left, start, left + thickness, start + thumbLen, radius, radius, paint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val view = recyclerView ?: return super.onTouchEvent(event)
        val adapter = view.adapter ?: return super.onTouchEvent(event)
        val itemCount = adapter.itemCount
        val track = trackLength()
        if (itemCount <= 0 || track <= 0) return super.onTouchEvent(event)

        val coord = if (isHorizontal) event.x else event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downCoord = coord
                lastScrubbedPosition = RecyclerView.NO_POSITION
                val range = scrollRange(view)
                val extent = scrollExtent(view)
                if (extent <= 0 || range <= extent) return false

                showBar()
                val thumbLen = (track.toFloat() * extent / range).coerceIn(
                    minimumThumbLength.coerceAtMost(track.toFloat()),
                    track.toFloat(),
                )
                val offset = scrollOffset(view).coerceIn(0, range - extent)
                val thumbStart = computeThumbStart(track, thumbLen, offset, range, extent)
                val thumbEnd = thumbStart + thumbLen

                val hitPadding = 14f * density
                val isNearThumb = coord in (thumbStart - hitPadding)..(thumbEnd + hitPadding)

                isDragPending = true
                if (isNearThumb) {
                    startDrag()
                    scrollToPositionAt(coord, thumbLen)
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val range = scrollRange(view)
                val extent = scrollExtent(view)
                if (extent <= 0 || range <= extent) return false
                val thumbLen = (track.toFloat() * extent / range).coerceIn(
                    minimumThumbLength.coerceAtMost(track.toFloat()),
                    track.toFloat(),
                )

                if (isDragPending && !isDragging) {
                    if (abs(coord - downCoord) > touchSlop) {
                        startDrag()
                    }
                }

                if (isDragging) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    scrollToPositionAt(coord, thumbLen)
                    return true
                }
            }

            MotionEvent.ACTION_UP -> {
                if (isDragPending && !isDragging) {
                    val range = scrollRange(view)
                    val extent = scrollExtent(view)
                    if (extent > 0 && range > extent) {
                        val thumbLen = (track.toFloat() * extent / range).coerceIn(
                            minimumThumbLength.coerceAtMost(track.toFloat()),
                            track.toFloat(),
                        )
                        scrollToPositionAt(coord, thumbLen)
                    }
                }
                stopDrag()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                stopDrag()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun startDrag() {
        if (!isDragging) {
            isDragging = true
            isDragPending = false
            removeCallbacks(hideRunnable)
            fadeAnimator?.cancel()
            barAlpha = DRAGGING_ALPHA.toFloat()
            parent?.requestDisallowInterceptTouchEvent(true)
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onDragStateChanged?.invoke(true)
            invalidate()
        }
    }

    private fun stopDrag() {
        if (isDragging || isDragPending) {
            val wasDragging = isDragging
            isDragging = false
            isDragPending = false
            lastScrubbedPosition = RecyclerView.NO_POSITION
            parent?.requestDisallowInterceptTouchEvent(false)
            if (wasDragging) {
                barAlpha = IDLE_ALPHA.toFloat()
            }
            onDragStateChanged?.invoke(false)
            invalidate()
            scheduleHide()
        }
    }

    private fun scrollToPositionAt(touchCoord: Float, thumbLen: Float) {
        val view = recyclerView ?: return
        val adapter = view.adapter ?: return
        val itemCount = adapter.itemCount
        if (itemCount <= 0) return

        val scrollable = trackLength().toFloat() - thumbLen
        if (scrollable <= 0f) return

        val clampedStart = (touchCoord - thumbLen / 2f).coerceIn(0f, scrollable)
        val rawRatio = clampedStart / scrollable
        val ratio = if (isHorizontal && isReversedHorizontal) 1f - rawRatio else rawRatio

        val targetPosition = when {
            ratio <= 0.02f -> 0
            ratio >= 0.98f -> itemCount - 1
            else -> (ratio * (itemCount - 1)).roundToInt().coerceIn(0, itemCount - 1)
        }

        val lm = view.layoutManager
        if (lm is LinearLayoutManager) {
            lm.scrollToPositionWithOffset(targetPosition, 0)
        } else {
            view.scrollToPosition(targetPosition)
        }
        val thumbCenter = clampedStart + thumbLen / 2f
        if (targetPosition != lastScrubbedPosition) {
            if (lastScrubbedPosition != RecyclerView.NO_POSITION) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            lastScrubbedPosition = targetPosition
        }
        if (isDragging) {
            onScrubPositionChanged?.invoke(targetPosition, thumbCenter)
        }
        postInvalidateOnAnimation()
    }

    companion object {
        private const val IDLE_ALPHA = 112
        private const val DRAGGING_ALPHA = 235
        private const val AUTO_HIDE_DELAY_MS = 1200L
        private const val FADE_IN_DURATION_MS = 120L
        private const val FADE_OUT_DURATION_MS = 250L
    }
}
