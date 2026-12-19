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
    BYPASSED,
    NORMAL,
    ;

    fun availableActions(): List<AdPageAction> = when (this) {
        BLOCKED -> listOf(AdPageAction.SHOW_PAGE)
        BYPASSED -> listOf(AdPageAction.RESTORE_BLOCKING)
        NORMAL -> listOf(AdPageAction.MARK_AS_AD)
    }
}

enum class AdPageAction {
    SHOW_PAGE,
    RESTORE_BLOCKING,
    MARK_AS_AD,
}

data class AdPageMarkUndo(
    val pageIndex: Int,
    val hash: Long?,
    val hashAdded: Boolean,
)

/**
 * Single authoritative in-memory state machine for per-page ad blocking and
 * user bypass overrides within a gallery session.
 *
 * State precedence for a page:
 * - [AdPageMode.BYPASSED]: persistently bypassed (overrides any blocked mark,
 *   while retaining underlying blocked status so [restoreBlocking] can re-block).
 * - [AdPageMode.BLOCKED]: blocked from display/download when ad stripping is enabled.
 * - [AdPageMode.NORMAL]: neither blocked nor bypassed.
 */
class GalleryAdPageState {
    private val lock = Any()
    private val blockedPages = HashSet<Int>()
    private val bypassedPages = HashSet<Int>()

    fun loadPersisted(blocked: Collection<Int>, bypassed: Collection<Int>) {
        synchronized(lock) {
            blockedPages.addAll(blocked)
            bypassedPages.addAll(bypassed)
        }
    }

    fun modeFor(index: Int, stripAdsEnabled: Boolean): AdPageMode = synchronized(lock) {
        when {
            !stripAdsEnabled -> AdPageMode.NORMAL
            index in bypassedPages -> AdPageMode.BYPASSED
            index in blockedPages -> AdPageMode.BLOCKED
            else -> AdPageMode.NORMAL
        }
    }

    fun isEffectiveBlocked(index: Int, stripAdsEnabled: Boolean): Boolean = synchronized(lock) {
        stripAdsEnabled && index !in bypassedPages && index in blockedPages
    }

    fun isBypassed(index: Int): Boolean = synchronized(lock) {
        index in bypassedPages
    }

    fun shouldAnalyzeFeatures(index: Int, stripAdsEnabled: Boolean): Boolean = stripAdsEnabled && !isBypassed(index)

    fun bypass(index: Int) {
        synchronized(lock) {
            bypassedPages.add(index)
        }
    }

    /**
     * Clears any persistent bypass for [index].
     * Returns whether [index] is now effectively blocked.
     */
    fun restoreBlocking(index: Int, stripAdsEnabled: Boolean): Boolean = synchronized(lock) {
        bypassedPages.remove(index)
        stripAdsEnabled && index in blockedPages
    }

    fun markManuallyBlocked(index: Int) {
        synchronized(lock) {
            bypassedPages.remove(index)
            blockedPages.add(index)
        }
    }

    fun unmarkBlocked(index: Int) {
        synchronized(lock) {
            blockedPages.remove(index)
        }
    }

    fun markBlockedRespectingBypass(indices: Collection<Int>): List<Int> = synchronized(lock) {
        val added = ArrayList<Int>(indices.size)
        for (page in indices) {
            if (page in bypassedPages) continue
            if (blockedPages.add(page)) {
                added.add(page)
            }
        }
        added
    }

    /**
     * Applies an external scanner/block event.
     * Returns true when the reader should surface an ad-blocked failure immediately.
     */
    fun applyExternalEvent(
        pageIndex: Int,
        isBlocked: Boolean,
        stripAdsEnabled: Boolean,
    ): Boolean = synchronized(lock) {
        if (isBlocked) {
            if (pageIndex !in bypassedPages) {
                blockedPages.add(pageIndex)
            }
            stripAdsEnabled && pageIndex !in bypassedPages
        } else {
            blockedPages.remove(pageIndex)
            false
        }
    }

    fun blockedSnapshot(): Set<Int> = synchronized(lock) {
        blockedPages.toSet()
    }

    fun bypassedSnapshot(): Set<Int> = synchronized(lock) {
        bypassedPages.toSet()
    }
}
