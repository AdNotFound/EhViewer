package com.hippo.ehviewer.spider

import com.hippo.ehviewer.Settings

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
