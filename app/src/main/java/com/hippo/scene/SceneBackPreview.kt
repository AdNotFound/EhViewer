/*
 * Copyright 2027 Moedog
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
package com.hippo.scene

import android.animation.RectEvaluator
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.ImageView
import androidx.activity.BackEventCompat
import androidx.core.animation.doOnEnd
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.descendants
import androidx.core.view.doOnPreDraw
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal class SceneBackPreview(
    val current: SceneFragment,
    val previous: SceneFragment,
    private var swipeEdge: Int,
    private val finish: () -> Unit,
) {
    private val front = current.requireView()
    private val back = previous.requireView()
    private val container = front.parent as ViewGroup
    private val source = current.backTransition()?.sharedImage(previous)
    private val slide = PathInterpolator(0.1f, 0.1f, 0f, 1f)
    private var image: SharedImage? = null
    private var ready = false
    private var progress = 0f
    private var resumeStart = 0f
    private var animator: ValueAnimator? = null
    var committed = false
        private set
    val isSettling get() = animator != null

    // Only detached or resized previous scenes wait for the restored list to lay out and bind its thumbnail.
    private val preDraw: OneShotPreDrawListener? = if (source != null && source.transitionName != null && back is ViewGroup) {
        if (back.isLaidOut && back.width == container.width && back.height == container.height) {
            image = createSharedImage()
            ready = true
            null
        } else {
            back.doOnPreDraw {
                image = createSharedImage()
                ready = true
                seek(progress, swipeEdge)
            }
        }
    } else {
        ready = true
        null
    }

    private fun createSharedImage(): SharedImage? {
        val src = source ?: return null
        val name = src.transitionName ?: return null
        if (src.width <= 0 || src.height <= 0 || src.drawable == null || back !is ViewGroup) {
            return null
        }
        val visibleRect = Rect()
        val target = back.descendants.filterIsInstance<ImageView>().firstOrNull {
            it.transitionName == name &&
                it.isAttachedToWindow &&
                it.isShown &&
                it.width > 0 &&
                it.height > 0 &&
                it.getGlobalVisibleRect(visibleRect)
        } ?: return null
        return SharedImage(container, src, target)
    }

    fun seekGesture(value: Float, edge: Int = swipeEdge) {
        val raw = value.coerceIn(0f, 1f)
        seek(resumeStart + (1f - resumeStart) * raw, edge)
    }

    fun seek(value: Float, edge: Int = swipeEdge) {
        progress = value.coerceIn(0f, 1f)
        swipeEdge = edge
        if (!ready) return
        val shared = image
        if (shared == null) {
            val direction = if (swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
            back.alpha = 1f
            front.translationX = direction * front.width * HORIZONTAL_SHIFT_FRACTION * slide.getInterpolation(progress)
            front.alpha = 1f - progress
        } else {
            front.translationX = 0f
            front.alpha = 1f - progress
            back.alpha = 1f
            shared.seek(progress)
        }
    }

    fun cancelSettle() {
        animator?.removeAllListeners()
        animator?.cancel()
        animator = null
        committed = false
        resumeStart = progress
    }

    fun settle(commit: Boolean) {
        animator?.removeAllListeners()
        animator?.cancel()
        animator = null
        resumeStart = 0f
        committed = commit
        val end = if (commit) 1f else 0f
        if (end == progress) return finish()
        val animation = ValueAnimator.ofFloat(progress, end)
        animator = animation
        val duration = (EXIT_DURATION_MS * abs(end - progress)).roundToLong()
        animation.duration = if (commit) duration.coerceAtLeast(MIN_COMMIT_DURATION_MS) else duration
        animation.interpolator = SETTLE_INTERPOLATOR
        animation.addUpdateListener { seek(it.animatedValue as Float) }
        animation.doOnEnd {
            animator = null
            finish()
        }
        animation.start()
    }

    fun dispose() {
        preDraw?.removeListener()
        animator?.removeAllListeners()
        animator?.cancel()
        animator = null
        image?.dispose()
        front.translationX = 0f
        front.alpha = 1f
        back.alpha = 1f
    }

    // ChangeTransform cannot be sought across different parents. Draw the image once above both
    // scenes, interpolating its padded content bounds and ImageView ScaleType matrices together.
    private class SharedImage(
        private val container: ViewGroup,
        private val source: ImageView,
        private val target: ImageView,
    ) : View(container.context) {
        private val drawable = source.drawable
        private val sourceAlpha = source.alpha.takeIf { it > 0f } ?: 1f
        private val targetAlpha = target.alpha.takeIf { it > 0f } ?: 1f
        private val from = boundsOf(source)
        private val to = boundsOf(target)
        private val bounds = RectEvaluator(Rect())
        private val startMatrix = FloatArray(9).also(source.imageMatrix::getValues)
        private val endMatrix = FloatArray(9).also { values ->
            // A restored list item may still be waiting for its image request on the first frame.
            val width = drawable.intrinsicWidth
            val height = drawable.intrinsicHeight
            val contentWidth = (target.width - target.paddingLeft - target.paddingRight).coerceAtLeast(1)
            val contentHeight = (target.height - target.paddingTop - target.paddingBottom).coerceAtLeast(1)
            if (width > 0 && height > 0) {
                val matrix = when (target.scaleType) {
                    ImageView.ScaleType.CENTER_CROP -> {
                        val scale = maxOf(contentWidth.toFloat() / width, contentHeight.toFloat() / height)
                        val dx = ((contentWidth - width * scale) / 2f).roundToInt()
                        val dy = ((contentHeight - height * scale) / 2f).roundToInt()
                        Matrix().apply {
                            setScale(scale, scale)
                            postTranslate(dx.toFloat(), dy.toFloat())
                        }
                    }

                    ImageView.ScaleType.FIT_CENTER -> {
                        val scale = minOf(contentWidth.toFloat() / width, contentHeight.toFloat() / height)
                        val dx = ((contentWidth - width * scale) / 2f).roundToInt()
                        val dy = ((contentHeight - height * scale) / 2f).roundToInt()
                        Matrix().apply {
                            setScale(scale, scale)
                            postTranslate(dx.toFloat(), dy.toFloat())
                        }
                    }

                    ImageView.ScaleType.FIT_XY -> {
                        Matrix().apply {
                            setScale(contentWidth.toFloat() / width, contentHeight.toFloat() / height)
                        }
                    }

                    ImageView.ScaleType.CENTER_INSIDE -> {
                        val scale = if (width <= contentWidth && height <= contentHeight) {
                            1f
                        } else {
                            minOf(contentWidth.toFloat() / width, contentHeight.toFloat() / height)
                        }
                        val dx = ((contentWidth - width * scale) / 2f).roundToInt()
                        val dy = ((contentHeight - height * scale) / 2f).roundToInt()
                        Matrix().apply {
                            setScale(scale, scale)
                            postTranslate(dx.toFloat(), dy.toFloat())
                        }
                    }

                    ImageView.ScaleType.CENTER -> {
                        val dx = ((contentWidth - width) / 2f).roundToInt()
                        val dy = ((contentHeight - height) / 2f).roundToInt()
                        Matrix().apply {
                            setTranslate(dx.toFloat(), dy.toFloat())
                        }
                    }

                    else -> target.imageMatrix
                }
                matrix.getValues(values)
            } else {
                target.imageMatrix.getValues(values)
            }
        }
        private val values = FloatArray(9)
        private val transform = Matrix()
        private val savedDrawableBounds = Rect()

        init {
            source.alpha = 0f
            target.alpha = 0f
            container.overlay.add(this)
        }

        private fun boundsOf(view: View): Rect {
            val location = IntArray(2)
            container.getLocationInWindow(location)
            val x = location[0]
            val y = location[1]
            view.getLocationInWindow(location)
            return Rect(
                view.paddingLeft,
                view.paddingTop,
                (view.width - view.paddingRight).coerceAtLeast(view.paddingLeft),
                (view.height - view.paddingBottom).coerceAtLeast(view.paddingTop),
            ).apply { offset(location[0] - x, location[1] - y) }
        }

        fun seek(fraction: Float) {
            val rect = bounds.evaluate(fraction, from, to)
            layout(rect.left, rect.top, rect.right, rect.bottom)
            for (i in values.indices) values[i] = startMatrix[i] + (endMatrix[i] - startMatrix[i]) * fraction
            transform.setValues(values)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            if (drawable is BitmapDrawable && drawable.bitmap?.isRecycled == true) {
                return
            }
            val needsBoundsFix = drawable.bounds.isEmpty && drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0
            if (needsBoundsFix) {
                savedDrawableBounds.set(drawable.bounds)
                drawable.setBounds(0, 0, drawable.intrinsicWidth, drawable.intrinsicHeight)
            }
            try {
                canvas.clipRect(0, 0, width, height)
                canvas.concat(transform)
                drawable.draw(canvas)
            } finally {
                if (needsBoundsFix) {
                    drawable.bounds = savedDrawableBounds
                }
            }
        }

        fun dispose() {
            container.overlay.remove(this)
            source.alpha = sourceAlpha
            target.alpha = targetAlpha
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                source.transitionAlpha = 1f
                target.transitionAlpha = 1f
            }
        }
    }

    companion object {
        private const val EXIT_DURATION_MS = 250L
        private const val MIN_COMMIT_DURATION_MS = 120L
        private const val HORIZONTAL_SHIFT_FRACTION = 0.08f
        private val SETTLE_INTERPOLATOR = PathInterpolator(0f, 0f, 0.2f, 1f)
    }
}
