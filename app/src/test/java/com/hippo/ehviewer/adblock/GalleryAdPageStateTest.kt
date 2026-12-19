package com.hippo.ehviewer.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryAdPageStateTest {
    @Test
    fun persistedStateFollowsExpectedPrecedenceAndActions() {
        val state = GalleryAdPageState()
        state.loadPersisted(blocked = setOf(10, 11), bypassed = setOf(11))

        assertEquals(AdPageMode.BLOCKED, state.modeFor(10, stripAdsEnabled = true))
        assertEquals(AdPageMode.BYPASSED, state.modeFor(11, stripAdsEnabled = true))
        assertEquals(AdPageMode.NORMAL, state.modeFor(12, stripAdsEnabled = true))

        assertEquals(listOf(AdPageAction.SHOW_PAGE), AdPageMode.BLOCKED.availableActions())
        assertEquals(listOf(AdPageAction.RESTORE_BLOCKING), AdPageMode.BYPASSED.availableActions())
        assertEquals(listOf(AdPageAction.MARK_AS_AD), AdPageMode.NORMAL.availableActions())

        assertTrue(state.isEffectiveBlocked(10, stripAdsEnabled = true))
        assertFalse(state.isEffectiveBlocked(11, stripAdsEnabled = true))
        assertTrue(state.isBypassed(11))
        assertFalse(state.shouldAnalyzeFeatures(11, stripAdsEnabled = true))
    }

    @Test
    fun bypassAndRestoreBlockingPreserveUnderlyingBlockedState() {
        val state = GalleryAdPageState()
        state.loadPersisted(blocked = setOf(10), bypassed = emptySet())

        state.bypass(10)
        assertEquals(AdPageMode.BYPASSED, state.modeFor(10, stripAdsEnabled = true))
        assertTrue(state.isBypassed(10))
        assertFalse(state.isEffectiveBlocked(10, stripAdsEnabled = true))

        // Restoring blocking clears bypass, revealing underlying blocked status.
        assertTrue(state.restoreBlocking(10, stripAdsEnabled = true))
        assertEquals(AdPageMode.BLOCKED, state.modeFor(10, stripAdsEnabled = true))
        assertFalse(state.isBypassed(10))

        // Normal page restored stays normal.
        state.bypass(5)
        assertFalse(state.restoreBlocking(5, stripAdsEnabled = true))
        assertEquals(AdPageMode.NORMAL, state.modeFor(5, stripAdsEnabled = true))
    }

    @Test
    fun manualMarkAndAutoBlockRespectBypassRules() {
        val state = GalleryAdPageState()
        state.loadPersisted(blocked = emptySet(), bypassed = setOf(18))

        // Auto-blocking tail skips bypassed pages.
        val newlyBlocked = state.markBlockedRespectingBypass(listOf(17, 18, 19))
        assertEquals(listOf(17, 19), newlyBlocked)
        assertTrue(state.isEffectiveBlocked(17, stripAdsEnabled = true))
        assertFalse(state.isEffectiveBlocked(18, stripAdsEnabled = true))
        assertTrue(state.isEffectiveBlocked(19, stripAdsEnabled = true))

        // Manual mark clears any bypass and blocks immediately.
        state.markManuallyBlocked(18)
        assertEquals(AdPageMode.BLOCKED, state.modeFor(18, stripAdsEnabled = true))
        assertFalse(state.isBypassed(18))

        state.unmarkBlocked(18)
        assertEquals(AdPageMode.NORMAL, state.modeFor(18, stripAdsEnabled = true))
    }

    @Test
    fun externalScannerEventsRespectBypass() {
        val state = GalleryAdPageState()
        state.loadPersisted(blocked = emptySet(), bypassed = setOf(18))

        assertFalse(state.applyExternalEvent(18, isBlocked = true, stripAdsEnabled = true))
        assertFalse(state.isEffectiveBlocked(18, stripAdsEnabled = true))

        // Unbypassed page triggers immediate failure notification.
        assertTrue(state.applyExternalEvent(19, isBlocked = true, stripAdsEnabled = true))
        assertFalse(state.applyExternalEvent(19, isBlocked = false, stripAdsEnabled = true))
        assertFalse(state.isEffectiveBlocked(19, stripAdsEnabled = true))
    }

    @Test
    fun disablingAdStrippingForcesNormalAndDisablesAnalysis() {
        val state = GalleryAdPageState()
        state.loadPersisted(blocked = setOf(10), bypassed = emptySet())

        assertEquals(AdPageMode.NORMAL, state.modeFor(10, stripAdsEnabled = false))
        assertFalse(state.isEffectiveBlocked(10, stripAdsEnabled = false))
        assertFalse(state.shouldAnalyzeFeatures(11, stripAdsEnabled = false))
    }
}
