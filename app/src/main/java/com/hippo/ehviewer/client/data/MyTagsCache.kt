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
package com.hippo.ehviewer.client.data

import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class CachedMyTagMatch(
    val item: MyTagItem,
    val tagSetNumber: Int,
    val tagSetColor: String,
    val apiUid: Long,
    val apiKey: String,
) {
    /**
     * Effective highlight color matching E-Hentai's precedence:
     * per-tag custom color overrides the tagset default color (when watched).
     */
    val effectiveColor: String
        get() = when {
            item.color.isNotEmpty() -> item.color
            item.watched && tagSetColor.isNotEmpty() -> tagSetColor
            else -> ""
        }
}

/**
 * Thread-safe in-memory cache of loaded My Tags keyed by account + site so
 * [com.hippo.ehviewer.ui.fragment.MyTagsFragment] and
 * [com.hippo.ehviewer.ui.scene.GalleryDetailScene] share one source of truth
 * without cross-account or cross-site leakage.
 */
object MyTagsCache {
    private data class ScopeKey(val memberId: String, val site: Int)

    private data class CachedTagSet(
        val tagSetNumber: Int,
        val tagSetEnabled: Boolean,
        val tagSetColor: String,
        val apiUid: Long,
        val apiKey: String,
        val tagsByRawLower: Map<String, MyTagItem>,
    )

    private val lock = Any()
    private val cacheVersion = AtomicLong(0L)
    private var activeScope: ScopeKey? = null

    val version: Long get() = cacheVersion.get()
    private val tagSets = LinkedHashMap<Int, CachedTagSet>()
    private val attemptedPrefetchScopes = HashSet<ScopeKey>()

    fun hasLoaded(memberId: String?, site: Int): Boolean {
        val key = scopeOrNull(memberId, site) ?: return false
        synchronized(lock) {
            return activeScope == key && tagSets.isNotEmpty()
        }
    }

    /**
     * Marks a session-scoped silent prefetch attempt for [memberId] + [site].
     * Returns true only on the first call for that scope so detail scenes never
     * spam `/mytags` on repeated failures.
     */
    fun tryAcquirePrefetchSlot(memberId: String?, site: Int): Boolean {
        val key = scopeOrNull(memberId, site) ?: return false
        synchronized(lock) {
            if (activeScope == key && tagSets.isNotEmpty()) return false
            return attemptedPrefetchScopes.add(key)
        }
    }

    fun updateFromPage(memberId: String?, site: Int, page: MyTagsPageResult) {
        val key = scopeOrNull(memberId, site) ?: return
        val map = LinkedHashMap<String, MyTagItem>(page.tags.size)
        for (item in page.tags) {
            map[item.rawTag.lowercase(Locale.ROOT)] = item
        }
        synchronized(lock) {
            if (activeScope != key) {
                tagSets.clear()
                activeScope = key
            }
            tagSets[page.currentTagSet] = CachedTagSet(
                tagSetNumber = page.currentTagSet,
                tagSetEnabled = page.tagSetEnabled,
                tagSetColor = page.tagSetColor,
                apiUid = page.apiUid,
                apiKey = page.apiKey,
                tagsByRawLower = map,
            )
            cacheVersion.incrementAndGet()
        }
    }

    fun updateTag(memberId: String?, site: Int, tagSetNumber: Int, updated: MyTagItem) {
        val key = scopeOrNull(memberId, site) ?: return
        synchronized(lock) {
            if (activeScope != key) return
            val existing = tagSets[tagSetNumber] ?: return
            val nextMap = LinkedHashMap(existing.tagsByRawLower)
            nextMap[updated.rawTag.lowercase(Locale.ROOT)] = updated
            tagSets[tagSetNumber] = existing.copy(tagsByRawLower = nextMap)
            cacheVersion.incrementAndGet()
        }
    }

    fun missingTagSets(memberId: String?, site: Int, availableTagSets: List<MyTagSet>): List<Int> {
        val key = scopeOrNull(memberId, site) ?: return emptyList()
        synchronized(lock) {
            if (activeScope != key) return availableTagSets.map { it.number }
            return availableTagSets.map { it.number }.filter { it !in tagSets }
        }
    }

    fun findTag(
        memberId: String?,
        site: Int,
        rawTag: String,
        includeDisabled: Boolean = false,
    ): CachedMyTagMatch? {
        val key = scopeOrNull(memberId, site) ?: return null
        val normalized = rawTag.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return null
        synchronized(lock) {
            if (activeScope != key) return null
            for (set in tagSets.values) {
                if (!includeDisabled && !set.tagSetEnabled) continue
                val found = set.tagsByRawLower[normalized]
                if (found != null) {
                    return CachedMyTagMatch(
                        item = found,
                        tagSetNumber = set.tagSetNumber,
                        tagSetColor = if (set.tagSetEnabled) set.tagSetColor else "",
                        apiUid = set.apiUid,
                        apiKey = set.apiKey,
                    )
                }
            }
            return null
        }
    }

    /**
     * Resolves the highest-priority highlight color across [rawTags] under a single lock acquisition.
     */
    fun findHighlightColor(
        memberId: String?,
        site: Int,
        rawTags: Array<String>?,
    ): String? {
        if (rawTags.isNullOrEmpty()) return null
        val key = scopeOrNull(memberId, site) ?: return null
        synchronized(lock) {
            if (activeScope != key || tagSets.isEmpty()) return null
            var bestColor: String? = null
            var bestWeight = Int.MIN_VALUE
            for (rawTag in rawTags) {
                val normalized = rawTag.trim().lowercase(Locale.ROOT)
                if (normalized.isEmpty()) continue
                for (set in tagSets.values) {
                    if (!set.tagSetEnabled) continue
                    val found = set.tagsByRawLower[normalized] ?: continue
                    val color = when {
                        found.color.isNotEmpty() -> found.color
                        found.watched && set.tagSetColor.isNotEmpty() -> set.tagSetColor
                        else -> ""
                    }
                    if (color.isNotEmpty() && found.weight > bestWeight) {
                        bestWeight = found.weight
                        bestColor = color
                    }
                }
            }
            return bestColor
        }
    }

    /**
     * One-shot session prefetch for all enabled/available tag sets in [memberId] + [site].
     * Invokes [onUpdated] after the first page and again if additional tag sets are loaded.
     */
    suspend fun fetchAndCacheAll(
        memberId: String?,
        site: Int,
        fetchPage: suspend (Int) -> MyTagsPageResult,
        onUpdated: suspend () -> Unit,
    ) {
        runCatching { fetchPage(1) }.onSuccess { firstPage ->
            updateFromPage(memberId, site, firstPage)
            onUpdated()
            val remaining = missingTagSets(memberId, site, firstPage.tagSets)
            if (remaining.isNotEmpty()) {
                var updated = false
                for (tagSetNum in remaining) {
                    runCatching { fetchPage(tagSetNum) }.onSuccess { extraPage ->
                        updateFromPage(memberId, site, extraPage)
                        updated = true
                    }
                }
                if (updated) {
                    onUpdated()
                }
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            activeScope = null
            tagSets.clear()
            attemptedPrefetchScopes.clear()
            cacheVersion.incrementAndGet()
        }
    }

    private fun scopeOrNull(memberId: String?, site: Int): ScopeKey? {
        val trimmed = memberId?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return ScopeKey(trimmed, site)
    }
}
