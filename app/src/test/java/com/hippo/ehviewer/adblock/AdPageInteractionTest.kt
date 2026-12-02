package com.hippo.ehviewer.adblock

import org.junit.Assert.assertEquals
import org.junit.Test

class AdPageInteractionTest {
    @Test
    fun persistentAllowanceTakesPrecedenceOverTemporaryAllowance() {
        assertEquals(
            AdPageMode.ALWAYS_SHOWN,
            AdPageInteraction.modeFor(isBlocked = true, shownOnce = true, alwaysShown = true),
        )
    }

    @Test
    fun temporaryAllowanceMasksButDoesNotForgetBlockedState() {
        assertEquals(
            AdPageMode.SHOWN_ONCE,
            AdPageInteraction.modeFor(isBlocked = true, shownOnce = true, alwaysShown = false),
        )
    }

    @Test
    fun blockedStateIsShownWhenThereIsNoAllowance() {
        assertEquals(
            AdPageMode.BLOCKED,
            AdPageInteraction.modeFor(isBlocked = true, shownOnce = false, alwaysShown = false),
        )
    }

    @Test
    fun normalPageRemainsNormalWithoutAnAllowance() {
        assertEquals(
            AdPageMode.NORMAL,
            AdPageInteraction.modeFor(isBlocked = false, shownOnce = false, alwaysShown = false),
        )
    }

    @Test
    fun blockedPageOffersTemporaryShowOnly() {
        assertEquals(
            listOf(AdPageAction.SHOW_ONCE),
            AdPageInteraction.actionsFor(AdPageMode.BLOCKED),
        )
    }

    @Test
    fun temporarilyShownPageOffersKeepVisibleOrRestoreBlocking() {
        assertEquals(
            listOf(AdPageAction.ALWAYS_SHOW, AdPageAction.RESTORE_BLOCKING),
            AdPageInteraction.actionsFor(AdPageMode.SHOWN_ONCE),
        )
    }

    @Test
    fun persistentlyShownPageCanRestoreBlocking() {
        assertEquals(
            listOf(AdPageAction.RESTORE_BLOCKING),
            AdPageInteraction.actionsFor(AdPageMode.ALWAYS_SHOWN),
        )
    }

    @Test
    fun normalPageOffersSingleManualMarkAction() {
        assertEquals(
            listOf(AdPageAction.MARK_AS_AD),
            AdPageInteraction.actionsFor(AdPageMode.NORMAL),
        )
    }
}
