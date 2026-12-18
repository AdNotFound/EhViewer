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
package com.hippo.ehviewer.download

import android.util.Log
import com.hippo.ehviewer.EhDB
import com.hippo.ehviewer.dao.DownloadDirname
import com.hippo.ehviewer.dao.DownloadInfo
import com.hippo.ehviewer.dao.DownloadLabel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

data class DownloadInfoSnapshot(
    val gid: Long,
    val token: String?,
    val title: String?,
    val titleJpn: String?,
    val thumb: String?,
    val category: Int,
    val posted: String?,
    val uploader: String?,
    val rating: Float,
    val simpleLanguage: String?,
    val state: Int,
    val legacy: Int,
    val time: Long,
    val label: String?,
) {
    fun toDownloadInfo(): DownloadInfo = DownloadInfo().apply {
        gid = this@DownloadInfoSnapshot.gid
        token = this@DownloadInfoSnapshot.token
        title = this@DownloadInfoSnapshot.title
        titleJpn = this@DownloadInfoSnapshot.titleJpn
        thumb = this@DownloadInfoSnapshot.thumb
        category = this@DownloadInfoSnapshot.category
        posted = this@DownloadInfoSnapshot.posted
        uploader = this@DownloadInfoSnapshot.uploader
        rating = this@DownloadInfoSnapshot.rating
        simpleLanguage = this@DownloadInfoSnapshot.simpleLanguage
        state = this@DownloadInfoSnapshot.state
        legacy = this@DownloadInfoSnapshot.legacy
        time = this@DownloadInfoSnapshot.time
        label = this@DownloadInfoSnapshot.label
    }

    companion object {
        fun from(info: DownloadInfo): DownloadInfoSnapshot = DownloadInfoSnapshot(
            gid = info.gid,
            token = info.token,
            title = info.title,
            titleJpn = info.titleJpn,
            thumb = info.thumb,
            category = info.category,
            posted = info.posted,
            uploader = info.uploader,
            rating = info.rating,
            simpleLanguage = info.simpleLanguage,
            state = info.state,
            legacy = info.legacy,
            time = info.time,
            label = info.label,
        )
    }
}

data class DownloadLabelSnapshot(
    val label: String,
    val time: Long,
) {
    fun toDownloadLabel(): DownloadLabel = DownloadLabel(
        id = null,
        label = label,
        time = time,
    )

    companion object {
        fun from(raw: DownloadLabel): DownloadLabelSnapshot? {
            val labelName = raw.label ?: return null
            return DownloadLabelSnapshot(
                label = labelName,
                time = raw.time,
            )
        }
    }
}

interface DownloadStoreAdapter {
    fun upsertDownloads(items: List<DownloadInfoSnapshot>)
    fun deleteDownloads(gids: List<Long>, removeDirnames: Boolean)
    fun putDownloadDirname(gid: Long, dirname: String?)
    fun removeDownloadDirnames(gids: List<Long>)
    fun addLabel(label: DownloadLabelSnapshot)
    fun updateLabels(labels: List<DownloadLabelSnapshot>)
    fun renameLabel(from: String, to: String)
    fun deleteLabel(label: String)
    fun putHistory(item: DownloadInfoSnapshot)
}

object RoomDownloadStoreAdapter : DownloadStoreAdapter {
    private const val SQLITE_BIND_CHUNK_SIZE = 500

    override fun upsertDownloads(items: List<DownloadInfoSnapshot>) {
        if (items.isEmpty()) return
        EhDB.withDbTransaction { db ->
            db.downloadsDao().upsert(items.map { it.toDownloadInfo() })
        }
    }

    override fun deleteDownloads(gids: List<Long>, removeDirnames: Boolean) {
        if (gids.isEmpty()) return
        EhDB.withDbTransaction { db ->
            val downloadsDao = db.downloadsDao()
            val dirnameDao = if (removeDirnames) db.downloadDirnameDao() else null
            gids.chunked(SQLITE_BIND_CHUNK_SIZE).forEach { chunk ->
                downloadsDao.deleteByGids(chunk)
                dirnameDao?.deleteByGids(chunk)
            }
        }
    }

    override fun putDownloadDirname(gid: Long, dirname: String?) {
        EhDB.withDbTransaction { db ->
            db.downloadDirnameDao().upsert(DownloadDirname(gid, dirname))
        }
    }

