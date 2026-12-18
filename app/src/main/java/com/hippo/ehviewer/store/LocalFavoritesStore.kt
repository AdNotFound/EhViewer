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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class LocalFavoritesSnapshot(
    val items: List<GalleryInfo>,
    val totalCount: Int?,
)

object LocalFavoritesStore {
    private val ioDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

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
        if (!warmStarted.compareAndSet(false, true)) {
            return
        }
        scope.launch {
            reloadFromDb()
        }
    }

    fun contains(gid: Long): Boolean {
        if (!hydrated) {
            warmAsync()
        }
        return gidSet.contains(gid)
    }

    suspend fun query(keyword: String?): LocalFavoritesSnapshot = withContext(ioDispatcher) {
        if (keyword.isNullOrEmpty()) {
            val items = EhDB.allLocalFavorites
            reconcileGidSet(items.mapTo(HashSet(items.size)) { it.gid })
            hydrated = true
            LocalFavoritesSnapshot(items = items, totalCount = items.size)
        } else {
            val items = EhDB.searchLocalFavorites(keyword)
            LocalFavoritesSnapshot(items = items, totalCount = null)
        }
    }

    fun putAsync(info: GalleryInfo) {
        val snapshot = snapshotInfo(info)
        val seq = markOptimistic(snapshot.gid, present = true)
        scope.launch {
            runCatching {
                EhDB.putLocalFavorites(snapshot)
            }.onFailure {
                it.printStackTrace()
            }
            clearOptimisticIfMatches(snapshot.gid, seq)
            _updates.tryEmit(Unit)
        }
    }

    fun putAsync(items: List<GalleryInfo>) {
        if (items.isEmpty()) {
            return
        }
        val snapshots = items.map { snapshotInfo(it) }
        val seqByGid = markOptimisticBatch(snapshots.map { it.gid }, present = true)
        scope.launch {
            runCatching {
                EhDB.putLocalFavorites(snapshots)
            }.onFailure {
                it.printStackTrace()
            }
            clearOptimisticBatch(seqByGid)
            _updates.tryEmit(Unit)
        }
    }

    fun removeAsync(gid: Long) {
        val seq = markOptimistic(gid, present = false)
        scope.launch {
            runCatching {
                EhDB.removeLocalFavorites(gid)
            }.onFailure {
                it.printStackTrace()
            }
            clearOptimisticIfMatches(gid, seq)
            _updates.tryEmit(Unit)
        }
    }

    fun removeAsync(gids: LongArray) {
        if (gids.isEmpty()) {
            return
        }
        val gidsCopy = gids.copyOf()
        val seqByGid = markOptimisticBatch(gidsCopy.asList(), present = false)
        scope.launch {
            runCatching {
                EhDB.removeLocalFavorites(gidsCopy)
            }.onFailure {
                it.printStackTrace()
            }
            clearOptimisticBatch(seqByGid)
            _updates.tryEmit(Unit)
        }
    }

    fun invalidateAndReload() {
        warmStarted.set(true)
        scope.launch {
            reloadFromDb()
        }
    }

    fun flushBlocking(timeoutMs: Long = 10_000L): Boolean {
        val latch = CountDownLatch(1)
        scope.launch {
            latch.countDown()
        }
        return runCatching {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
    }

    private fun reloadFromDb() {
        runCatching {
            val dbGids = EhDB.allLocalFavoriteGids.toHashSet()
            reconcileGidSet(dbGids)
            hydrated = true
            _updates.tryEmit(Unit)
        }.onFailure {
            it.printStackTrace()
        }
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
            gidSet.retainAll(dbGids)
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
        if (present) {
            gidSet.add(gid)
        } else {
            gidSet.remove(gid)
        }
        seq
    }

    private fun markOptimisticBatch(gids: List<Long>, present: Boolean): List<Pair<Long, Long>> =
        synchronized(stateLock) {
            gids.map { gid ->
                val seq = opSeq.incrementAndGet()
                optimisticState[gid] = seq to present
                if (present) {
                    gidSet.add(gid)
                } else {
                    gidSet.remove(gid)
                }
                gid to seq
            }
        }

    private fun clearOptimisticIfMatches(gid: Long, seq: Long) {
        synchronized(stateLock) {
            val current = optimisticState[gid]
            if (current != null && current.first == seq) {
                optimisticState.remove(gid)
            }
        }
    }

    private fun clearOptimisticBatch(seqByGid: List<Pair<Long, Long>>) {
        synchronized(stateLock) {
            for ((gid, seq) in seqByGid) {
                val current = optimisticState[gid]
                if (current != null && current.first == seq) {
                    optimisticState.remove(gid)
                }
            }
        }
    }
}
