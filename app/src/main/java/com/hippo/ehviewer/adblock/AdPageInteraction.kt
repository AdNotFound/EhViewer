package com.hippo.ehviewer.adblock

enum class AdPageMode {
    BLOCKED,
    SHOWN_ONCE,
    ALWAYS_SHOWN,
    NORMAL,
}

enum class AdPageAction {
    SHOW_ONCE,
    ALWAYS_SHOW,
    RESTORE_BLOCKING,
    MARK_AS_AD,
}

object AdPageInteraction {
    fun modeFor(isBlocked: Boolean, shownOnce: Boolean, alwaysShown: Boolean): AdPageMode = when {
        alwaysShown -> AdPageMode.ALWAYS_SHOWN
        shownOnce -> AdPageMode.SHOWN_ONCE
        isBlocked -> AdPageMode.BLOCKED
        else -> AdPageMode.NORMAL
    }

    fun actionsFor(mode: AdPageMode): List<AdPageAction> = when (mode) {
        AdPageMode.BLOCKED -> listOf(AdPageAction.SHOW_ONCE)
        AdPageMode.SHOWN_ONCE -> listOf(AdPageAction.ALWAYS_SHOW, AdPageAction.RESTORE_BLOCKING)
        AdPageMode.ALWAYS_SHOWN -> listOf(AdPageAction.RESTORE_BLOCKING)
        AdPageMode.NORMAL -> listOf(AdPageAction.MARK_AS_AD)
    }
}

data class AdPageMarkUndo(
    val pageIndex: Int,
    val hash: Long?,
    val hashAdded: Boolean,
)
