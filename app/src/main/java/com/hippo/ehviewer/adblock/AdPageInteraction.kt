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
