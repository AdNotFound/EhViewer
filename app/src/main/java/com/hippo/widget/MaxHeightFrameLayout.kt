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
import android.view.VelocityTracker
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
 * Also supports lightweight horizontal swipe detection with velocity-aware
 * switching and smooth drag feedback via [onHorizontalSwipe] without bringing
 * in ViewPager / TabLayout overhead. Touches that begin on a [SeekBar] are
 * ignored so slider drags are never hijacked.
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

    /**
     * Optional guard indicating whether swiping in [direction] (+1 next / -1 previous)
     * leads to another tab. Boundary swipes use stronger rubber-band resistance.
     */
    var canSwipeInDirection: ((direction: Int) -> Boolean)? = null

    private val density = resources.displayMetrics.density
    private val viewConfig = ViewConfiguration.get(context)
    private val touchSlop = viewConfig.scaledTouchSlop
    private val swipeThreshold = 44f * density
    private val maxDragOffset = 48f * density
    private val maxBoundaryDragOffset = 20f * density
    private val flingVelocityThreshold = maxOf(
        viewConfig.scaledMinimumFlingVelocity.toFloat() * 3f,
        420f * density,
    )
    private val snapBackInterpolator = DecelerateInterpolator(1.5f)
    private var velocityTracker: VelocityTracker? = null
    private var draggedChild: View? = null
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
                resetVelocityTracker()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(ev) }
                downX = ev.x
                downY = ev.y
                isSwiping = false
                draggedChild = null
                ignoreSwipe = hitsVisibleSeekBar(this, ev.x, ev.y)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                endSwipeState()
                ignoreSwipe = true
            }

            MotionEvent.ACTION_MOVE -> {
                if (ignoreSwipe) return false
                velocityTracker?.addMovement(ev)
                val dx = abs(ev.x - downX)
                val dy = abs(ev.y - downY)
                if (dy > touchSlop && dy > dx) {
                    ignoreSwipe = true
                    resetVelocityTracker()
                    return false
                }
                if (dx > touchSlop && dx > dy * 1.4f) {
                    beginSwipe()
                    return true
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                endSwipeState()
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
                if (isSwiping) snapBackDraggedChild()
                endSwipeState()
                ignoreSwipe = true
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                if (!ignoreSwipe && !isSwiping) {
                    val dx = abs(ev.x - downX)
                    val dy = abs(ev.y - downY)
                    if (dy > touchSlop && dy > dx) {
                        ignoreSwipe = true
                    } else if (dx > touchSlop && dx > dy * 1.4f) {
                        beginSwipe()
                    }
                }
                if (isSwiping) {
                    val child = draggedChild ?: activeVisibleChild()?.also {
                        it.animate().cancel()
                        draggedChild = it
                    }
                    if (child != null) {
                        val rawDx = ev.x - downX
                        val step = directionForDx(rawDx)
                        val canSwipe = canSwipeInDirection?.invoke(step) ?: true
                        if (canSwipe) {
                            val offset = (rawDx * 0.42f).coerceIn(-maxDragOffset, maxDragOffset)
                            val progress = (abs(offset) / maxDragOffset).coerceIn(0f, 1f)
                            child.translationX = offset
                            child.alpha = 1f - progress * 0.42f
                        } else {
                            child.translationX = (rawDx * 0.16f).coerceIn(-maxBoundaryDragOffset, maxBoundaryDragOffset)
                            child.alpha = 1f
                        }
                    }
                }
                return isSwiping
            }

            MotionEvent.ACTION_UP -> {
                var switched = false
                if (isSwiping) {
                    velocityTracker?.let {
                        it.addMovement(ev)
                        it.computeCurrentVelocity(1000)
                    }
                    val vx = velocityTracker?.xVelocity ?: 0f
                    val dx = ev.x - downX
                    val shouldSwitchByDistance = abs(dx) >= swipeThreshold
                    val shouldSwitchByVelocity = abs(dx) > touchSlop &&
                        abs(vx) >= flingVelocityThreshold &&
                        (vx * dx) > 0f
                    if (shouldSwitchByDistance || shouldSwitchByVelocity) {
                        switched = callback(directionForDx(dx))
                    }
                    if (!switched) {
                        snapBackDraggedChild()
                    }
                }
                endSwipeState()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                if (isSwiping) snapBackDraggedChild()
                endSwipeState()
                return true
            }
        }
        return super.onTouchEvent(ev)
    }

    override fun onDetachedFromWindow() {
        resetVelocityTracker()
        draggedChild = null
        super.onDetachedFromWindow()
    }

    private fun beginSwipe() {
        isSwiping = true
        draggedChild = activeVisibleChild()?.also { it.animate().cancel() }
        parent?.requestDisallowInterceptTouchEvent(true)
    }

    private fun directionForDx(dx: Float): Int {
        val isRtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        return if ((dx < 0f) != isRtl) 1 else -1
    }

    private fun endSwipeState() {
        isSwiping = false
        ignoreSwipe = false
        draggedChild = null
        resetVelocityTracker()
    }

    private fun resetVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun activeVisibleChild(): View? {
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.VISIBLE) return child
        }
        return null
    }

    private fun snapBackDraggedChild() {
        val child = draggedChild ?: activeVisibleChild() ?: return
        if (child.translationX != 0f || child.alpha != 1f) {
            child.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(140L)
                .setInterpolator(snapBackInterpolator)
                .withLayer()
                .start()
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
