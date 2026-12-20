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
package com.hippo.ehviewer.spider

import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.adblock.AdPageAction
import com.hippo.ehviewer.adblock.AdPageMode

data class AdPageStateSnapshot(
    val blockedPages: Set<Int> = emptySet(),
    val bypassedPages: Set<Int> = emptySet(),
)

/**
 * Single persisted source of truth for per-gallery ad-blocked and bypassed pages,
 * backed by [SpiderInfo] in the local disk cache.
 */
object AdPageStateStore {
    fun loadSnapshot(gid: Long): AdPageStateSnapshot {
        val info = readFromCache(gid) ?: return AdPageStateSnapshot()
        return AdPageStateSnapshot(
            blockedPages = info.blockedAdPagesSnapshot(),
            bypassedPages = info.bypassedAdPagesSnapshot(),
        )
    }

    fun loadEffectiveBlockedPages(gid: Long): Set<Int> {
        if (!Settings.stripExtraneousAds) return emptySet()
        return readFromCache(gid)?.blockedAdPagesSnapshot().orEmpty()
    }

    fun loadBypassedPages(gid: Long): Set<Int> = readFromCache(gid)?.bypassedAdPagesSnapshot().orEmpty()

    fun modeFor(gid: Long, pageIndex: Int): AdPageMode {
        if (!Settings.stripExtraneousAds) return AdPageMode.NORMAL
        val info = readFromCache(gid) ?: return AdPageMode.NORMAL
        return when {
            info.isBypassedAdPage(pageIndex) -> AdPageMode.BYPASSED
            pageIndex in info.storedBlockedAdPagesSnapshot() -> AdPageMode.BLOCKED
            else -> AdPageMode.NORMAL
        }
    }

    fun applyPreviewAction(
        gid: Long,
        token: String,
        totalPages: Int,
        pageIndex: Int,
        action: AdPageAction,
    ) {
        val info = readFromCache(gid) ?: SpiderInfo(gid, token, totalPages).apply {
            hasAds = true
        }
        when (action) {
            AdPageAction.SHOW_PAGE -> {
                info.addBypassedAdPage(pageIndex)
                info.saveToCache()
            }
            AdPageAction.RESTORE_BLOCKING -> {
                info.removeBypassedAdPage(pageIndex)
                info.saveToCache()
            }
            AdPageAction.MARK_AS_AD -> {
                info.removeBypassedAdPage(pageIndex)
                info.addBlockedAdPage(pageIndex)
                info.saveToCache()
                ThumbnailAdScanner.notifyAdBlocked(gid, pageIndex, true)
            }
        }
    }

    fun persistBlockedPages(
        gid: Long,
        token: String,
        totalPages: Int,
        pages: Collection<Int>,
    ): List<Int> {
        if (pages.isEmpty()) return emptyList()
        val info = readFromCache(gid) ?: SpiderInfo(gid, token, totalPages).apply {
            hasAds = true
        }
        val newlyBlocked = ArrayList<Int>(pages.size)
        for (page in pages) {
            if (info.addBlockedAdPage(page)) {
                newlyBlocked.add(page)
            }
        }
        if (newlyBlocked.isNotEmpty()) {
            info.saveToCache()
        }
        return newlyBlocked
    }
}
