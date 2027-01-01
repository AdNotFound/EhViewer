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
import com.hippo.ehviewer.dao.LocalFavoriteInfo
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class LocalFavoritesSnapshot(
    val items: List<GalleryInfo>,
    val totalCount: Int?,
)

object LocalFavoritesStore {
    private val queue = SerialDbWriteQueue("LocalFavoritesStore")

    private val stateLock = Any()
    private val gidSet = ConcurrentHashMap.newKeySet<Long>()
    private val optimisticState = HashMap<Long, Pair<Long, Boolean>>()
    private val opSeq = AtomicLong(0L)
    private val warmStarted = AtomicBoolean(false)

    @Volatile
    private var hydrated = false

    private val _updates = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val updates: SharedFlow<Unit> = _updates.asSharedFlow()

    fun warmAsync() {
        if (!warmStarted.compareAndSet(false, true)) return
        queue.enqueue("warm") { reloadFromDb() }
    }

    fun contains(gid: Long): Boolean {
        if (!hydrated) {
            warmAsync()
        }
        return gidSet.contains(gid)
    }

    // For background parser threads only: before hydration completes
    // (cold start, import reload) the in-memory set can false-negative,
    // so fall back to one DB query. UI callers keep using contains()
    // to stay off the DB on the main thread.
    fun containsWithDbFallback(gid: Long): Boolean {
        if (hydrated) {
            return gidSet.contains(gid)
        }
        warmAsync()
        return EhDB.containLocalFavorites(gid)
    }

    suspend fun query(keyword: String?): LocalFavoritesSnapshot = queue.runSerialized {
        if (keyword.isNullOrEmpty()) {
            val items = EhDB.allLocalFavorites
            items.forEach { it.favoriteNote = LocalFavoriteNoteStore.get(it.gid) }
            reconcileGidSet(items.mapTo(HashSet(items.size)) { it.gid })
            hydrated = true
            LocalFavoritesSnapshot(items = items, totalCount = items.size)
        } else {
            val items = EhDB.searchLocalFavorites(keyword)
            items.forEach { it.favoriteNote = LocalFavoriteNoteStore.get(it.gid) }
            LocalFavoritesSnapshot(items = items, totalCount = null)
        }
    }

    fun putAsync(info: GalleryInfo) {
        val snapshot = snapshotInfo(info)
        val seq = markOptimistic(snapshot.gid, present = true)
        queue.enqueue("putAsync") {
            try {
                EhDB.putLocalFavorites(snapshot)
            } finally {
                clearOptimisticIfMatches(snapshot.gid, seq)
                _updates.tryEmit(Unit)
            }
        }
    }

    fun putAsync(items: List<GalleryInfo>) {
        if (items.isEmpty()) return
        val snapshots = items.map { snapshotInfo(it) }
        val seqByGid = markOptimisticBatch(snapshots.map { it.gid }, present = true)
        queue.enqueue("putAsyncBatch") {
            try {
                EhDB.putLocalFavorites(snapshots)
            } finally {
                clearOptimisticBatch(seqByGid)
                _updates.tryEmit(Unit)
            }
        }
    }

    fun removeAsync(gid: Long) {
        LocalFavoriteNoteStore.remove(gid)
        val seq = markOptimistic(gid, present = false)
        queue.enqueue("removeAsync") {
            try {
                EhDB.removeLocalFavorites(gid)
            } finally {
                clearOptimisticIfMatches(gid, seq)
                _updates.tryEmit(Unit)
            }
        }
    }

    fun removeAsync(gids: LongArray) {
        if (gids.isEmpty()) return
        val gidsCopy = gids.copyOf()
        LocalFavoriteNoteStore.remove(gidsCopy)
        val seqByGid = markOptimisticBatch(gidsCopy.asList(), present = false)
        queue.enqueue("removeAsyncBatch") {
            try {
                EhDB.removeLocalFavorites(gidsCopy)
            } finally {
                clearOptimisticBatch(seqByGid)
                _updates.tryEmit(Unit)
            }
        }
    }

    fun invalidateAndReload() {
        hydrated = false
        warmStarted.set(true)
        queue.enqueue("reload") { reloadFromDb() }
    }

    fun flushBlocking(timeoutMs: Long = SerialDbWriteQueue.DEFAULT_FLUSH_TIMEOUT_MS): Boolean =
        queue.flushBlocking(timeoutMs)

    private fun reloadFromDb() {
        val dbGids = EhDB.allLocalFavoriteGids.toHashSet()
        reconcileGidSet(dbGids)
        hydrated = true
        _updates.tryEmit(Unit)
    }

    private fun reconcileGidSet(dbGids: MutableSet<Long>) {
        synchronized(stateLock) {
            for ((gid, state) in optimisticState) {
                if (state.second) {
                    dbGids.add(gid)
                } else {
                    dbGids.remove(gid)
                }
            }
            val it = gidSet.iterator()
            while (it.hasNext()) {
                if (it.next() !in dbGids) {
                    it.remove()
                }
            }
            gidSet.addAll(dbGids)
        }
    }

    private fun snapshotInfo(info: GalleryInfo): LocalFavoriteInfo = if (info is LocalFavoriteInfo) {
        LocalFavoriteInfo(info).apply {
            time = if (info.time != 0L) info.time else System.currentTimeMillis()
        }
    } else {
        LocalFavoriteInfo(info).apply {
            time = System.currentTimeMillis()
        }
    }

    private fun markOptimistic(gid: Long, present: Boolean): Long = synchronized(stateLock) {
        val seq = opSeq.incrementAndGet()
        optimisticState[gid] = seq to present
        if (present) gidSet.add(gid) else gidSet.remove(gid)
        seq
    }

    private fun markOptimisticBatch(gids: List<Long>, present: Boolean): List<Pair<Long, Long>> =
        synchronized(stateLock) {
            gids.map { gid ->
                val seq = opSeq.incrementAndGet()
                optimisticState[gid] = seq to present
                if (present) gidSet.add(gid) else gidSet.remove(gid)
                gid to seq
            }
        }

    private fun clearOptimisticIfMatches(gid: Long, seq: Long) {
        synchronized(stateLock) {
            if (optimisticState[gid]?.first == seq) {
                optimisticState.remove(gid)
            }
        }
    }

    private fun clearOptimisticBatch(seqByGid: List<Pair<Long, Long>>) {
        synchronized(stateLock) {
            for ((gid, seq) in seqByGid) {
                if (optimisticState[gid]?.first == seq) {
                    optimisticState.remove(gid)
                }
            }
        }
    }
}
