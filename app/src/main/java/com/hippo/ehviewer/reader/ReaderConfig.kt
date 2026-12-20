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

package com.hippo.ehviewer.reader

import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.util.ReaderLayoutUtils
import com.hippo.glgallery.GalleryView

/** Execution context identifying the active gallery, orientation, and session layout layoutOverride. */
data class ReaderContext(
    val gid: Long,
    val isWebtoon: Boolean,
    val isLandscape: Boolean,
    val sessionLayoutMode: Int? = null,
) {
    val canScopePerGallery: Boolean
        get() = gid > 0L
}

enum class ReaderWriteScope {
    GLOBAL,
    PER_GALLERY,
}

/** Tab 1: Layout settings (eligible for per-gallery overrides). */
data class ReaderLayoutConfig(
    val screenRotation: Int,
    val readingDirection: Int,
    val pageScaling: Int,
    val startPosition: Int,
    val doublePageMode: Boolean,
    val doublePageModeLandscape: Boolean,
    val doublePageOffset: Boolean,
    val doublePageGapDp: Int,
) {
    fun effectiveDoublePageMode(isLandscape: Boolean): Boolean =
        if (doublePageModeLandscape) doublePageMode && isLandscape else doublePageMode

    /** Sparse layoutOverride: only fields differing from [baseline] are pinned; the rest inherit. */
    fun toOverride(baseline: ReaderLayoutConfig): GalleryLayoutOverride = GalleryLayoutOverride(
        screenRotation = screenRotation.takeIf { it != baseline.screenRotation },
        readingDirection = readingDirection.takeIf { it != baseline.readingDirection },
        pageScaling = pageScaling.takeIf { it != baseline.pageScaling },
        startPosition = startPosition.takeIf { it != baseline.startPosition },
        doublePageMode = doublePageMode.takeIf { it != baseline.doublePageMode },
        doublePageModeLandscape = doublePageModeLandscape.takeIf { it != baseline.doublePageModeLandscape },
        doublePageOffset = doublePageOffset.takeIf { it != baseline.doublePageOffset },
        doublePageGapDp = doublePageGapDp.coerceAtLeast(0)
            .takeIf { it != baseline.doublePageGapDp.coerceAtLeast(0) },
    )
}

/** Tab 2: Display & eye-care settings (strictly global). */
data class ReaderDisplayConfig(
    val readTheme: Int,
    val colorFilter: Int,
    val warmTint: Boolean,
    val warmTintStrength: Int,
    val customScreenLightness: Boolean,
    val screenLightness: Int,
    val keepScreenOn: Boolean,
    val readingFullscreen: Boolean,
    val showClock: Boolean,
    val showProgress: Boolean,
    val showBattery: Boolean,
    val showPageInterval: Boolean,
    val showDevHud: Boolean,
)

/** Tab 3: Input & paging controls (strictly global). */
data class ReaderControlsConfig(
    val turnPageInterval: Int,
    val volumePage: Boolean,
    val volumePageInterval: Int,
    val reverseVolumePage: Boolean,
    val disablePageAnimation: Boolean,
)

/** Complete immutable snapshot resolved from global Settings + optional per-gallery layoutOverride. */
data class ReaderSnapshot(
    val context: ReaderContext,
    val layout: ReaderLayoutConfig,
    val display: ReaderDisplayConfig,
    val controls: ReaderControlsConfig,
    val hasGalleryOverride: Boolean,
    val sessionLayoutMode: Int?,
    val effectiveDoublePageMode: Boolean,
    val doublePageGapPx: Int,
    val pagerIntervalPx: Int,
    val scrollIntervalPx: Int,
) {
    fun toRenderConfig(): GalleryView.ReaderLayoutConfig = GalleryView.ReaderLayoutConfig(
        layout.readingDirection,
        layout.pageScaling,
        layout.startPosition,
        effectiveDoublePageMode,
        layout.doublePageOffset,
        doublePageGapPx,
        pagerIntervalPx,
        scrollIntervalPx,
        display.colorFilter,
        controls.disablePageAnimation,
    )
}

/** Result of resolving or committing reader settings. */
data class ReaderTransition(
    val snapshot: ReaderSnapshot,
    val recreateRequired: Boolean,
    val renderChanged: Boolean,
    val windowChanged: Boolean,
    val hudChanged: Boolean,
    val doublePageChanged: Boolean,
)

/** Atomic payload emitted when the user confirms the 3-tab reader menu dialog. */
data class ReaderMenuCommit(
    val scope: ReaderWriteScope,
    val clearGalleryOverride: Boolean = false,
    val layout: ReaderLayoutConfig,
    val display: ReaderDisplayConfig,
    val controls: ReaderControlsConfig,
)

/**
 * Single deep module coordinating global Settings, sparse per-gallery overrides,
 * webtoon layout precedence, dp->px normalization, and diff classification.
 */
