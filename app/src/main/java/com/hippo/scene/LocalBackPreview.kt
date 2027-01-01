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
package com.hippo.scene

import android.animation.ValueAnimator
import android.view.animation.PathInterpolator
import androidx.core.animation.doOnEnd
import kotlin.math.abs
import kotlin.math.roundToLong

interface LocalBackPreview {
    fun seek(progress: Float, swipeEdge: Int)

    fun commit()

    fun dispose(committed: Boolean)
}

internal class LocalBackPreviewSession(
    val current: SceneFragment,
    private val preview: LocalBackPreview,
    private var swipeEdge: Int,
    private val finish: () -> Unit,
) {
    private var progress = 0f
    private var resumeStart = 0f
    private var animator: ValueAnimator? = null
    private var disposed = false

    var committed = false
        private set

    val isSettling: Boolean
        get() = animator != null

    fun seekGesture(value: Float, edge: Int = swipeEdge) {
        val raw = value.coerceIn(0f, 1f)
        seek(resumeStart + (1f - resumeStart) * raw, edge)
    }

    fun seek(value: Float, edge: Int = swipeEdge) {
        if (disposed) return
        progress = value.coerceIn(0f, 1f)
        swipeEdge = edge
        preview.seek(progress, swipeEdge)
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
        if (end == progress) {
            finish()
            return
        }
        val animation = ValueAnimator.ofFloat(progress, end)
        animator = animation
        animation.duration = (SETTLE_DURATION_MS * abs(end - progress)).roundToLong()
        animation.interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
        animation.addUpdateListener { seek(it.animatedValue as Float) }
        animation.doOnEnd {
            animator = null
            finish()
        }
        animation.start()
    }

    fun commit() {
        preview.commit()
    }

    fun dispose(committed: Boolean) {
        if (disposed) return
        disposed = true
        animator?.removeAllListeners()
        animator?.cancel()
        animator = null
        preview.dispose(committed)
    }

    private companion object {
        const val SETTLE_DURATION_MS = 250L
    }
}
