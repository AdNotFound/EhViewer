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

package com.hippo.widget

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.SeekBar
import kotlin.math.abs

/**
 * A [FrameLayout] that wraps its visible child up to a safe fraction of the
 * screen height so dialog action buttons remain visible in portrait, landscape,
 * and split-screen windows.
 *
 * Also supports lightweight horizontal swipe detection with subtle drag
 * feedback via [onHorizontalSwipe] without bringing in ViewPager / TabLayout
 * overhead. Touches that begin on a [SeekBar] are ignored so slider drags are
 * never hijacked.
 */
class MaxHeightFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    /**
     * Invoked with +1 (next tab) or -1 (previous tab), RTL-aware.
     * Return true if the tab changed, false if already at the boundary.
     */
    var onHorizontalSwipe: ((direction: Int) -> Boolean)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val swipeThreshold = (48f * resources.displayMetrics.density).toInt()
    private val maxDragOffset = 36f * resources.displayMetrics.density
    private val snapBackInterpolator = DecelerateInterpolator()
    private var downX = 0f
    private var downY = 0f
    private var isSwiping = false
    private var ignoreSwipe = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val ratio = if (isLandscape) 0.50f else 0.62f
        val screenCap = (resources.displayMetrics.heightPixels * ratio).toInt()
        val specMode = MeasureSpec.getMode(heightMeasureSpec)
        val specSize = MeasureSpec.getSize(heightMeasureSpec)
        val maxHeight = if (specMode != MeasureSpec.UNSPECIFIED && specSize > 0) {
            minOf(screenCap, specSize)
        } else {
            screenCap
        }
        super.onMeasure(
            widthMeasureSpec,
            MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST),
        )
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (onHorizontalSwipe == null) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                isSwiping = false
                ignoreSwipe = hitsVisibleSeekBar(this, ev.x, ev.y)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                isSwiping = false
                ignoreSwipe = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (ignoreSwipe) return false
                val dx = abs(ev.x - downX)
                val dy = abs(ev.y - downY)
                if (dy > touchSlop && dy > dx) {
                    ignoreSwipe = true
                    return false
                }
                if (dx > touchSlop && dx > dy * 1.5f) {
                    isSwiping = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isSwiping = false
                ignoreSwipe = false
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val callback = onHorizontalSwipe ?: return super.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (isSwiping) snapBackVisibleChild()
                isSwiping = false
                ignoreSwipe = true
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!ignoreSwipe && !isSwiping) {
                    val dx = abs(ev.x - downX)
                    val dy = abs(ev.y - downY)
                    if (dy > touchSlop && dy > dx) {
                        ignoreSwipe = true
                    } else if (dx > touchSlop && dx > dy * 1.5f) {
                        isSwiping = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                if (isSwiping) {
                    activeVisibleChild()?.let { child ->
                        child.animate().cancel()
                        child.alpha = 1f
                        child.translationX = ((ev.x - downX) * 0.28f).coerceIn(-maxDragOffset, maxDragOffset)
                    }
                }
                return isSwiping
            }
            MotionEvent.ACTION_UP -> {
                var switched = false
                if (isSwiping) {
                    val dx = ev.x - downX
                    if (abs(dx) >= swipeThreshold) {
                        val isRtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
                        val step = if ((dx < 0f) != isRtl) 1 else -1
                        switched = callback(step)
                    }
                    if (!switched) {
                        snapBackVisibleChild()
                    }
                }
                isSwiping = false
                ignoreSwipe = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (isSwiping) snapBackVisibleChild()
                isSwiping = false
                ignoreSwipe = false
                return true
            }
        }
        return super.onTouchEvent(ev)
    }

    private fun activeVisibleChild(): View? {
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.VISIBLE) return child
        }
        return null
    }

    private fun snapBackVisibleChild() {
        activeVisibleChild()?.let { child ->
            if (child.translationX != 0f || child.alpha != 1f) {
                child.animate()
                    .translationX(0f)
                    .alpha(1f)
                    .setDuration(120L)
                    .setInterpolator(snapBackInterpolator)
                    .start()
            }
        }
    }

    private fun hitsVisibleSeekBar(parent: ViewGroup, x: Float, y: Float): Boolean {
        for (i in parent.childCount - 1 downTo 0) {
            val child = parent.getChildAt(i)
            if (child.visibility != View.VISIBLE) continue
            val childX = x - child.left + parent.scrollX
            val childY = y - child.top + parent.scrollY
            if (childX < 0f || childX >= child.width || childY < 0f || childY >= child.height) {
                continue
            }
            if (child is SeekBar) return true
            if (child is ViewGroup && hitsVisibleSeekBar(child, childX, childY)) return true
        }
        return false
    }
}
