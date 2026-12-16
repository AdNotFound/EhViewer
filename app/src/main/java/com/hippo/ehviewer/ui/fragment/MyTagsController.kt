/*
 * Copyright 2026 EhViewer Contributors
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
package com.hippo.ehviewer.ui.fragment

import com.hippo.ehviewer.client.data.MyTagDisplayRow
import com.hippo.ehviewer.client.data.MyTagFilterMode
import com.hippo.ehviewer.client.data.MyTagItem
import com.hippo.ehviewer.client.data.MyTagSet
import com.hippo.ehviewer.client.data.MyTagsPageResult
import com.hippo.ehviewer.client.data.MyTagsStateLogic

/**
 * Seam for My Tags network & translation side effects so [MyTagsController]
 * can be exercised and unit-tested directly through one small interface.
 */
interface MyTagsGateway {
    suspend fun getMyTags(tagSet: Int): MyTagsPageResult
    suspend fun addMyTag(
        tag: String,
        watch: Boolean,
        hidden: Boolean,
        weight: Int,
        color: String,
        tagSet: Int,
    ): MyTagsPageResult

    suspend fun deleteMyTags(tagIds: Collection<Int>, tagSet: Int): MyTagsPageResult
    suspend fun updateMyTagSet(
        tagSet: Int,
        enable: Boolean,
        color: String,
        name: String,
    ): MyTagsPageResult

    suspend fun updateMyTag(
        apiUid: Long,
        apiKey: String,
        tagId: Int,
        watch: Boolean,
        hidden: Boolean,
        weight: Int,
        color: String,
    )

    fun fallbackApiUid(): Long
    fun translateTag(item: MyTagItem): String?
}

data class MyTagsUiState(
    val hasLoaded: Boolean = false,
    val tagSets: List<MyTagSet> = emptyList(),
    val currentTagSet: Int = 1,
    val currentTagSetName: String = "",
    val currentTagSetEnabled: Boolean = true,
    val filterMode: MyTagFilterMode = MyTagFilterMode.ALL,
    val searchQuery: String = "",
    val allCount: Int = 0,
    val filteredRows: List<MyTagDisplayRow> = emptyList(),
    val isMutating: Boolean = false,
) {
    val isEmptyTagSet: Boolean get() = allCount == 0
}

sealed interface MyTagsActionResult {
    data object Applied : MyTagsActionResult
    data object Ignored : MyTagsActionResult
    data object MissingCredentials : MyTagsActionResult
    data class Failed(val error: Throwable, val isEmpty: Boolean) : MyTagsActionResult
}

/**
 * Deep state & concurrency module for My Tags.
 * Owns stale-response discarding, mutation locking, optimistic updates with rollback,
 * duplicate-tag routing, and undo restoration behind a small UI-agnostic interface.
 */
