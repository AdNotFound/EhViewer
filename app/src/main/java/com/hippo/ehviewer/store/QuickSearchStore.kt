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
package com.hippo.ehviewer.store

import com.hippo.ehviewer.EhDB
import com.hippo.ehviewer.dao.QuickSearch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean

object QuickSearchStore {
    private val queue = SerialDbWriteQueue("QuickSearchStore")
    private val loadRequested = AtomicBoolean(false)

    private val _items = MutableStateFlow<List<QuickSearch>>(emptyList())
    val items: StateFlow<List<QuickSearch>> = _items.asStateFlow()

    fun loadIfNeeded() {
        if (loadRequested.compareAndSet(false, true)) {
            queue.enqueue("load") {
                _items.value = EhDB.allQuickSearch
            }
        }
    }

    fun add(quickSearch: QuickSearch) {
        queue.enqueue("add") {
            EhDB.insertQuickSearch(quickSearch)
            _items.update { current ->
                if (current.any { it.id != null && it.id == quickSearch.id }) {
                    current
                } else {
                    current + quickSearch
                }
            }
        }
    }

    fun update(quickSearch: QuickSearch) {
        val updated = quickSearch.copy()
        _items.update { current ->
            current.map { item ->
                if (updated.id != null && item.id == updated.id) {
                    updated
                } else {
                    item
                }
            }
        }
        queue.enqueue("update") {
            runCatching {
                EhDB.updateQuickSearch(updated)
            }.onFailure { error ->
                runCatching { _items.value = EhDB.allQuickSearch }
                throw error
            }
        }
    }

    fun delete(quickSearch: QuickSearch) {
        _items.update { current ->
            current.filterNot { item ->
                if (quickSearch.id != null) {
                    item.id == quickSearch.id
                } else {
                    item === quickSearch
                }
            }
        }
        queue.enqueue("delete") {
            runCatching {
                EhDB.deleteQuickSearch(quickSearch)
            }.onFailure { error ->
                runCatching { _items.value = EhDB.allQuickSearch }
                throw error
            }
        }
    }

    fun move(fromPosition: Int, toPosition: Int) {
        if (fromPosition == toPosition || fromPosition < 0 || toPosition < 0) return
        _items.update { current ->
            if (fromPosition in current.indices && toPosition in current.indices) {
                current.toMutableList().apply {
                    add(toPosition, removeAt(fromPosition))
                }
            } else {
                current
            }
        }
        queue.enqueue("move") {
            runCatching {
                EhDB.moveQuickSearch(fromPosition, toPosition)
            }.onFailure { error ->
                runCatching { _items.value = EhDB.allQuickSearch }
                throw error
            }
        }
    }

    fun invalidateAndReload() {
        loadRequested.set(true)
        queue.enqueue("reload") {
            _items.value = EhDB.allQuickSearch
        }
    }

    fun flushBlocking(timeoutMs: Long = SerialDbWriteQueue.DEFAULT_FLUSH_TIMEOUT_MS): Boolean =
        queue.flushBlocking(timeoutMs)
}
