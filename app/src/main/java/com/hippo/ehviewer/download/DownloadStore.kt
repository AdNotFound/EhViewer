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

import com.hippo.ehviewer.EhDB
import com.hippo.ehviewer.dao.DownloadDirname
import com.hippo.ehviewer.dao.DownloadInfo
import com.hippo.ehviewer.dao.DownloadLabel
import com.hippo.ehviewer.store.SerialDbWriteQueue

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

class DownloadStore(
    private val queue: SerialDbWriteQueue = SerialDbWriteQueue(TAG),
) {
    fun upsertDownload(item: DownloadInfo) {
        val snapshot = DownloadInfoSnapshot.from(item)
        queue.enqueue("upsertDownloads") {
            EhDB.withDbTransaction { db ->
                db.downloadsDao().upsert(listOf(snapshot.toDownloadInfo()))
            }
        }
    }

    fun upsertDownloads(items: List<DownloadInfo>) {
        if (items.isEmpty()) return
        val snapshots = items.map { DownloadInfoSnapshot.from(it) }
        queue.enqueue("upsertDownloads") {
            EhDB.withDbTransaction { db ->
                db.downloadsDao().upsert(snapshots.map { it.toDownloadInfo() })
            }
        }
    }

    fun deleteDownloads(gids: List<Long>, removeDirnames: Boolean) {
        if (gids.isEmpty()) return
        val gidCopy = gids.toList()
        queue.enqueue("deleteDownloads") {
            EhDB.withDbTransaction { db ->
                val downloadsDao = db.downloadsDao()
                val dirnameDao = if (removeDirnames) db.downloadDirnameDao() else null
                gidCopy.chunked(SQLITE_BIND_CHUNK_SIZE).forEach { chunk ->
                    downloadsDao.deleteByGids(chunk)
                    dirnameDao?.deleteByGids(chunk)
                }
            }
        }
    }

    fun putDownloadDirname(gid: Long, dirname: String?) {
        queue.enqueue("putDownloadDirname") {
            EhDB.withDbTransaction { db ->
                db.downloadDirnameDao().upsert(DownloadDirname(gid, dirname))
            }
        }
    }

    fun removeDownloadDirnames(gids: List<Long>) {
        if (gids.isEmpty()) return
        val gidCopy = gids.toList()
        queue.enqueue("removeDownloadDirnames") {
            EhDB.withDbTransaction { db ->
                val dirnameDao = db.downloadDirnameDao()
                gidCopy.chunked(SQLITE_BIND_CHUNK_SIZE).forEach { chunk ->
                    dirnameDao.deleteByGids(chunk)
                }
            }
        }
    }

    fun addLabel(label: DownloadLabel) {
        val snapshot = DownloadLabelSnapshot.from(label) ?: return
        queue.enqueue("addLabel") {
            EhDB.withDbTransaction { db ->
                db.downloadLabelDao().insert(snapshot.toDownloadLabel())
            }
        }
    }

    fun updateLabels(labels: List<DownloadLabel>) {
        if (labels.isEmpty()) return
        val snapshots = labels.mapNotNull { DownloadLabelSnapshot.from(it) }
        if (snapshots.isEmpty()) return
        queue.enqueue("updateLabels") {
            EhDB.withDbTransaction { db ->
                val labelDao = db.downloadLabelDao()
                snapshots.forEach { snapshot ->
                    labelDao.updateTimeByLabel(snapshot.label, snapshot.time)
                }
            }
        }
    }

    fun renameLabel(from: String, to: String) {
        queue.enqueue("renameLabel") {
            EhDB.withDbTransaction { db ->
                db.downloadLabelDao().renameLabel(from, to)
                db.downloadsDao().renameLabel(from, to)
            }
        }
    }

    fun deleteLabel(label: String) {
        queue.enqueue("deleteLabel") {
            EhDB.withDbTransaction { db ->
                db.downloadLabelDao().deleteByLabel(label)
                db.downloadsDao().clearLabel(label)
            }
        }
    }

    fun putHistory(info: DownloadInfo) {
        val snapshot = DownloadInfoSnapshot.from(info)
        queue.enqueue("putHistory") {
            EhDB.putHistoryInfo(snapshot.toDownloadInfo())
        }
    }

    fun flushBlocking(timeoutMs: Long = DEFAULT_FLUSH_TIMEOUT_MS): Boolean = queue.flushBlocking(timeoutMs)

    companion object {
        private const val TAG = "DownloadStore"
        private const val SQLITE_BIND_CHUNK_SIZE = 500
        const val DEFAULT_FLUSH_TIMEOUT_MS = SerialDbWriteQueue.DEFAULT_FLUSH_TIMEOUT_MS
    }
}