class MyTagsController(
    private val gateway: MyTagsGateway,
) {
    private val allRows = mutableListOf<MyTagDisplayRow>()
    private val pendingTagIds = hashSetOf<Int>()

    private var hasLoaded: Boolean = false
    private var tagSets: List<MyTagSet> = emptyList()
    var currentTagSet: Int = 1
        private set
    private var currentTagSetName: String = ""
    private var currentTagSetColor: String = ""
    private var currentTagSetEnabled: Boolean = true
    private var apiUid: Long = -1L
    private var apiKey: String = ""

    var filterMode: MyTagFilterMode = MyTagFilterMode.ALL
        private set
    var searchQuery: String = ""
        private set

    private var loadGeneration: Long = 0L
    private var isMutating: Boolean = false

    fun restoreState(tagSet: Int, mode: MyTagFilterMode, query: String) {
        currentTagSet = tagSet.coerceAtLeast(1)
        filterMode = mode
        searchQuery = query.trim()
    }

    fun snapshot(): MyTagsUiState = MyTagsUiState(
        hasLoaded = hasLoaded,
        tagSets = tagSets,
        currentTagSet = currentTagSet,
        currentTagSetName = currentTagSetName,
        currentTagSetEnabled = currentTagSetEnabled,
        filterMode = filterMode,
        searchQuery = searchQuery,
        allCount = allRows.size,
        filteredRows = MyTagsStateLogic.filterRows(allRows, filterMode, searchQuery),
        isMutating = isMutating,
    )

    fun setFilterMode(mode: MyTagFilterMode): MyTagsUiState {
        filterMode = mode
        return snapshot()
    }

    fun setSearchQuery(query: String): MyTagsUiState {
        searchQuery = query.trim()
        return snapshot()
    }

    suspend fun load(tagSet: Int = currentTagSet): MyTagsActionResult {
        val targetTagSet = tagSet.coerceAtLeast(1)
        currentTagSet = targetTagSet
        val generation = ++loadGeneration
        isMutating = false

        val result = runCatching {
            val page = gateway.getMyTags(targetTagSet)
            page to buildRows(page.tags)
        }
        if (generation != loadGeneration || targetTagSet != currentTagSet) {
            return MyTagsActionResult.Ignored
        }
        return result.fold(
            onSuccess = { (page, rows) ->
                applyPage(page, rows)
                MyTagsActionResult.Applied
            },
            onFailure = { error ->
                MyTagsActionResult.Failed(error, isEmpty = allRows.isEmpty())
            },
        )
    }

    suspend fun toggleTagSetEnable(
        enable: Boolean,
        onStateChanged: (MyTagsUiState) -> Unit,
    ): MyTagsActionResult {
        if (isMutating) return MyTagsActionResult.Ignored
        val targetTagSet = currentTagSet
        val generation = loadGeneration
        val previous = currentTagSetEnabled
        currentTagSetEnabled = enable
        isMutating = true
        onStateChanged(snapshot())

        val result = runCatching {
            val page = gateway.updateMyTagSet(
                tagSet = targetTagSet,
                enable = enable,
                color = currentTagSetColor,
                name = currentTagSetName,
            )
            page to buildRows(page.tags)
        }
        if (generation != loadGeneration || targetTagSet != currentTagSet) {
            return MyTagsActionResult.Ignored
        }
        isMutating = false
        return result.fold(
            onSuccess = { (page, rows) ->
                applyPage(page, rows)
                onStateChanged(snapshot())
                MyTagsActionResult.Applied
            },
            onFailure = { error ->
                currentTagSetEnabled = previous
                onStateChanged(snapshot())
                MyTagsActionResult.Failed(error, isEmpty = allRows.isEmpty())
            },
        )
    }

    suspend fun updateTag(
        updated: MyTagItem,
        onStateChanged: (MyTagsUiState) -> Unit,
    ): MyTagsActionResult {
        if (apiUid <= 0L || apiKey.isEmpty()) {
            return MyTagsActionResult.MissingCredentials
        }
        val index = allRows.indexOfFirst { it.item.tagId == updated.tagId }
        if (index < 0) return MyTagsActionResult.Ignored
        if (!pendingTagIds.add(updated.tagId)) return MyTagsActionResult.Ignored

        val previousRow = allRows[index]
        val targetTagSet = currentTagSet
        val generation = loadGeneration
        allRows[index] = previousRow.copy(item = updated, isPending = true)
        onStateChanged(snapshot())

        val result = runCatching {
            gateway.updateMyTag(
                apiUid = apiUid,
                apiKey = apiKey,
                tagId = updated.tagId,
                watch = updated.watched,
                hidden = updated.hidden,
                weight = updated.weight,
                color = updated.color,
            )
        }
        pendingTagIds.remove(updated.tagId)
        if (generation != loadGeneration || targetTagSet != currentTagSet) {
            return MyTagsActionResult.Ignored
        }
        val currentIdx = allRows.indexOfFirst { it.item.tagId == updated.tagId }
        return result.fold(
            onSuccess = {
                if (currentIdx >= 0) {
                    allRows[currentIdx] = allRows[currentIdx].copy(isPending = false)
                    onStateChanged(snapshot())
                }
                MyTagsActionResult.Applied
            },
            onFailure = { error ->
                if (currentIdx >= 0) {
                    allRows[currentIdx] = previousRow.copy(isPending = false)
                    onStateChanged(snapshot())
                }
                MyTagsActionResult.Failed(error, isEmpty = allRows.isEmpty())
            },
        )
    }

    suspend fun addOrUpdateTag(
        rawTag: String,
        watch: Boolean,
        hidden: Boolean,
        weight: Int,
        color: String,
        onStateChanged: (MyTagsUiState) -> Unit,
    ): MyTagsActionResult {
        val duplicate = MyTagsStateLogic.findByRawTag(allRows, rawTag)
        if (duplicate != null) {
            return updateTag(
                duplicate.item.copy(
                    watched = watch,
                    hidden = hidden,
                    weight = weight,
                    color = color,
                ),
                onStateChanged = onStateChanged,
            )
        }
        return addTagInternal(rawTag, watch, hidden, weight, color, onStateChanged)
    }

    suspend fun deleteTag(
        item: MyTagItem,
        onStateChanged: (MyTagsUiState) -> Unit,
    ): MyTagsActionResult {
        if (isMutating) return MyTagsActionResult.Ignored
        val targetTagSet = currentTagSet
        val generation = loadGeneration
        isMutating = true
        onStateChanged(snapshot())

        val result = runCatching {
            val page = gateway.deleteMyTags(listOf(item.tagId), targetTagSet)
            page to buildRows(page.tags)
        }
        if (generation != loadGeneration || targetTagSet != currentTagSet) {
            return MyTagsActionResult.Ignored
        }
        isMutating = false
        return result.fold(
            onSuccess = { (page, rows) ->
                applyPage(page, rows)
                onStateChanged(snapshot())
                MyTagsActionResult.Applied
            },
            onFailure = { error ->
                onStateChanged(snapshot())
                MyTagsActionResult.Failed(error, isEmpty = allRows.isEmpty())
            },
        )
    }

    suspend fun restoreDeletedTag(
        item: MyTagItem,
        onStateChanged: (MyTagsUiState) -> Unit,
    ): MyTagsActionResult = addTagInternal(
        rawTag = item.rawTag,
        watch = item.watched,
        hidden = item.hidden,
        weight = item.weight,
        color = item.color,
        onStateChanged = onStateChanged,
    )

    private suspend fun addTagInternal(
        rawTag: String,
        watch: Boolean,
        hidden: Boolean,
        weight: Int,
        color: String,
        onStateChanged: (MyTagsUiState) -> Unit,
    ): MyTagsActionResult {
        if (isMutating) return MyTagsActionResult.Ignored
        val targetTagSet = currentTagSet
        val generation = loadGeneration
        isMutating = true
        onStateChanged(snapshot())

        val result = runCatching {
            val page = gateway.addMyTag(
                tag = rawTag,
                watch = watch,
                hidden = hidden,
                weight = weight,
                color = color,
                tagSet = targetTagSet,
            )
            page to buildRows(page.tags)
        }
        if (generation != loadGeneration || targetTagSet != currentTagSet) {
            return MyTagsActionResult.Ignored
        }
        isMutating = false
        return result.fold(
            onSuccess = { (page, rows) ->
                applyPage(page, rows)
                onStateChanged(snapshot())
                MyTagsActionResult.Applied
            },
            onFailure = { error ->
                onStateChanged(snapshot())
                MyTagsActionResult.Failed(error, isEmpty = allRows.isEmpty())
            },
        )
    }

    private fun buildRows(items: List<MyTagItem>): List<MyTagDisplayRow> =
        items.map { MyTagsStateLogic.buildRow(it, gateway.translateTag(it), isPending = false) }

    private fun applyPage(page: MyTagsPageResult, rows: List<MyTagDisplayRow>) {
        hasLoaded = true
        tagSets = page.tagSets
        currentTagSet = page.currentTagSet
        currentTagSetName = page.tagSetName
        currentTagSetColor = page.tagSetColor
        currentTagSetEnabled = page.tagSetEnabled
        apiUid = if (page.apiUid > 0L) page.apiUid else gateway.fallbackApiUid()
        apiKey = page.apiKey
        allRows.clear()
        allRows.addAll(rows)
        pendingTagIds.clear()
    }
}
