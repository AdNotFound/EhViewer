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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object QuickSearchStore {
    private sealed interface Op {
        data object Load : Op
        class Add(val quickSearch: QuickSearch) : Op
        class Delete(val quickSearch: QuickSearch) : Op
        class Move(val fromPosition: Int, val toPosition: Int) : Op
        class Flush(val latch: CountDownLatch) : Op
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val ops = Channel<Op>(Channel.UNLIMITED)
    private val loadRequested = AtomicBoolean(false)

    private val _items = MutableStateFlow<List<QuickSearch>>(emptyList())
    val items: StateFlow<List<QuickSearch>> = _items.asStateFlow()

    init {
        scope.launch {
            for (op in ops) {
                when (op) {
                    Op.Load -> {
                        runCatching {
                            _items.value = EhDB.allQuickSearch
                        }.onFailure {
                            it.printStackTrace()
                        }
                    }

                    is Op.Add -> {
                        runCatching {
                            EhDB.insertQuickSearch(op.quickSearch)
                            _items.update { current ->
                                if (current.any { it.id != null && it.id == op.quickSearch.id }) {
                                    current
                                } else {
                                    current + op.quickSearch
                                }
                            }
                        }.onFailure {
                            it.printStackTrace()
                        }
                    }

                    is Op.Delete -> {
                        runCatching {
                            EhDB.deleteQuickSearch(op.quickSearch)
                        }.onFailure {
                            it.printStackTrace()
                            runCatching { _items.value = EhDB.allQuickSearch }
                        }
                    }

                    is Op.Move -> {
                        runCatching {
                            EhDB.moveQuickSearch(op.fromPosition, op.toPosition)
                        }.onFailure {
                            it.printStackTrace()
                            runCatching { _items.value = EhDB.allQuickSearch }
                        }
                    }

                    is Op.Flush -> {
                        op.latch.countDown()
                    }
                }
            }
        }
    }

    fun loadIfNeeded() {
        if (loadRequested.compareAndSet(false, true)) {
            ops.trySend(Op.Load)
        }
    }

    fun add(quickSearch: QuickSearch) {
        ops.trySend(Op.Add(quickSearch))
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
        ops.trySend(Op.Delete(quickSearch))
    }

    fun move(fromPosition: Int, toPosition: Int) {
        if (fromPosition == toPosition || fromPosition < 0 || toPosition < 0) {
            return
        }
        _items.update { current ->
            if (fromPosition in current.indices && toPosition in current.indices) {
                current.toMutableList().apply {
                    add(toPosition, removeAt(fromPosition))
                }
            } else {
                current
            }
        }
        ops.trySend(Op.Move(fromPosition, toPosition))
    }

    fun invalidateAndReload() {
        loadRequested.set(true)
        ops.trySend(Op.Load)
    }

    fun flushBlocking(timeoutMs: Long = 10_000L): Boolean {
        val latch = CountDownLatch(1)
        ops.trySend(Op.Flush(latch))
        return runCatching {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
    }
}
