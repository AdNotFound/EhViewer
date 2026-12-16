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

/**
 * Single authoritative in-memory state machine for per-page ad blocking and
 * user bypass overrides within a gallery session.
 *
 * State precedence for a page:
 * - [AdPageMode.ALWAYS_SHOWN]: persistently bypassed (overrides any blocked mark,
 *   while retaining underlying blocked status so [restoreBlocking] can re-block).
 * - [AdPageMode.SHOWN_ONCE]: temporarily revealed for the current reader session.
 * - [AdPageMode.BLOCKED]: blocked from display/download when ad stripping is enabled.
 * - [AdPageMode.NORMAL]: neither blocked nor bypassed.
 */
class GalleryAdPageState {
    private val lock = Any()
    private val blockedPages = HashSet<Int>()
    private val alwaysShownPages = HashSet<Int>()
    private val shownOncePages = HashSet<Int>()

    fun loadPersisted(blocked: Collection<Int>, alwaysShown: Collection<Int>) {
        synchronized(lock) {
            blockedPages.addAll(blocked)
            alwaysShownPages.addAll(alwaysShown)
        }
    }

    fun modeFor(index: Int, stripAdsEnabled: Boolean): AdPageMode = synchronized(lock) {
        if (!stripAdsEnabled) return@synchronized AdPageMode.NORMAL
        AdPageInteraction.modeFor(
            isBlocked = index in blockedPages,
            shownOnce = index in shownOncePages,
            alwaysShown = index in alwaysShownPages,
        )
    }

    fun isEffectiveBlocked(
        index: Int,
        stripAdsEnabled: Boolean,
        allowShowOnce: Boolean = true,
    ): Boolean = synchronized(lock) {
        if (!stripAdsEnabled) return@synchronized false
        if (index in alwaysShownPages) return@synchronized false
        if (allowShowOnce && index in shownOncePages) return@synchronized false
        index in blockedPages
    }

    fun isBypassed(index: Int): Boolean = synchronized(lock) {
        index in alwaysShownPages || index in shownOncePages
    }

    fun isAlwaysShown(index: Int): Boolean = synchronized(lock) {
        index in alwaysShownPages
    }

    fun shouldAnalyzeFeatures(index: Int, stripAdsEnabled: Boolean): Boolean = stripAdsEnabled && !isBypassed(index)

    fun showOnce(index: Int) {
        synchronized(lock) {
            shownOncePages.add(index)
        }
    }

    fun alwaysShow(index: Int) {
        synchronized(lock) {
            shownOncePages.remove(index)
            alwaysShownPages.add(index)
        }
    }

    /**
     * Clears any temporary or persistent bypass for [index].
     * Returns whether [index] is now effectively blocked.
     */
    fun restoreBlocking(index: Int, stripAdsEnabled: Boolean): Boolean = synchronized(lock) {
        shownOncePages.remove(index)
        alwaysShownPages.remove(index)
        stripAdsEnabled && index in blockedPages
    }

    fun endSession() {
        synchronized(lock) {
            shownOncePages.clear()
        }
    }

    fun markManuallyBlocked(index: Int) {
        synchronized(lock) {
            shownOncePages.remove(index)
            alwaysShownPages.remove(index)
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
            if (page in alwaysShownPages) continue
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
            if (pageIndex !in alwaysShownPages) {
                blockedPages.add(pageIndex)
            }
            stripAdsEnabled &&
                pageIndex !in alwaysShownPages &&
                pageIndex !in shownOncePages
        } else {
            blockedPages.remove(pageIndex)
            false
        }
    }

    fun blockedSnapshot(): Set<Int> = synchronized(lock) {
        blockedPages.toSet()
    }

    fun alwaysShownSnapshot(): Set<Int> = synchronized(lock) {
        alwaysShownPages.toSet()
    }
}
