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
package com.hippo.ehviewer.client.data

import java.util.Locale

data class MyTagSet(
    val number: Int,
    val name: String,
)

data class MyTagItem(
    val tagId: Int,
    val namespace: String,
    val key: String,
    val watched: Boolean,
    val hidden: Boolean,
    val color: String,
    val weight: Int,
) {
    init {
        require(!(watched && hidden)) { "Tag cannot be both watched and hidden: $rawTag" }
    }

    val rawTag: String
        get() = if (namespace.isEmpty() || namespace == "temp") key else "$namespace:$key"
}

data class MyTagsPageResult(
    val tagSets: List<MyTagSet>,
    val currentTagSet: Int,
    val tagSetName: String,
    val tagSetEnabled: Boolean,
    val tagSetColor: String,
    val tags: List<MyTagItem>,
    val apiUid: Long,
    val apiKey: String,
)

enum class MyTagFilterMode {
    ALL,
    WATCHED,
    HIDDEN,
}

enum class MyTagSortMode {
    DEFAULT,
    WEIGHT_DESC,
    NAME_ASC,
}

data class MyTagDisplayRow(
    val item: MyTagItem,
    val translated: String?,
    val searchHaystack: String,
    val isPending: Boolean = false,
    val isSelected: Boolean = false,
)

object MyTagsStateLogic {
    fun buildRow(item: MyTagItem, translated: String?, isPending: Boolean = false): MyTagDisplayRow {
        val rawLower = item.rawTag.lowercase(Locale.ROOT)
        val haystack = if (translated != null) {
            "$rawLower\n${translated.lowercase(Locale.ROOT)}"
        } else {
            rawLower
        }
        return MyTagDisplayRow(
            item = item,
            translated = translated,
            searchHaystack = haystack,
            isPending = isPending,
        )
    }

    fun filterRows(
        rows: List<MyTagDisplayRow>,
        mode: MyTagFilterMode,
        query: String,
        sortMode: MyTagSortMode = MyTagSortMode.DEFAULT,
        selectedTagIds: Set<Int> = emptySet(),
    ): List<MyTagDisplayRow> {
        val normalizedQuery = query.trim().lowercase(Locale.ROOT)
        val filtered = ArrayList<MyTagDisplayRow>(rows.size)
        for (row in rows) {
            val modeMatch = when (mode) {
                MyTagFilterMode.ALL -> true
                MyTagFilterMode.WATCHED -> row.item.watched
                MyTagFilterMode.HIDDEN -> row.item.hidden
            }
            if (!modeMatch) continue
            if (normalizedQuery.isNotEmpty() && normalizedQuery !in row.searchHaystack) continue
            val selected = row.item.tagId in selectedTagIds
            filtered.add(if (row.isSelected == selected) row else row.copy(isSelected = selected))
        }
        when (sortMode) {
            MyTagSortMode.DEFAULT -> Unit
            MyTagSortMode.WEIGHT_DESC -> filtered.sortWith(
                compareByDescending<MyTagDisplayRow> { it.item.weight }
                    .thenBy { it.item.rawTag.lowercase(Locale.ROOT) },
            )

            MyTagSortMode.NAME_ASC -> filtered.sortBy {
                (it.translated ?: it.item.rawTag).lowercase(Locale.ROOT)
            }
        }
        return filtered
    }

    fun toggleWatch(item: MyTagItem): MyTagItem {
        val nextWatch = !item.watched
        return item.copy(
            watched = nextWatch,
            hidden = if (nextWatch) false else item.hidden,
        )
    }

    fun toggleHide(item: MyTagItem): MyTagItem {
        val nextHide = !item.hidden
        return item.copy(
            watched = if (nextHide) false else item.watched,
            hidden = nextHide,
        )
    }

    fun findByRawTag(rows: List<MyTagDisplayRow>, rawTag: String): MyTagDisplayRow? {
        val target = rawTag.trim().lowercase(Locale.ROOT)
        if (target.isEmpty()) return null
        return rows.firstOrNull { it.item.rawTag.lowercase(Locale.ROOT) == target }
    }

    fun formatWeight(weight: Int): String = if (weight > 0) "+$weight" else weight.toString()
}
