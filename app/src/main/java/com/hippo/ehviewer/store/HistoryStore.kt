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
import com.hippo.ehviewer.client.data.GalleryInfo
import com.hippo.ehviewer.dao.HistoryInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object HistoryStore {
    private sealed interface Op {
        class Record(val info: HistoryInfo) : Op
        class UpdateSlot(val gid: Long, val slot: Int) : Op
        class UpdateSlots(val gids: LongArray, val slot: Int) : Op
        class Flush(val latch: CountDownLatch) : Op
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val ops = Channel<Op>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (op in ops) {
                when (op) {
                    is Op.Flush -> op.latch.countDown()
                    else -> runCatching {
                        when (op) {
                            is Op.Record -> EhDB.upsertHistoryInfo(op.info)
                            is Op.UpdateSlot -> EhDB.updateHistoryFavSlot(op.gid, op.slot)
                            is Op.UpdateSlots -> EhDB.updateHistoryFavSlots(op.gids, op.slot)
                            is Op.Flush -> Unit
                        }
                    }.onFailure {
                        it.printStackTrace()
                    }
                }
            }
        }
    }

    fun recordHistory(info: GalleryInfo) {
        val snapshot = HistoryInfo(info).apply {
            time = System.currentTimeMillis()
        }
        ops.trySend(Op.Record(snapshot))
    }

    fun updateFavoriteSlot(gid: Long, slot: Int) {
        ops.trySend(Op.UpdateSlot(gid, slot))
    }

    fun updateFavoriteSlots(gids: LongArray, slot: Int) {
        if (gids.isEmpty()) {
            return
        }
        ops.trySend(Op.UpdateSlots(gids.copyOf(), slot))
    }

    fun flushBlocking(timeoutMs: Long = 10_000L): Boolean {
        val latch = CountDownLatch(1)
        ops.trySend(Op.Flush(latch))
        return runCatching {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
    }
}
