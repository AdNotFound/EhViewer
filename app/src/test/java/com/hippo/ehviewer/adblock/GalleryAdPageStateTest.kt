package com.hippo.ehviewer.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryAdPageStateTest {
    @Test
    fun persistedAndSessionOverridesFollowExpectedPrecedence() {
        val state = GalleryAdPageState()
        state.loadPersisted(blocked = setOf(10, 11), alwaysShown = setOf(11))

        assertEquals(AdPageMode.BLOCKED, state.modeFor(10, stripAdsEnabled = true))
        assertEquals(AdPageMode.ALWAYS_SHOWN, state.modeFor(11, stripAdsEnabled = true))
        assertEquals(AdPageMode.NORMAL, state.modeFor(12, stripAdsEnabled = true))

        assertTrue(state.isEffectiveBlocked(10, stripAdsEnabled = true))
        assertFalse(state.isEffectiveBlocked(11, stripAdsEnabled = true))

        // Show once masks blocked display in reader, but not download mode (allowShowOnce = false).
        state.showOnce(10)
        assertEquals(AdPageMode.SHOWN_ONCE, state.modeFor(10, stripAdsEnabled = true))
        assertFalse(state.isEffectiveBlocked(10, stripAdsEnabled = true, allowShowOnce = true))
        assertTrue(state.isEffectiveBlocked(10, stripAdsEnabled = true, allowShowOnce = false))
        assertTrue(state.isBypassed(10))
        assertFalse(state.shouldAnalyzeFeatures(10, stripAdsEnabled = true))

        // Ending reader session clears showOnce without forgetting blocked status.
        state.endSession()
        assertEquals(AdPageMode.BLOCKED, state.modeFor(10, stripAdsEnabled = true))
        assertTrue(state.isEffectiveBlocked(10, stripAdsEnabled = true))
    }

    @Test
    fun alwaysShowAndRestoreBlockingPreserveUnderlyingBlockedState() {
        val state = GalleryAdPageState()
        state.loadPersisted(blocked = setOf(10), alwaysShown = emptySet())

        state.showOnce(10)
        state.alwaysShow(10)
        assertEquals(AdPageMode.ALWAYS_SHOWN, state.modeFor(10, stripAdsEnabled = true))
        assertTrue(state.isAlwaysShown(10))
        assertFalse(state.isEffectiveBlocked(10, stripAdsEnabled = true, allowShowOnce = false))

        // Restoring blocking clears both alwaysShow and showOnce, revealing underlying blocked status.
        assertTrue(state.restoreBlocking(10, stripAdsEnabled = true))
        assertEquals(AdPageMode.BLOCKED, state.modeFor(10, stripAdsEnabled = true))
        assertFalse(state.isBypassed(10))

        // Normal page restored stays normal.
        state.alwaysShow(5)
        assertFalse(state.restoreBlocking(5, stripAdsEnabled = true))
        assertEquals(AdPageMode.NORMAL, state.modeFor(5, stripAdsEnabled = true))
    }

    @Test
    fun manualMarkAndAutoBlockRespectBypassRules() {
        val state = GalleryAdPageState()
        state.loadPersisted(blocked = emptySet(), alwaysShown = setOf(18))

        // Auto-blocking tail skips always-shown pages.
        val newlyBlocked = state.markBlockedRespectingBypass(listOf(17, 18, 19))
        assertEquals(listOf(17, 19), newlyBlocked)
        assertTrue(state.isEffectiveBlocked(17, stripAdsEnabled = true))
        assertFalse(state.isEffectiveBlocked(18, stripAdsEnabled = true))
        assertTrue(state.isEffectiveBlocked(19, stripAdsEnabled = true))

        // Manual mark clears any bypass and blocks immediately.
        state.markManuallyBlocked(18)
        assertEquals(AdPageMode.BLOCKED, state.modeFor(18, stripAdsEnabled = true))
        assertFalse(state.isAlwaysShown(18))

        state.unmarkBlocked(18)
        assertEquals(AdPageMode.NORMAL, state.modeFor(18, stripAdsEnabled = true))
    }

    @Test
    fun externalScannerEventsRespectBypassAndShowOnce() {
        val state = GalleryAdPageState()
        state.loadPersisted(blocked = emptySet(), alwaysShown = setOf(18))
        state.showOnce(17)

        assertFalse(state.applyExternalEvent(18, isBlocked = true, stripAdsEnabled = true))
        assertFalse(state.isEffectiveBlocked(18, stripAdsEnabled = true))

        // Shown-once page remembers block for future sessions without failing current display.
        assertFalse(state.applyExternalEvent(17, isBlocked = true, stripAdsEnabled = true))
        state.endSession()
        assertTrue(state.isEffectiveBlocked(17, stripAdsEnabled = true))

        // Unbypassed page triggers immediate failure notification.
        assertTrue(state.applyExternalEvent(19, isBlocked = true, stripAdsEnabled = true))
        assertFalse(state.applyExternalEvent(19, isBlocked = false, stripAdsEnabled = true))
        assertFalse(state.isEffectiveBlocked(19, stripAdsEnabled = true))
    }

    @Test
    fun disablingAdStrippingForcesNormalAndDisablesAnalysis() {
        val state = GalleryAdPageState()
        state.loadPersisted(blocked = setOf(10), alwaysShown = emptySet())

        assertEquals(AdPageMode.NORMAL, state.modeFor(10, stripAdsEnabled = false))
        assertFalse(state.isEffectiveBlocked(10, stripAdsEnabled = false))
        assertFalse(state.shouldAnalyzeFeatures(11, stripAdsEnabled = false))
    }
}
