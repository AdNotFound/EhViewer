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
import com.hippo.ehviewer.client.data.MyTagSortMode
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
    suspend fun moveMyTags(
        tagIds: Collection<Int>,
        targetTagSet: Int,
        currentTagSet: Int,
    ): MyTagsPageResult

    suspend fun renameMyTagSet(
        tagSet: Int,
        name: String,
        enable: Boolean,
        color: String,
    ): MyTagsPageResult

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
    val currentTagSetColor: String = "",
    val currentTagSetEnabled: Boolean = true,
    val filterMode: MyTagFilterMode = MyTagFilterMode.ALL,
    val sortMode: MyTagSortMode = MyTagSortMode.DEFAULT,
    val searchQuery: String = "",
    val allCount: Int = 0,
    val filteredRows: List<MyTagDisplayRow> = emptyList(),
    val selectedTagIds: Set<Int> = emptySet(),
    val isMutating: Boolean = false,
) {
    val isEmptyTagSet: Boolean get() = allCount == 0
    val isSelectionMode: Boolean get() = selectedTagIds.isNotEmpty()
    val selectedCount: Int get() = selectedTagIds.size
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
 * duplicate-tag routing, sorting, multi-select batch actions, tagset editing, and undo restoration.
 */
class MyTagsController(
    private val gateway: MyTagsGateway,
) {
    private val allRows = mutableListOf<MyTagDisplayRow>()
    private val pendingTagIds = hashSetOf<Int>()
    private val selectedTagIds = linkedSetOf<Int>()

    private var hasLoaded: Boolean = false
    private var tagSets: List<MyTagSet> = emptyList()
    var currentTagSet: Int = 1
        private set
    var currentTagSetName: String = ""
        private set
    var currentTagSetColor: String = ""
        private set
    var currentTagSetEnabled: Boolean = true
        private set
    private var apiUid: Long = -1L
    private var apiKey: String = ""

    var filterMode: MyTagFilterMode = MyTagFilterMode.ALL
        private set
    var sortMode: MyTagSortMode = MyTagSortMode.DEFAULT
        private set
    var searchQuery: String = ""
        private set

    private var loadGeneration: Long = 0L
    private var isMutating: Boolean = false

    fun restoreState(
        tagSet: Int,
        mode: MyTagFilterMode,
        query: String,
        sort: MyTagSortMode = MyTagSortMode.DEFAULT,
    ) {
        currentTagSet = tagSet.coerceAtLeast(1)
        filterMode = mode
        sortMode = sort
        searchQuery = query.trim()
    }

    fun findTagById(tagId: Int): MyTagItem? = allRows.firstOrNull { it.item.tagId == tagId }?.item

    fun snapshot(): MyTagsUiState = MyTagsUiState(
        hasLoaded = hasLoaded,
        tagSets = tagSets,
        currentTagSet = currentTagSet,
        currentTagSetName = currentTagSetName,
        currentTagSetColor = currentTagSetColor,
        currentTagSetEnabled = currentTagSetEnabled,
        filterMode = filterMode,
        sortMode = sortMode,
        searchQuery = searchQuery,
        allCount = allRows.size,
        filteredRows = MyTagsStateLogic.filterRows(allRows, filterMode, searchQuery, sortMode, selectedTagIds),
        selectedTagIds = selectedTagIds.toSet(),
        isMutating = isMutating,
    )

    fun setFilterMode(mode: MyTagFilterMode): MyTagsUiState {
        filterMode = mode
        return snapshot()
    }

    fun setSortMode(mode: MyTagSortMode): MyTagsUiState {
        sortMode = mode
        return snapshot()
    }

    fun setSearchQuery(query: String): MyTagsUiState {
        searchQuery = query.trim()
        return snapshot()
    }

    fun enterSelectionMode(tagId: Int): MyTagsUiState {
        if (allRows.any { it.item.tagId == tagId }) {
            selectedTagIds.add(tagId)
        }
        return snapshot()
    }

    fun toggleSelection(tagId: Int): MyTagsUiState {
        if (!selectedTagIds.remove(tagId) && allRows.any { it.item.tagId == tagId }) {
            selectedTagIds.add(tagId)
        }
        return snapshot()
    }

    fun selectAllFiltered(): MyTagsUiState {
        val visibleIds = MyTagsStateLogic.filterRows(allRows, filterMode, searchQuery, sortMode)
            .map { it.item.tagId }
        if (visibleIds.isNotEmpty() && visibleIds.all { it in selectedTagIds }) {
            selectedTagIds.removeAll(visibleIds.toSet())
        } else {
            selectedTagIds.addAll(visibleIds)
        }
        return snapshot()
    }

    fun clearSelection(): MyTagsUiState {
        selectedTagIds.clear()
        return snapshot()
    }

    suspend fun load(tagSet: Int = currentTagSet): MyTagsActionResult {
        val targetTagSet = tagSet.coerceAtLeast(1)
        currentTagSet = targetTagSet
        val generation = ++loadGeneration
        isMutating = false
        selectedTagIds.clear()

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
    ): MyTagsActionResult = editTagSet(
        name = currentTagSetName,
        color = currentTagSetColor,
        enable = enable,
        onStateChanged = onStateChanged,
    )

    suspend fun editTagSet(
        name: String,
        color: String,
        enable: Boolean = currentTagSetEnabled,
        onStateChanged: (MyTagsUiState) -> Unit,
    ): MyTagsActionResult {
        if (isMutating) return MyTagsActionResult.Ignored
        val targetTagSet = currentTagSet
        val generation = loadGeneration
        val prevName = currentTagSetName
        val prevColor = currentTagSetColor
        val prevEnabled = currentTagSetEnabled
        val trimmedName = name.trim()
        val nameChanged = trimmedName.isNotEmpty() && trimmedName != prevName
        val settingsChanged = color != prevColor || enable != prevEnabled
        if (!nameChanged && !settingsChanged) return MyTagsActionResult.Applied

        currentTagSetName = trimmedName.ifEmpty { prevName }
        currentTagSetColor = color
        currentTagSetEnabled = enable
        isMutating = true
        onStateChanged(snapshot())

        val result = runCatching {
            var page: MyTagsPageResult? = null
            if (nameChanged) {
                page = gateway.renameMyTagSet(
                    tagSet = targetTagSet,
                    name = trimmedName,
                    enable = prevEnabled,
                    color = prevColor,
                )
            }
            if (settingsChanged || page == null) {
                page = gateway.updateMyTagSet(
                    tagSet = targetTagSet,
                    enable = enable,
                    color = color,
                    name = currentTagSetName,
                )
            }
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
                currentTagSetName = prevName
                currentTagSetColor = prevColor
                currentTagSetEnabled = prevEnabled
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
    ): MyTagsActionResult = deleteTagIds(listOf(item.tagId), onStateChanged)

    suspend fun deleteSelectedTags(
        onStateChanged: (MyTagsUiState) -> Unit,
    ): MyTagsActionResult {
        val ids = selectedTagIds.toList()
        if (ids.isEmpty()) return MyTagsActionResult.Ignored
        return deleteTagIds(ids, onStateChanged)
    }

    suspend fun moveSelectedTags(
        targetTagSet: Int,
        onStateChanged: (MyTagsUiState) -> Unit,
    ): MyTagsActionResult {
        if (isMutating) return MyTagsActionResult.Ignored
        val ids = selectedTagIds.toList()
        if (ids.isEmpty() || targetTagSet == currentTagSet) return MyTagsActionResult.Ignored
        val sourceTagSet = currentTagSet
        val generation = loadGeneration
        isMutating = true
        onStateChanged(snapshot())

        val result = runCatching {
            val page = gateway.moveMyTags(ids, targetTagSet, sourceTagSet)
            page to buildRows(page.tags)
        }
        if (generation != loadGeneration || sourceTagSet != currentTagSet) {
            return MyTagsActionResult.Ignored
        }
        isMutating = false
        return result.fold(
            onSuccess = { (page, rows) ->
                selectedTagIds.clear()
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

    suspend fun batchUpdateSelectedTags(
        watch: Boolean? = null,
        hidden: Boolean? = null,
        color: String? = null,
        onStateChanged: (MyTagsUiState) -> Unit,
    ): MyTagsActionResult {
        if (isMutating || selectedTagIds.isEmpty()) return MyTagsActionResult.Ignored
        if (apiUid <= 0L || apiKey.isEmpty()) {
            return MyTagsActionResult.MissingCredentials
        }
        val targetTagSet = currentTagSet
        val generation = loadGeneration
        val targetIds = selectedTagIds.toList()
        isMutating = true
        onStateChanged(snapshot())

        var firstError: Throwable? = null
        for (tagId in targetIds) {
            if (generation != loadGeneration || targetTagSet != currentTagSet) {
                isMutating = false
                return MyTagsActionResult.Ignored
            }
            val index = allRows.indexOfFirst { it.item.tagId == tagId }
            if (index < 0) continue
            val currentItem = allRows[index].item
            val nextWatch = watch ?: currentItem.watched
            val nextHidden = hidden ?: currentItem.hidden
            val nextColor = color ?: currentItem.color
            val nextWeight = when {
                watch == true && currentItem.weight < 0 -> 10
                hidden == true && currentItem.weight > 0 -> -10
                else -> currentItem.weight
            }
            val result = runCatching {
                gateway.updateMyTag(
                    apiUid = apiUid,
                    apiKey = apiKey,
                    tagId = tagId,
                    watch = nextWatch,
                    hidden = nextHidden,
                    weight = nextWeight,
                    color = nextColor,
                )
            }
            if (generation != loadGeneration || targetTagSet != currentTagSet) {
                isMutating = false
                return MyTagsActionResult.Ignored
            }
            result.onSuccess {
                allRows[index] = allRows[index].copy(
                    item = currentItem.copy(
                        watched = nextWatch,
                        hidden = nextHidden,
                        weight = nextWeight,
                        color = nextColor,
                    ),
                    isPending = false,
                )
            }.onFailure { error ->
                if (firstError == null) firstError = error
            }
        }
        isMutating = false
        val err = firstError
        if (err != null) {
            onStateChanged(snapshot())
            return MyTagsActionResult.Failed(err, isEmpty = allRows.isEmpty())
        }
        selectedTagIds.clear()
        onStateChanged(snapshot())
        return MyTagsActionResult.Applied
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

    private suspend fun deleteTagIds(
        tagIds: List<Int>,
        onStateChanged: (MyTagsUiState) -> Unit,
    ): MyTagsActionResult {
        if (isMutating || tagIds.isEmpty()) return MyTagsActionResult.Ignored
        val targetTagSet = currentTagSet
        val generation = loadGeneration
        isMutating = true
        onStateChanged(snapshot())

        val result = runCatching {
            val page = gateway.deleteMyTags(tagIds, targetTagSet)
            page to buildRows(page.tags)
        }
        if (generation != loadGeneration || targetTagSet != currentTagSet) {
            return MyTagsActionResult.Ignored
        }
        isMutating = false
        return result.fold(
            onSuccess = { (page, rows) ->
                selectedTagIds.clear()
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
