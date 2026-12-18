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

object HistoryStore {
    private val queue = SerialDbWriteQueue("HistoryStore")

    fun recordHistory(info: GalleryInfo) {
        val snapshot = HistoryInfo(info).apply {
            time = System.currentTimeMillis()
        }
        queue.enqueue("recordHistory") {
            EhDB.upsertHistoryInfo(snapshot)
        }
    }

    fun updateFavoriteSlot(gid: Long, slot: Int) {
        queue.enqueue("updateFavoriteSlot") {
            EhDB.updateHistoryFavSlot(gid, slot)
        }
    }

    fun updateFavoriteSlots(gids: LongArray, slot: Int) {
        if (gids.isEmpty()) return
        val gidsCopy = gids.copyOf()
        queue.enqueue("updateFavoriteSlots") {
            EhDB.updateHistoryFavSlots(gidsCopy, slot)
        }
    }

    fun flushBlocking(timeoutMs: Long = SerialDbWriteQueue.DEFAULT_FLUSH_TIMEOUT_MS): Boolean =
        queue.flushBlocking(timeoutMs)
}