    override fun removeDownloadDirnames(gids: List<Long>) {
        if (gids.isEmpty()) return
        EhDB.withDbTransaction { db ->
            val dirnameDao = db.downloadDirnameDao()
            gids.chunked(SQLITE_BIND_CHUNK_SIZE).forEach { chunk ->
                dirnameDao.deleteByGids(chunk)
            }
        }
    }

    override fun addLabel(label: DownloadLabelSnapshot) {
        EhDB.withDbTransaction { db ->
            db.downloadLabelDao().insert(label.toDownloadLabel())
        }
    }

    override fun updateLabels(labels: List<DownloadLabelSnapshot>) {
        if (labels.isEmpty()) return
        EhDB.withDbTransaction { db ->
            val labelDao = db.downloadLabelDao()
            labels.forEach { snapshot ->
                labelDao.updateTimeByLabel(snapshot.label, snapshot.time)
            }
        }
    }

    override fun renameLabel(from: String, to: String) {
        EhDB.withDbTransaction { db ->
            db.downloadLabelDao().renameLabel(from, to)
            db.downloadsDao().renameLabel(from, to)
        }
    }

    override fun deleteLabel(label: String) {
        EhDB.withDbTransaction { db ->
            db.downloadLabelDao().deleteByLabel(label)
            db.downloadsDao().clearLabel(label)
        }
    }

    override fun putHistory(item: DownloadInfoSnapshot) {
        EhDB.putHistoryInfo(item.toDownloadInfo())
    }
}

class DownloadStore(
    private val adapter: DownloadStoreAdapter = RoomDownloadStoreAdapter,
    dispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    fun upsertDownload(item: DownloadInfo) {
        val snapshot = DownloadInfoSnapshot.from(item)
        enqueue("upsertDownloads") {
            adapter.upsertDownloads(listOf(snapshot))
        }
    }

    fun upsertDownloads(items: List<DownloadInfo>) {
        if (items.isEmpty()) return
        val snapshots = items.map { DownloadInfoSnapshot.from(it) }
        enqueue("upsertDownloads") {
            adapter.upsertDownloads(snapshots)
        }
    }

    fun deleteDownloads(gids: List<Long>, removeDirnames: Boolean) {
        if (gids.isEmpty()) return
        val gidCopy = gids.toList()
        enqueue("deleteDownloads") {
            adapter.deleteDownloads(gidCopy, removeDirnames)
        }
    }

    fun putDownloadDirname(gid: Long, dirname: String?) {
        enqueue("putDownloadDirname") {
            adapter.putDownloadDirname(gid, dirname)
        }
    }

    fun removeDownloadDirnames(gids: List<Long>) {
        if (gids.isEmpty()) return
        val gidCopy = gids.toList()
        enqueue("removeDownloadDirnames") {
            adapter.removeDownloadDirnames(gidCopy)
        }
    }

    fun addLabel(label: DownloadLabel) {
        val snapshot = DownloadLabelSnapshot.from(label) ?: return
        enqueue("addLabel") {
            adapter.addLabel(snapshot)
        }
    }

    fun updateLabels(labels: List<DownloadLabel>) {
        if (labels.isEmpty()) return
        val snapshots = labels.mapNotNull { DownloadLabelSnapshot.from(it) }
        if (snapshots.isEmpty()) return
        enqueue("updateLabels") {
            adapter.updateLabels(snapshots)
        }
    }

    fun renameLabel(from: String, to: String) {
        enqueue("renameLabel") {
            adapter.renameLabel(from, to)
        }
    }

    fun deleteLabel(label: String) {
        enqueue("deleteLabel") {
            adapter.deleteLabel(label)
        }
    }

    fun putHistory(info: DownloadInfo) {
        val snapshot = DownloadInfoSnapshot.from(info)
        enqueue("putHistory") {
            adapter.putHistory(snapshot)
        }
    }

    fun flushBlocking(timeoutMs: Long = DEFAULT_FLUSH_TIMEOUT_MS): Boolean {
        val latch = CountDownLatch(1)
        scope.launch {
            latch.countDown()
        }
        return try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    private fun enqueue(opName: String, block: () -> Unit) {
        scope.launch {
            runCatching(block).onFailure {
                Log.e(TAG, "DownloadStore operation failed: $opName", it)
            }
        }
    }

    companion object {
        private const val TAG = "DownloadStore"
        const val DEFAULT_FLUSH_TIMEOUT_MS = 10_000L
    }
}
