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
package com.hippo.ehviewer.ui.reader

import android.annotation.SuppressLint
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.hippo.ehviewer.AnimationConstants
import com.hippo.ehviewer.R
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sign

enum class ReaderSidebarDock(val value: Int) {
    LEFT(0),
    RIGHT(1),
    BOTTOM(2),
    ;

    val isHorizontalBar: Boolean get() = this == BOTTOM

    companion object {
        fun fromInt(value: Int): ReaderSidebarDock = entries.firstOrNull { it.value == value } ?: RIGHT
    }
}

/**
 * Deep module owning the reader thumbnail bar's docked ear-tab across all 3 edges
 * (LEFT, RIGHT, BOTTOM): layout geometry, edge-peek resting tuck, system gesture
 * exclusion, 1:1 drag scrubbing + fling open/close, directional rubber-band dock
 * switching (Left <-> Right <-> Bottom) with target-edge preview highlight,
 * long-press recenter on open bar, and synchronized chevron rotation.
 */
class ReaderSidebarToggleController(
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        fun getBarSize(): Int
        fun getDividerSize(): Int
        fun isBarVisible(): Boolean
        fun getDock(): ReaderSidebarDock
        fun getClosedBottomInset(): Int
        fun getRestAlpha(visible: Boolean): Float
        fun onDragProgress(openProgress: Float)
        fun onCommitToggle(targetVisible: Boolean)
        fun onCancelDrag()
        fun onCommitDockChange(targetDock: ReaderSidebarDock)
        fun onRecenterCurrentPage() {}
    }

    private enum class DragAxis { NONE, PRIMARY, CROSS }

    private var toggleView: View? = null
    private var visualView: View? = null
    private var iconView: ImageView? = null
    private var dockPreviewView: View? = null
    private var activePreviewDock: ReaderSidebarDock? = null

    private var density = 1f
    private var touchSlop = 0
    private var flingVelocityPx = 0f
    private var restTuckPx = 0f
    private var dockSwitchThresholdPx = 0f
    private var maxRubberPullPx = 0f
    private var rubberDampingPx = 0f

    private var downRawX = 0f
    private var downRawY = 0f
    private var dragAxis = DragAxis.NONE
    private var dockSwitchHapticFired = false
    private var isScrubbingToggle = false
    private var longPressTriggered = false
    private var isSuppressed = false
    private var velocityTracker: VelocityTracker? = null

    private val idleRestRunnable = Runnable {
        applyRestVisual(animated = true)
    }

    private val longPressRunnable = Runnable {
        val toggle = toggleView ?: return@Runnable
        if (isSuppressed || dragAxis != DragAxis.NONE || !callbacks.isBarVisible()) return@Runnable
        longPressTriggered = true
        toggle.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        callbacks.onRecenterCurrentPage()
    }

    private val layoutChangeListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        updateSystemGestureExclusion()
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attach(toggle: View, visual: View?, icon: ImageView?) {
        release()
        toggleView = toggle
        visualView = visual
        iconView = icon

        val context = toggle.context
        density = context.resources.displayMetrics.density
        touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        flingVelocityPx = FLING_VELOCITY_DP * density
        restTuckPx = REST_TUCK_DP * density
        dockSwitchThresholdPx = DOCK_SWITCH_THRESHOLD_DP * density
        maxRubberPullPx = MAX_RUBBER_PULL_DP * density
        rubberDampingPx = RUBBER_DAMPING_DP * density

        toggle.addOnLayoutChangeListener(layoutChangeListener)
        toggle.setOnClickListener {
            toggle.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            callbacks.onCommitToggle(!callbacks.isBarVisible())
        }
        toggle.setOnTouchListener { view, event -> handleTouch(view, event) }
        updateSystemGestureExclusion()
    }

    fun syncState(
        visible: Boolean,
        dock: ReaderSidebarDock,
        insetPx: Int,
        animated: Boolean,
        showHiddenIndicator: Boolean,
        dockChanged: Boolean,
    ) {
        val toggle = toggleView ?: return
        val lp = toggle.layoutParams as? FrameLayout.LayoutParams ?: return
        val hitLongPx = (HIT_LONG_DP * density).roundToInt()
        val hitShortPx = (HIT_SHORT_DP * density).roundToInt()
        val visLongPx = (VISUAL_LONG_DP * density).roundToInt()
        val visShortPx = (VISUAL_SHORT_DP * density).roundToInt()

        val desiredWidth = if (dock.isHorizontalBar) hitLongPx else hitShortPx
        val desiredHeight = if (dock.isHorizontalBar) hitShortPx else hitLongPx
        val desiredGravity = when (dock) {
            ReaderSidebarDock.LEFT -> Gravity.START or Gravity.CENTER_VERTICAL
            ReaderSidebarDock.RIGHT -> Gravity.END or Gravity.CENTER_VERTICAL
            ReaderSidebarDock.BOTTOM -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        }
        val closedBottom = if (dock == ReaderSidebarDock.BOTTOM && !visible) callbacks.getClosedBottomInset() else 0
        val targetStart = if (dock == ReaderSidebarDock.LEFT) insetPx else 0
        val targetEnd = if (dock == ReaderSidebarDock.RIGHT) insetPx else 0
        val targetBottom = if (dock == ReaderSidebarDock.BOTTOM) insetPx + closedBottom else 0

        var lpChanged = lp.width != desiredWidth || lp.height != desiredHeight || lp.gravity != desiredGravity
        lp.width = desiredWidth
        lp.height = desiredHeight
        lp.gravity = desiredGravity
        if (!animated || dockChanged) {
            if (lp.marginStart != targetStart || lp.marginEnd != targetEnd || lp.bottomMargin != targetBottom) {
                lp.marginStart = targetStart
                lp.marginEnd = targetEnd
                lp.bottomMargin = targetBottom
                lpChanged = true
            }
        }
        if (lpChanged) {
            toggle.layoutParams = lp
        }

        visualView?.let { visual ->
            val vlp = visual.layoutParams as? FrameLayout.LayoutParams
            if (vlp != null) {
                val vw = if (dock.isHorizontalBar) visLongPx else visShortPx
                val vh = if (dock.isHorizontalBar) visShortPx else visLongPx
                val vg = if (dock.isHorizontalBar) {
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                } else {
                    Gravity.END or Gravity.CENTER_VERTICAL
                }
                if (vlp.width != vw || vlp.height != vh || vlp.gravity != vg) {
                    vlp.width = vw
                    vlp.height = vh
                    vlp.gravity = vg
                    visual.layoutParams = vlp
                }
            }
            visual.setBackgroundResource(
                if (dock.isHorizontalBar) R.drawable.bg_reader_sidebar_toggle_bottom else R.drawable.bg_reader_sidebar_toggle,
            )
            visual.animate().cancel()
            visual.scaleX = 1f
            visual.scaleY = 1f
        }

        toggle.removeCallbacks(idleRestRunnable)
        toggle.removeCallbacks(longPressRunnable)
        toggle.animate().cancel()
        toggle.translationX = 0f
        toggle.translationY = 0f
        toggle.scaleX = if (dock == ReaderSidebarDock.LEFT) -1f else 1f
        hideDockPreview(animated = false)

        val targetRotation = iconRotationFor(dock, if (visible) 1f else 0f)
        iconView?.let { icon ->
            icon.animate().cancel()
            if (!animated || dockChanged) {
                icon.rotation = targetRotation
            }
        }

        if (isSuppressed) {
            toggle.alpha = 0f
            toggle.visibility = View.GONE
            toggle.isClickable = false
            toggle.isEnabled = false
        } else {
            toggle.visibility = View.VISIBLE
            toggle.isClickable = true
            toggle.isEnabled = true
            if (visible || showHiddenIndicator) {
                toggle.alpha = ACTIVE_ALPHA
                visualView?.translationX = 0f
                visualView?.translationY = 0f
                scheduleRest()
            } else {
                applyRestVisual(animated = false)
            }
        }

        toggle.bringToFront()
        updateSystemGestureExclusion(dock)
    }

    fun onBarSlideProgress(openProgress: Float, insetPx: Int) {
        val toggle = toggleView ?: return
        val dock = callbacks.getDock()
        val lp = toggle.layoutParams as? FrameLayout.LayoutParams ?: return
        val targetStart = if (dock == ReaderSidebarDock.LEFT) insetPx else 0
        val targetEnd = if (dock == ReaderSidebarDock.RIGHT) insetPx else 0
        val targetBottom = if (dock == ReaderSidebarDock.BOTTOM) insetPx else 0
        if (lp.marginStart != targetStart || lp.marginEnd != targetEnd || lp.bottomMargin != targetBottom) {
            lp.marginStart = targetStart
            lp.marginEnd = targetEnd
            lp.bottomMargin = targetBottom
            toggle.layoutParams = lp
        }
        iconView?.rotation = iconRotationFor(dock, openProgress.coerceIn(0f, 1f))
    }

    fun setSuppressed(suppressed: Boolean, animated: Boolean = true) {
        if (isSuppressed == suppressed) return
        isSuppressed = suppressed
        val toggle = toggleView ?: return
        toggle.removeCallbacks(idleRestRunnable)
        toggle.removeCallbacks(longPressRunnable)
        toggle.animate().cancel()
        visualView?.animate()?.cancel()
        if (suppressed) {
            longPressTriggered = false
            hideDockPreview(animated = false)
            toggle.isClickable = false
            toggle.isEnabled = false
            if (animated) {
                toggle.animate()
                    .alpha(0f)
                    .setDuration(SUPPRESS_DURATION_MS)
                    .withEndAction {
                        if (isSuppressed) {
                            toggle.visibility = View.GONE
                        }
                    }
                    .start()
            } else {
                toggle.alpha = 0f
                toggle.visibility = View.GONE
            }
        } else {
            toggle.visibility = View.VISIBLE
            toggle.isClickable = true
            toggle.isEnabled = true
            applyRestVisual(animated = animated)
        }
        updateSystemGestureExclusion()
    }

    fun release() {
        toggleView?.let { toggle ->
            toggle.removeCallbacks(idleRestRunnable)
            toggle.removeCallbacks(longPressRunnable)
            toggle.removeOnLayoutChangeListener(layoutChangeListener)
            ViewCompat.setSystemGestureExclusionRects(toggle, emptyList())
            toggle.animate().cancel()
            toggle.setOnTouchListener(null)
            toggle.setOnClickListener(null)
        }
        dockPreviewView?.let { preview ->
            preview.animate().cancel()
            (preview.parent as? ViewGroup)?.removeView(preview)
        }
        dockPreviewView = null
        activePreviewDock = null
        visualView?.animate()?.cancel()
        iconView?.animate()?.cancel()
        recycleVelocityTracker()
        longPressTriggered = false
        isSuppressed = false
        toggleView = null
        visualView = null
        iconView = null
    }

    private fun updateSystemGestureExclusion(dock: ReaderSidebarDock = callbacks.getDock()) {
        val toggle = toggleView ?: return
        val shouldExclude = !isSuppressed &&
            (dock == ReaderSidebarDock.LEFT || dock == ReaderSidebarDock.RIGHT) &&
            toggle.width > 0 &&
            toggle.height > 0
        val rects = if (shouldExclude) {
            listOf(Rect(0, 0, toggle.width, toggle.height))
        } else {
            emptyList()
        }
        ViewCompat.setSystemGestureExclusionRects(toggle, rects)
    }

    private fun ensureDockPreviewView(toggle: View): View? {
        dockPreviewView?.let { return it }
        val parent = toggle.parent as? FrameLayout ?: return null
        val context = toggle.context
        val color = resolvePrimaryColor(toggle)
        val preview = View(context).apply {
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.GONE
            alpha = 0f
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = PREVIEW_CORNER_RADIUS_DP * density
                setColor(color)
            }
        }
        parent.addView(preview, FrameLayout.LayoutParams(0, 0))
        dockPreviewView = preview
        return preview
    }

    private fun resolvePrimaryColor(view: View): Int {
        val tv = TypedValue()
        val context = view.context
        return if (context.theme.resolveAttribute(androidx.appcompat.R.attr.colorPrimary, tv, true)) {
            if (tv.resourceId != 0) ContextCompat.getColor(context, tv.resourceId) else tv.data
        } else {
            PREVIEW_FALLBACK_COLOR
        }
    }

    private fun showDockPreview(toggle: View, targetDock: ReaderSidebarDock) {
        if (activePreviewDock == targetDock) return
        val preview = ensureDockPreviewView(toggle) ?: return
        activePreviewDock = targetDock

        val thicknessPx = (PREVIEW_THICKNESS_DP * density).roundToInt().coerceAtLeast(1)
        val marginPx = (PREVIEW_EDGE_MARGIN_DP * density).roundToInt()
        val lp = (preview.layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(0, 0)
        when (targetDock) {
            ReaderSidebarDock.LEFT -> {
                lp.width = thicknessPx
                lp.height = FrameLayout.LayoutParams.MATCH_PARENT
                lp.gravity = Gravity.START
                lp.marginStart = 0
                lp.marginEnd = 0
                lp.topMargin = marginPx
                lp.bottomMargin = marginPx
            }
            ReaderSidebarDock.RIGHT -> {
                lp.width = thicknessPx
                lp.height = FrameLayout.LayoutParams.MATCH_PARENT
                lp.gravity = Gravity.END
                lp.marginStart = 0
                lp.marginEnd = 0
                lp.topMargin = marginPx
                lp.bottomMargin = marginPx
            }
            ReaderSidebarDock.BOTTOM -> {
                lp.width = FrameLayout.LayoutParams.MATCH_PARENT
                lp.height = thicknessPx
                lp.gravity = Gravity.BOTTOM
                lp.marginStart = marginPx
                lp.marginEnd = marginPx
                lp.topMargin = 0
                lp.bottomMargin = 0
            }
        }
        preview.layoutParams = lp
        preview.animate().cancel()
        preview.alpha = 0f
        preview.visibility = View.VISIBLE
        preview.bringToFront()
        preview.animate()
            .alpha(PREVIEW_ALPHA)
            .setDuration(PREVIEW_FADE_DURATION_MS)
            .start()
    }

    private fun hideDockPreview(animated: Boolean) {
        val preview = dockPreviewView ?: return
        val hadActive = activePreviewDock != null
        activePreviewDock = null
        if (!animated) {
            preview.animate().cancel()
            preview.alpha = 0f
            preview.visibility = View.GONE
            return
        }
        if (!hadActive && preview.visibility != View.VISIBLE) return
        preview.animate().cancel()
        preview.animate()
            .alpha(0f)
            .setDuration(PREVIEW_FADE_DURATION_MS)
            .withEndAction {
                if (activePreviewDock == null) {
                    preview.visibility = View.GONE
                }
            }
            .start()
    }

    private fun iconRotationFor(dock: ReaderSidebarDock, openProgress: Float): Float =
        if (dock.isHorizontalBar) 90f + openProgress * 180f else openProgress * 180f

    private fun handleTouch(view: View, event: MotionEvent): Boolean {
        if (isSuppressed) return false
        val dock = callbacks.getDock()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                dragAxis = DragAxis.NONE
                dockSwitchHapticFired = false
                isScrubbingToggle = false
                longPressTriggered = false

                recycleVelocityTracker()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }

                view.removeCallbacks(idleRestRunnable)
                view.removeCallbacks(longPressRunnable)
                if (callbacks.isBarVisible()) {
                    view.postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                }
                view.animate().cancel()
                view.animate().alpha(PRESSED_ALPHA).setDuration(PRESS_DURATION_MS).start()
                visualView?.let { visual ->
                    visual.animate().cancel()
                    visual.animate()
                        .translationX(0f)
                        .translationY(0f)
                        .scaleX(0.95f)
                        .scaleY(0.95f)
                        .setDuration(PRESS_DURATION_MS)
                        .start()
                }
                view.parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (longPressTriggered) return true
                velocityTracker?.addMovement(event)
                val rawDx = event.rawX - downRawX
                val rawDy = event.rawY - downRawY
                val primaryDelta = if (dock.isHorizontalBar) rawDy else rawDx
                val crossDelta = if (dock.isHorizontalBar) rawDx else rawDy

                if (dragAxis == DragAxis.NONE) {
                    if (abs(rawDx) > touchSlop || abs(rawDy) > touchSlop) {
                        view.removeCallbacks(longPressRunnable)
                        dragAxis = if (abs(crossDelta) > abs(primaryDelta) * CROSS_LOCK_RATIO) {
                            DragAxis.CROSS
                        } else {
                            DragAxis.PRIMARY
                        }
                        visualView?.animate()
                            ?.scaleX(1f)
                            ?.scaleY(1f)
                            ?.setDuration(PRESS_DURATION_MS)
                            ?.start()
                    }
                }

                when (dragAxis) {
                    DragAxis.PRIMARY -> handlePrimaryMove(view, dock, primaryDelta)
                    DragAxis.CROSS -> handleCrossMove(view, dock, crossDelta)
                    DragAxis.NONE -> Unit
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                view.removeCallbacks(longPressRunnable)
                velocityTracker?.addMovement(event)
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                val vy = velocityTracker?.yVelocity ?: 0f
                recycleVelocityTracker()

                val isCancel = event.actionMasked == MotionEvent.ACTION_CANCEL
                val rawDx = event.rawX - downRawX
                val rawDy = event.rawY - downRawY
                val primaryDelta = if (dock.isHorizontalBar) rawDy else rawDx
                val crossDelta = if (dock.isHorizontalBar) rawDx else rawDy
                val primaryVelocity = if (dock.isHorizontalBar) vy else vx

                view.parent?.requestDisallowInterceptTouchEvent(false)
                visualView?.animate()
                    ?.scaleX(1f)
                    ?.scaleY(1f)
                    ?.setDuration(PRESS_DURATION_MS)
                    ?.start()
                hideDockPreview(animated = true)

                if (longPressTriggered) {
                    longPressTriggered = false
                    dragAxis = DragAxis.NONE
                    dockSwitchHapticFired = false
                    isScrubbingToggle = false
                    scheduleRest()
                    return true
                }

                when (dragAxis) {
                    DragAxis.NONE -> {
                        if (!isCancel && event.actionMasked == MotionEvent.ACTION_UP) {
                            view.performClick()
                        } else {
                            scheduleRest()
                        }
                    }

                    DragAxis.PRIMARY -> handlePrimaryRelease(view, dock, primaryDelta, primaryVelocity, isCancel)
                    DragAxis.CROSS -> handleCrossRelease(view, dock, crossDelta, isCancel)
                }
                dragAxis = DragAxis.NONE
                dockSwitchHapticFired = false
                isScrubbingToggle = false
                return true
            }
        }
        return false
    }

    private fun handlePrimaryMove(view: View, dock: ReaderSidebarDock, delta: Float) {
        val visible = callbacks.isBarVisible()
        val fullInset = (callbacks.getBarSize() + callbacks.getDividerSize()).coerceAtLeast(1).toFloat()
        // Close direction sign: RIGHT -> +X, LEFT -> -X, BOTTOM -> +Y
        val closeSign = if (dock == ReaderSidebarDock.LEFT) -1f else 1f
        val isCloseDir = delta * closeSign > 0f

        if (visible) {
            if (isCloseDir) {
                isScrubbingToggle = true
                dockSwitchHapticFired = false
                hideDockPreview(animated = true)
                val closeDist = abs(delta).coerceIn(0f, fullInset)
                val openProgress = (1f - closeDist / fullInset).coerceIn(0f, 1f)
                setPrimaryTranslation(view, dock, closeSign * closeDist)
                iconView?.rotation = iconRotationFor(dock, openProgress)
                callbacks.onDragProgress(openProgress)
            } else {
                if (isScrubbingToggle) {
                    isScrubbingToggle = false
                    iconView?.rotation = iconRotationFor(dock, 1f)
                    callbacks.onDragProgress(1f)
                }
                val pullDist = abs(delta)
                val damped = maxRubberPullPx * (1f - exp(-pullDist / rubberDampingPx))
                setPrimaryTranslation(view, dock, sign(delta) * damped)
                // Only LEFT <-> RIGHT switches via inward primary pull
                if (!dock.isHorizontalBar) {
                    updateDockSwitchDetent(view, pullDist)
                    if (pullDist >= dockSwitchThresholdPx) {
                        val targetDock = if (dock == ReaderSidebarDock.RIGHT) {
                            ReaderSidebarDock.LEFT
                        } else {
                            ReaderSidebarDock.RIGHT
                        }
                        showDockPreview(view, targetDock)
                    } else {
                        hideDockPreview(animated = true)
                    }
                } else {
                    hideDockPreview(animated = true)
                }
            }
        } else {
            hideDockPreview(animated = true)
            val isOpenDir = !isCloseDir && delta != 0f
            if (isOpenDir) {
                isScrubbingToggle = true
                val openDist = abs(delta).coerceIn(0f, fullInset)
                val openProgress = (openDist / fullInset).coerceIn(0f, 1f)
                setPrimaryTranslation(view, dock, -closeSign * openDist)
                iconView?.rotation = iconRotationFor(dock, openProgress)
                callbacks.onDragProgress(openProgress)
            } else {
                val pushDist = abs(delta)
                val damped = (maxRubberPullPx * 0.35f) * (1f - exp(-pushDist / rubberDampingPx))
                setPrimaryTranslation(view, dock, sign(delta) * damped)
            }
        }
    }

    private fun handleCrossMove(view: View, dock: ReaderSidebarDock, crossDelta: Float) {
        val visible = callbacks.isBarVisible()
        val canSwitch = when (dock) {
            // From LEFT/RIGHT, pulling downward docks to BOTTOM
            ReaderSidebarDock.LEFT, ReaderSidebarDock.RIGHT -> visible && crossDelta > 0f
            // From BOTTOM, pulling left docks to LEFT, right docks to RIGHT
            ReaderSidebarDock.BOTTOM -> visible && crossDelta != 0f
        }
        val dist = abs(crossDelta)
        val pullScale = if (canSwitch) 1f else 0.35f
        val damped = (maxRubberPullPx * pullScale) * (1f - exp(-dist / rubberDampingPx))
        if (dock.isHorizontalBar) {
            view.translationX = sign(crossDelta) * damped
        } else {
            view.translationY = sign(crossDelta) * damped
        }
        if (canSwitch) {
            updateDockSwitchDetent(view, dist)
            if (dist >= dockSwitchThresholdPx) {
                val targetDock = when (dock) {
                    ReaderSidebarDock.LEFT, ReaderSidebarDock.RIGHT -> ReaderSidebarDock.BOTTOM
                    ReaderSidebarDock.BOTTOM ->
                        if (crossDelta < 0f) ReaderSidebarDock.LEFT else ReaderSidebarDock.RIGHT
                }
                showDockPreview(view, targetDock)
            } else {
                hideDockPreview(animated = true)
            }
        } else {
            hideDockPreview(animated = true)
        }
    }

    private fun updateDockSwitchDetent(view: View, dist: Float) {
        if (dist >= dockSwitchThresholdPx && !dockSwitchHapticFired) {
            dockSwitchHapticFired = true
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } else if (dist < dockSwitchThresholdPx * 0.8f) {
            dockSwitchHapticFired = false
        }
    }

    private fun handlePrimaryRelease(
        view: View,
        dock: ReaderSidebarDock,
        delta: Float,
        velocity: Float,
        isCancel: Boolean,
    ) {
        val visible = callbacks.isBarVisible()
        if (isCancel) {
            bounceBack(view, dock, visible)
            return
        }
        val closeSign = if (dock == ReaderSidebarDock.LEFT) -1f else 1f
        val barSize = callbacks.getBarSize().coerceAtLeast(1)
        val commitThreshold = (barSize * COMMIT_DISTANCE_RATIO).coerceAtLeast(MIN_COMMIT_DP * density)

        if (visible) {
            val isCloseDir = delta * closeSign > 0f
            val isCloseFling = velocity * closeSign >= flingVelocityPx
            if (isCloseDir && (abs(delta) >= commitThreshold || isCloseFling)) {
                resetTranslations(view)
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                callbacks.onCommitToggle(false)
            } else if (!isCloseDir && !dock.isHorizontalBar && abs(delta) >= dockSwitchThresholdPx) {
                resetTranslations(view)
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                val opposite = if (dock == ReaderSidebarDock.RIGHT) ReaderSidebarDock.LEFT else ReaderSidebarDock.RIGHT
                callbacks.onCommitDockChange(opposite)
            } else {
                bounceBack(view, dock, true)
            }
        } else {
            val isOpenDir = delta * closeSign < 0f
            val isOpenFling = velocity * closeSign <= -flingVelocityPx
            if (isOpenDir && (abs(delta) >= commitThreshold || isOpenFling)) {
                resetTranslations(view)
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                callbacks.onCommitToggle(true)
            } else {
                bounceBack(view, dock, false)
            }
        }
    }

    private fun handleCrossRelease(
        view: View,
        dock: ReaderSidebarDock,
        crossDelta: Float,
        isCancel: Boolean,
    ) {
        val visible = callbacks.isBarVisible()
        if (!isCancel && visible && abs(crossDelta) >= dockSwitchThresholdPx) {
            val targetDock = when (dock) {
                ReaderSidebarDock.LEFT, ReaderSidebarDock.RIGHT ->
                    if (crossDelta > 0f) ReaderSidebarDock.BOTTOM else null
                ReaderSidebarDock.BOTTOM ->
                    if (crossDelta < 0f) ReaderSidebarDock.LEFT else ReaderSidebarDock.RIGHT
            }
            if (targetDock != null) {
                resetTranslations(view)
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                callbacks.onCommitDockChange(targetDock)
                return
            }
        }
        bounceBack(view, dock, visible)
    }

    private fun setPrimaryTranslation(view: View, dock: ReaderSidebarDock, value: Float) {
        if (dock.isHorizontalBar) {
            view.translationY = value
        } else {
            view.translationX = value
        }
    }

    private fun resetTranslations(view: View) {
        view.translationX = 0f
        view.translationY = 0f
    }

    private fun bounceBack(view: View, dock: ReaderSidebarDock, targetVisible: Boolean) {
        view.animate()
            .translationX(0f)
            .translationY(0f)
            .setDuration(BOUNCE_DURATION_MS)
            .setInterpolator(OPEN_INTERPOLATOR)
            .start()
        iconView?.animate()
            ?.rotation(iconRotationFor(dock, if (targetVisible) 1f else 0f))
            ?.setDuration(BOUNCE_DURATION_MS)
            ?.setInterpolator(OPEN_INTERPOLATOR)
            ?.start()
        callbacks.onCancelDrag()
        scheduleRest()
    }

    private fun scheduleRest() {
        val toggle = toggleView ?: return
        toggle.removeCallbacks(idleRestRunnable)
        toggle.postDelayed(idleRestRunnable, REST_DELAY_MS)
    }

    private fun applyRestVisual(animated: Boolean) {
        if (isSuppressed) return
        val toggle = toggleView ?: return
        val visible = callbacks.isBarVisible()
        val dock = callbacks.getDock()
        val targetAlpha = callbacks.getRestAlpha(visible)
        val tuck = if (!visible && targetAlpha > 0f) restTuckPx else 0f
        val tuckX = if (dock.isHorizontalBar) 0f else tuck
        val tuckY = if (dock.isHorizontalBar) tuck else 0f

        toggle.animate().cancel()
        visualView?.animate()?.cancel()
        if (animated) {
            toggle.animate()
                .alpha(targetAlpha)
                .setDuration(AnimationConstants.ALPHA_FADE_DURATION)
                .start()
            visualView?.animate()
                ?.translationX(tuckX)
                ?.translationY(tuckY)
                ?.setDuration(AnimationConstants.ALPHA_FADE_DURATION)
                ?.setInterpolator(CLOSE_INTERPOLATOR)
                ?.start()
        } else {
            toggle.alpha = targetAlpha
            visualView?.translationX = tuckX
            visualView?.translationY = tuckY
        }
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    companion object {
        val OPEN_INTERPOLATOR = PathInterpolator(0.16f, 1f, 0.3f, 1f)
        val CLOSE_INTERPOLATOR = PathInterpolator(0.25f, 0.9f, 0.35f, 1f)
        const val OPEN_DURATION_MS = 220L
        const val CLOSE_DURATION_MS = 180L

        private const val HIT_LONG_DP = 68f
        private const val HIT_SHORT_DP = 36f
        private const val VISUAL_LONG_DP = 52f
        private const val VISUAL_SHORT_DP = 20f

        private const val ACTIVE_ALPHA = 0.88f
        private const val PRESSED_ALPHA = 0.94f
        private const val REST_DELAY_MS = 1500L
        private const val PRESS_DURATION_MS = 90L
        private const val SUPPRESS_DURATION_MS = 150L
        private const val BOUNCE_DURATION_MS = 180L
        private const val REST_TUCK_DP = 5f
        private const val FLING_VELOCITY_DP = 520f
        private const val DOCK_SWITCH_THRESHOLD_DP = 56f
        private const val MAX_RUBBER_PULL_DP = 28f
        private const val RUBBER_DAMPING_DP = 48f
        private const val MIN_COMMIT_DP = 32f
        private const val COMMIT_DISTANCE_RATIO = 0.35f
        private const val CROSS_LOCK_RATIO = 1.35f

        private const val PREVIEW_THICKNESS_DP = 4f
        private const val PREVIEW_EDGE_MARGIN_DP = 24f
        private const val PREVIEW_CORNER_RADIUS_DP = 2f
        private const val PREVIEW_ALPHA = 0.78f
        private const val PREVIEW_FADE_DURATION_MS = 120L
        private const val PREVIEW_FALLBACK_COLOR = 0xFF4CAF50.toInt()
    }
}
