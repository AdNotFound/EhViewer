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
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.ImageView
import androidx.activity.BackEventCompat
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.descendants
import androidx.core.view.doOnPreDraw
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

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
    private var targetProgress = 0f
    private var velocity = 0f
    private var resumeStart = 0f
    private var settling = false
    private var springRunning = false
    private var lastFrameNanos = 0L
    private var disposed = false
    var committed = false
        private set
    val isSettling get() = settling

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            springRunning = false
            if (disposed) return
            val dt = if (lastFrameNanos == 0L) {
                DEFAULT_FRAME_DT
            } else {
                ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(MIN_DT_SECONDS, MAX_DT_SECONDS)
            }
            lastFrameNanos = frameTimeNanos

            val omega = if (settling) SETTLE_OMEGA else DRAG_OMEGA
            val x0 = progress - targetProgress
            val b = velocity + omega * x0
            val decay = exp(-omega * dt)
            val nextProgress = (targetProgress + (x0 + b * dt) * decay).coerceIn(0f, 1f)
            val nextVelocity = if (nextProgress == 0f || nextProgress == 1f) {
                0f
            } else {
                (velocity - omega * b * dt) * decay
            }
            progress = nextProgress
            velocity = nextVelocity

            val epsilon = if (settling) SETTLE_EPSILON else DRAG_EPSILON
            val reached = abs(targetProgress - progress) <= epsilon &&
                (settling || abs(velocity) <= VELOCITY_EPSILON)
            if (reached) {
                progress = targetProgress
                velocity = 0f
                applyProgress(progress)
                if (settling) {
                    settling = false
                    finish()
                }
            } else {
                applyProgress(progress)
                springRunning = true
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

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
                applyProgress(progress)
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

    private fun startSpring() {
        if (disposed || springRunning) return
        springRunning = true
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopSpring() {
        if (!springRunning) return
        springRunning = false
        lastFrameNanos = 0L
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    fun seekGesture(value: Float, edge: Int = swipeEdge) {
        val raw = value.coerceIn(0f, 1f)
        val target = (resumeStart + (1f - resumeStart) * raw).coerceIn(0f, 1f)
        swipeEdge = edge
        targetProgress = target
        if (!ValueAnimator.areAnimatorsEnabled()) {
            stopSpring()
            progress = target
            velocity = 0f
            applyProgress(progress)
            return
        }
        if (abs(targetProgress - progress) <= DRAG_EPSILON && abs(velocity) <= VELOCITY_EPSILON) {
            stopSpring()
            progress = targetProgress
            velocity = 0f
            applyProgress(progress)
        } else {
            startSpring()
        }
    }

    fun seek(value: Float, edge: Int = swipeEdge) {
        stopSpring()
        val clamped = value.coerceIn(0f, 1f)
        progress = clamped
        targetProgress = clamped
        velocity = 0f
        swipeEdge = edge
        applyProgress(clamped)
    }

    private fun applyProgress(value: Float) {
        if (!ready) return
        val shared = image
        if (shared == null) {
            val direction = if (swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
            back.alpha = 1f
            front.translationX = direction * front.width * HORIZONTAL_SHIFT_FRACTION * slide.getInterpolation(value)
            front.alpha = 1f - value
        } else {
            front.translationX = 0f
            front.alpha = 1f - value
            back.alpha = 1f
            shared.seek(value)
        }
    }

    fun cancelSettle() {
        settling = false
        committed = false
        resumeStart = progress
        targetProgress = progress
    }

    fun settle(commit: Boolean) {
        resumeStart = 0f
        committed = commit
        val end = if (commit) 1f else 0f
        targetProgress = end
        if (!ValueAnimator.areAnimatorsEnabled() ||
            (abs(end - progress) <= SETTLE_EPSILON && abs(velocity) <= VELOCITY_EPSILON)
        ) {
            stopSpring()
            settling = false
            progress = end
            velocity = 0f
            applyProgress(end)
            finish()
            return
        }
        settling = true
        startSpring()
    }

    fun dispose() {
        disposed = true
        settling = false
        preDraw?.removeListener()
        stopSpring()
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
        private const val HORIZONTAL_SHIFT_FRACTION = 0.08f
        private const val DRAG_OMEGA = 28f
        private const val SETTLE_OMEGA = 26f
        private const val DEFAULT_FRAME_DT = 1f / 60f
        private const val MIN_DT_SECONDS = 0.001f
        private const val MAX_DT_SECONDS = 0.05f
        private const val DRAG_EPSILON = 0.001f
        private const val SETTLE_EPSILON = 0.006f
        private const val VELOCITY_EPSILON = 0.05f
    }
}