class ReaderConfigResolver(
    private val store: GalleryReaderConfigStore,
    private val dpToPx: (Int) -> Int,
    private val pagerIntervalDimenPx: () -> Int,
    private val scrollIntervalDimenPx: () -> Int,
) {
    /** Entry point 1: read + resolve + diff against previous applied snapshot. */
    fun sync(
        context: ReaderContext,
        showDevHud: Boolean,
        previous: ReaderSnapshot? = null,
        includeOverride: Boolean = true,
    ): ReaderTransition {
        val layoutOverride = if (includeOverride && context.canScopePerGallery) store.load(context.gid) else null
        val activeSessionLayoutMode = if (includeOverride && layoutOverride == null) context.sessionLayoutMode else null
        val globalLayout = readLayout()
        val resolvedLayout = ReaderLayoutConfig(
            screenRotation = layoutOverride?.screenRotation ?: globalLayout.screenRotation,
            readingDirection = ReaderLayoutUtils.resolveLayoutMode(
                isWebtoon = context.isWebtoon,
                defaultReadingDirection = globalLayout.readingDirection,
                userLayoutMode = layoutOverride?.readingDirection ?: activeSessionLayoutMode,
            ),
            pageScaling = layoutOverride?.pageScaling ?: globalLayout.pageScaling,
            startPosition = layoutOverride?.startPosition ?: globalLayout.startPosition,
            doublePageMode = layoutOverride?.doublePageMode ?: globalLayout.doublePageMode,
            doublePageModeLandscape = layoutOverride?.doublePageModeLandscape ?: globalLayout.doublePageModeLandscape,
            doublePageOffset = layoutOverride?.doublePageOffset ?: globalLayout.doublePageOffset,
            doublePageGapDp = (layoutOverride?.doublePageGapDp ?: globalLayout.doublePageGapDp).coerceAtLeast(0),
        )
        val display = readDisplay(showDevHud)
        val controls = readControls()
        val next = ReaderSnapshot(
            context = context,
            layout = resolvedLayout,
            display = display,
            controls = controls,
            hasGalleryOverride = layoutOverride != null,
            sessionLayoutMode = activeSessionLayoutMode,
            effectiveDoublePageMode = resolvedLayout.effectiveDoublePageMode(context.isLandscape),
            doublePageGapPx = dpToPx(resolvedLayout.doublePageGapDp),
            pagerIntervalPx = if (display.showPageInterval) pagerIntervalDimenPx() else 0,
            scrollIntervalPx = if (display.showPageInterval) scrollIntervalDimenPx() else 0,
        )
        return diff(previous, next)
    }

    /** Entry point 2: persist scoped dialog commit, then re-resolve + diff. */
    fun commit(
        context: ReaderContext,
        commit: ReaderMenuCommit,
        previous: ReaderSnapshot,
    ): ReaderTransition {
        val nextSessionLayoutMode: Int?
        if (commit.scope == ReaderWriteScope.PER_GALLERY && context.canScopePerGallery) {
            val baseline = sync(
                context = context,
                showDevHud = commit.display.showDevHud,
                previous = null,
                includeOverride = false,
            ).snapshot.layout
            store.save(context.gid, commit.layout.toOverride(baseline))
            nextSessionLayoutMode = null
        } else {
            if (context.canScopePerGallery && (commit.clearGalleryOverride || previous.hasGalleryOverride)) {
                store.clear(context.gid)
            }
            writeLayout(commit.layout, context.isWebtoon)
            nextSessionLayoutMode = if (context.isWebtoon) {
                when {
                    commit.clearGalleryOverride && commit.layout.readingDirection == GalleryView.LAYOUT_TOP_TO_BOTTOM -> null
                    commit.layout.readingDirection != previous.layout.readingDirection ->
                        commit.layout.readingDirection.takeUnless { it == GalleryView.LAYOUT_TOP_TO_BOTTOM }
                    commit.clearGalleryOverride -> null
                    else -> context.sessionLayoutMode
                }
            } else {
                null
            }
        }
        // Display & Controls tabs are strictly global
        writeDisplay(commit.display)
        writeControls(commit.controls)
        return sync(
            context = context.copy(sessionLayoutMode = nextSessionLayoutMode),
            showDevHud = commit.display.showDevHud,
            previous = previous,
        )
    }

    private fun readLayout(): ReaderLayoutConfig = ReaderLayoutConfig(
        screenRotation = Settings.screenRotation,
        readingDirection = Settings.readingDirection,
        pageScaling = Settings.pageScaling,
        startPosition = Settings.startPosition,
        doublePageMode = Settings.doublePageMode,
        doublePageModeLandscape = Settings.doublePageModeLandscape,
        doublePageOffset = Settings.doublePageOffset,
        doublePageGapDp = Settings.doublePageGapDp,
    )

    private fun readDisplay(showDevHud: Boolean): ReaderDisplayConfig = ReaderDisplayConfig(
        readTheme = Settings.readTheme,
        colorFilter = Settings.colorFilter,
        warmTint = Settings.warmTint,
        warmTintStrength = Settings.warmTintStrength,
        customScreenLightness = Settings.customScreenLightness,
        screenLightness = Settings.screenLightness,
        keepScreenOn = Settings.keepScreenOn,
        readingFullscreen = Settings.readingFullscreen,
        showClock = Settings.showClock,
        showProgress = Settings.showProgress,
        showBattery = Settings.showBattery,
        showPageInterval = Settings.showPageInterval,
        showDevHud = showDevHud,
    )

    private fun readControls(): ReaderControlsConfig = ReaderControlsConfig(
        turnPageInterval = Settings.turnPageInterval,
        volumePage = Settings.volumePage,
        volumePageInterval = Settings.volumePageInterval,
        reverseVolumePage = Settings.reverseVolumePage,
        disablePageAnimation = Settings.disablePageAnimation,
    )

    private fun writeLayout(layout: ReaderLayoutConfig, isWebtoon: Boolean) {
        Settings.putScreenRotation(layout.screenRotation)
        if (!isWebtoon) {
            Settings.putReadingDirection(layout.readingDirection)
        }
        Settings.putPageScaling(layout.pageScaling)
        Settings.putStartPosition(layout.startPosition)
        Settings.putDoublePageMode(layout.doublePageMode)
        Settings.putDoublePageModeLandscape(layout.doublePageModeLandscape)
        Settings.putDoublePageOffset(layout.doublePageOffset)
        Settings.putDoublePageGap(layout.doublePageGapDp.coerceAtLeast(0))
    }

    private fun writeDisplay(display: ReaderDisplayConfig) {
        Settings.putReadTheme(display.readTheme)
        Settings.putColorFilter(display.colorFilter)
        Settings.putWarmTint(display.warmTint)
        Settings.putWarmTintStrength(display.warmTintStrength)
        Settings.putCustomScreenLightness(display.customScreenLightness)
        Settings.putScreenLightness(display.screenLightness)
        Settings.putKeepScreenOn(display.keepScreenOn)
        Settings.putReadingFullscreen(display.readingFullscreen)
        Settings.putShowClock(display.showClock)
        Settings.putShowProgress(display.showProgress)
        Settings.putShowBattery(display.showBattery)
        Settings.putShowPageInterval(display.showPageInterval)
    }

    private fun writeControls(controls: ReaderControlsConfig) {
        Settings.putTurnPageInterval(controls.turnPageInterval)
        Settings.putVolumePage(controls.volumePage)
        Settings.putVolumePageInterval(controls.volumePageInterval)
        Settings.putReverseVolumePage(controls.reverseVolumePage)
        Settings.putDisablePageAnimation(controls.disablePageAnimation)
    }

    private fun diff(prev: ReaderSnapshot?, next: ReaderSnapshot): ReaderTransition {
        if (prev == null) {
            return ReaderTransition(
                snapshot = next,
                recreateRequired = false,
                renderChanged = true,
                windowChanged = true,
                hudChanged = true,
                doublePageChanged = true,
            )
        }
        val recreateRequired = prev.display.readingFullscreen != next.display.readingFullscreen ||
            prev.display.readTheme != next.display.readTheme
        val renderChanged = prev.layout.readingDirection != next.layout.readingDirection ||
            prev.layout.pageScaling != next.layout.pageScaling ||
            prev.layout.startPosition != next.layout.startPosition ||
            prev.effectiveDoublePageMode != next.effectiveDoublePageMode ||
            prev.layout.doublePageOffset != next.layout.doublePageOffset ||
            prev.doublePageGapPx != next.doublePageGapPx ||
            prev.pagerIntervalPx != next.pagerIntervalPx ||
            prev.scrollIntervalPx != next.scrollIntervalPx ||
            prev.display.colorFilter != next.display.colorFilter ||
            prev.controls.disablePageAnimation != next.controls.disablePageAnimation
        val windowChanged = prev.layout.screenRotation != next.layout.screenRotation ||
            prev.display.keepScreenOn != next.display.keepScreenOn ||
            prev.display.customScreenLightness != next.display.customScreenLightness ||
            prev.display.screenLightness != next.display.screenLightness ||
            prev.display.warmTint != next.display.warmTint ||
            prev.display.warmTintStrength != next.display.warmTintStrength
        val hudChanged = prev.display.showClock != next.display.showClock ||
            prev.display.showProgress != next.display.showProgress ||
            prev.display.showBattery != next.display.showBattery ||
            prev.display.showDevHud != next.display.showDevHud ||
            prev.layout.readingDirection != next.layout.readingDirection
        val doublePageChanged = prev.effectiveDoublePageMode != next.effectiveDoublePageMode ||
            prev.layout.doublePageOffset != next.layout.doublePageOffset ||
            prev.doublePageGapPx != next.doublePageGapPx
        return ReaderTransition(
            snapshot = next,
            recreateRequired = recreateRequired,
            renderChanged = renderChanged,
            windowChanged = windowChanged,
            hudChanged = hudChanged,
            doublePageChanged = doublePageChanged,
        )
    }
}
