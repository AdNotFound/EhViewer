/*
 * Copyright 2016 Hippo Seven
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.hippo.ehviewer.download

import android.util.Log
import android.util.SparseLongArray
import androidx.collection.LongSparseArray
import androidx.core.util.size
import com.hippo.ehviewer.EhDB
import com.hippo.ehviewer.client.data.GalleryInfo
import com.hippo.ehviewer.dao.DownloadInfo
import com.hippo.ehviewer.dao.DownloadLabel
import com.hippo.ehviewer.spider.SpiderQueen
import com.hippo.ehviewer.spider.SpiderQueen.OnSpiderListener
import com.hippo.ehviewer.store.HistoryStore
import com.hippo.image.Image
import com.hippo.yorozuya.ConcurrentPool
import com.hippo.yorozuya.MathUtils
import com.hippo.yorozuya.ObjectUtils
import com.hippo.yorozuya.SimpleHandler
import com.hippo.yorozuya.collect.LongList
import java.util.concurrent.ConcurrentHashMap

object DownloadManager : OnSpiderListener {
    // All download info list
    private val mAllInfoList: ArrayList<DownloadInfo>

    // All download info map
    private val mAllInfoMap: LongSparseArray<DownloadInfo>

    // label and info list map, without default label info list
    private val mMap: MutableMap<String?, ArrayList<DownloadInfo>>

    // All download dirname
    private val mAllDownloadDirname = ConcurrentHashMap<Long, String>()

    // All labels without default label
    private val mLabelList: MutableList<DownloadLabel>

    // Store download info with default label
    private val mDefaultInfoList: ArrayList<DownloadInfo>

    // Store download info wait to start
    private val mWaitList: ArrayDeque<DownloadInfo>
    private val mSpeedReminder: SpeedReminder
    private val mDownloadInfoListeners: MutableList<DownloadInfoListener?>
    private val mNotifyTaskPool = ConcurrentPool<NotifyTask?>(5)
    private var mDownloadListener: DownloadListener? = null
    private val mStore = DownloadStore()
    private val mPendingOrderDownloads = LinkedHashSet<DownloadInfo>()
    private val mPendingOrderLabels = LinkedHashSet<DownloadLabel>()
    @Volatile
    private var mCurrentTask: DownloadInfo? = null
    @Volatile
    private var mCurrentTaskGeneration = 0L
    private var mCurrentSpider: SpiderQueen? = null

    init {
        // Get all download dirname
        val allDownloadDirname = EhDB.allDownloadDirname
        for ((gid, dirname) in allDownloadDirname) {
            if (dirname != null) {
                mAllDownloadDirname.put(gid, dirname)
            }
        }

        // Get all labels
        val labels = EhDB.allDownloadLabelList.toMutableList()
        mLabelList = labels

        // Create list for each label
        val map = HashMap<String?, ArrayList<DownloadInfo>>()
        mMap = map
        for ((_, label1) in labels) {
            map[label1] = ArrayList()
        }

        // Create default for non tag
        mDefaultInfoList = ArrayList()

        // Get all info
        val allInfoList = EhDB.allDownloadInfo
        mAllInfoList = ArrayList(allInfoList)

        // Create all info map
        val allInfoMap = LongSparseArray<DownloadInfo>(allInfoList.size + 10)
        mAllInfoMap = allInfoMap
        for (info in allInfoList) {

            // Add to all info map
            allInfoMap.put(info.gid, info)

            // Add to each label list
            val label = info.label

            var list = getInfoListForLabel(label)
            if (list == null) {
                // Can't find the label in label list
                list = ArrayList()
                map[label] = list
                if (!containLabel(label)) {
                    // Add label to DB and list
                    val raw = DownloadLabel(label = label!!, time = System.currentTimeMillis())
                    labels.add(raw)
                    mStore.addLabel(raw)
                }
            }
            list.add(info)
        }
        mWaitList = ArrayDeque()
        mSpeedReminder = SpeedReminder()
        mDownloadInfoListeners = ArrayList()
    }

    fun flushPersistence(timeoutMs: Long = DownloadStore.DEFAULT_FLUSH_TIMEOUT_MS): Boolean = mStore.flushBlocking(timeoutMs)

    fun getDownloadDirname(gid: Long): String? = mAllDownloadDirname[gid]

    fun putDownloadDirname(gid: Long, dirname: String) {
        mAllDownloadDirname.put(gid, dirname)
        mStore.putDownloadDirname(gid, dirname)
    }

    fun removeDownloadDirname(gid: Long) {
        mAllDownloadDirname.remove(gid)
        mStore.removeDownloadDirnames(listOf(gid))
    }

    private fun getInfoListForLabel(label: String?): ArrayList<DownloadInfo>? = if (label == null) {
        mDefaultInfoList
    } else {
        mMap[label]
    }

    fun containLabel(label: String?): Boolean {
        if (label == null) {
            return false
        }
        for ((_, label1) in mLabelList) {
            if (label == label1) {
                return true
            }
        }
        return false
    }

    fun containDownloadInfo(gid: Long): Boolean = mAllInfoMap.indexOfKey(gid) >= 0

    val labelList: List<DownloadLabel>
        get() = mLabelList
    val allDownloadInfoList: MutableList<DownloadInfo>
        get() = mAllInfoList
    val defaultDownloadInfoList: MutableList<DownloadInfo>
        get() = mDefaultInfoList

    fun getLabelDownloadInfoList(label: String?): MutableList<DownloadInfo>? = mMap[label]

    fun getDownloadInfo(gid: Long): DownloadInfo? = mAllInfoMap[gid]

    fun getDownloadState(gid: Long): Int {
        val info = mAllInfoMap[gid]
        return info?.state ?: DownloadInfo.STATE_INVALID
    }

    fun addDownloadInfoListener(downloadInfoListener: DownloadInfoListener?) {
        mDownloadInfoListeners.add(downloadInfoListener)
    }

    fun removeDownloadInfoListener(downloadInfoListener: DownloadInfoListener?) {
        mDownloadInfoListeners.remove(downloadInfoListener)
    }

    fun setDownloadListener(listener: DownloadListener?) {
        mDownloadListener = listener
    }

    private fun ensureDownload() {
        if (mCurrentTask != null) {
            // Only one download
            return
        }

        // Get download from wait list
        if (!mWaitList.isEmpty()) {
            val info = mWaitList.removeFirst()
            val spider = SpiderQueen.obtainSpiderQueen(info, SpiderQueen.MODE_DOWNLOAD)
            mCurrentTaskGeneration++
            mCurrentTask = info
            mCurrentSpider = spider
            spider.addOnSpiderListener(this)
            info.state = DownloadInfo.STATE_DOWNLOAD
            info.speed = -1
            info.remaining = -1
            info.total = -1
            info.finished = 0
            info.downloaded = 0
            info.legacy = -1
            // Update in DB
            mStore.upsertDownload(info)
            // Start speed count
            mSpeedReminder.start()
            // Notify start downloading
            if (mDownloadListener != null) {
                mDownloadListener!!.onStart(info)
            }
            // Notify state update
            val list: List<DownloadInfo>? = getInfoListForLabel(info.label)
            if (list != null) {
                for (l in mDownloadInfoListeners) {
                    l!!.onUpdate(info, list)
                }
            }
        }
    }

    fun startDownload(galleryInfo: GalleryInfo, label: String?) {
        if (mCurrentTask != null && mCurrentTask!!.gid == galleryInfo.gid) {
            // It is current task
            return
        }

        // Check in download list
        var info = mAllInfoMap[galleryInfo.gid]
        if (info != null) { // Get it in download list
            if (info.state != DownloadInfo.STATE_WAIT) {
                // Set state DownloadInfo.STATE_WAIT
                info.state = DownloadInfo.STATE_WAIT
                // Add to wait list
                mWaitList.add(info)
                // Update in DB
                mStore.upsertDownload(info)
                // Notify state update
                val list: List<DownloadInfo>? = getInfoListForLabel(info.label)
                if (list != null) {
                    for (l in mDownloadInfoListeners) {
                        l!!.onUpdate(info, list)
                    }
                }
                // Make sure download is running
                ensureDownload()
            }
        } else {
            // It is new download info
            info = DownloadInfo(galleryInfo)
            info.label = label
            info.state = DownloadInfo.STATE_WAIT
            info.time = System.currentTimeMillis()

            // Add to label download list
            val list = getInfoListForLabel(info.label)
            if (list == null) {
                Log.e(TAG, "Can't find download info list with label: $label")
                return
            }
            list.add(0, info)

            // Add to all download list and map
            mAllInfoList.add(0, info)
            mAllInfoMap.put(galleryInfo.gid, info)

            // Add to wait list
            mWaitList.add(info)

            // Save to DB
            mStore.upsertDownload(info)

            // Notify
            for (l in mDownloadInfoListeners) {
                l!!.onAdd(info, list, 0)
            }
            // Make sure download is running
            ensureDownload()

            // Add it to history
            HistoryStore.recordHistory(info)
        }
    }

    fun startRangeDownload(gidList: LongList) {
        val updated = ArrayList<DownloadInfo>()
        for (i in 0 until gidList.size) {
            val gid = gidList[i]
            val info = mAllInfoMap[gid]
            if (null == info) {
                Log.d(TAG, "Can't get download info with gid: $gid")
                continue
            }
            if (info.state == DownloadInfo.STATE_NONE || info.state == DownloadInfo.STATE_FAILED || info.state == DownloadInfo.STATE_FINISH) {
                // Set state DownloadInfo.STATE_WAIT
                info.state = DownloadInfo.STATE_WAIT
                // Add to wait list
                mWaitList.add(info)
                updated.add(info)
            }
        }
        if (updated.isNotEmpty()) {
            // Update in DB
            mStore.upsertDownloads(updated)
            // Notify Listener
            for (l in mDownloadInfoListeners) {
                l!!.onUpdateAll()
            }
            // Ensure download
            ensureDownload()
        }
    }

    fun startAllDownload() {
        val updated = ArrayList<DownloadInfo>()
        // Start all STATE_NONE and STATE_FAILED item
        for (info in mAllInfoList) {
            if (info.state == DownloadInfo.STATE_NONE || info.state == DownloadInfo.STATE_FAILED) {
                // Set state DownloadInfo.STATE_WAIT
                info.state = DownloadInfo.STATE_WAIT
                // Add to wait list
                mWaitList.add(info)
                updated.add(info)
            }
        }
        if (updated.isNotEmpty()) {
            // Update in DB
            mStore.upsertDownloads(updated)
            // Notify Listener
            for (l in mDownloadInfoListeners) {
                l!!.onUpdateAll()
            }
            // Ensure download
            ensureDownload()
        }
    }

    fun addDownload(downloadInfoList: List<DownloadInfo>, notify: Boolean = true) {
        val added = ArrayList<DownloadInfo>(downloadInfoList.size)
        val affectedLists = HashSet<MutableList<DownloadInfo>>()
        for (info in downloadInfoList) {
            if (containDownloadInfo(info.gid)) {
                // Contain
                continue
            }

            // Ensure download state
            if (DownloadInfo.STATE_WAIT == info.state ||
                DownloadInfo.STATE_DOWNLOAD == info.state
            ) {
                info.state = DownloadInfo.STATE_NONE
            }

            // Add to label download list
            var list = getInfoListForLabel(info.label)
            if (null == list) {
                // Can't find the label in label list
                list = ArrayList()
                mMap[info.label] = list
                if (!containLabel(info.label)) {
                    // Add label to DB and list
                    val raw = DownloadLabel(label = info.label!!, time = System.currentTimeMillis())
                    mLabelList.add(raw)
                    mStore.addLabel(raw)
                }
            }
            list.add(info)
            affectedLists.add(list)

            // Add to all download list and map
            mAllInfoList.add(info)
            mAllInfoMap.put(info.gid, info)
            added.add(info)
        }

        if (added.isNotEmpty()) {
            for (list in affectedLists) {
                list.sortByDateDescending()
            }
            // Sort all download list
            mAllInfoList.sortByDateDescending()
            // Save to DB
            mStore.upsertDownloads(added)
        }

        // Notify
        if (notify) {
            for (l in mDownloadInfoListeners) {
                l!!.onReload()
            }
        }
    }

    fun addDownloadLabel(downloadLabelList: List<DownloadLabel>) {
        for (label in downloadLabelList) {
            val labelString = label.label
            if (labelString != null && !containLabel(labelString)) {
                label.id = null
                mMap[labelString] = ArrayList()
                mLabelList.add(label)
                mStore.addLabel(label)
            }
        }
    }

    fun addDownload(
        galleryInfo: GalleryInfo,
        label: String?,
        state: Int = DownloadInfo.STATE_NONE,
    ) {
        if (containDownloadInfo(galleryInfo.gid)) {
            // Contain
            return
        }

        // It is new download info
        val info = DownloadInfo(galleryInfo)
        info.label = label
        info.state = state
        info.time = System.currentTimeMillis()

        // Add to label download list
        val list = getInfoListForLabel(info.label)
        if (list == null) {
            Log.e(TAG, "Can't find download info list with label: $label")
            return
        }
        list.add(0, info)

        // Add to all download list and map
        mAllInfoList.add(0, info)
        mAllInfoMap.put(galleryInfo.gid, info)

        // Save to DB
        mStore.upsertDownload(info)

        // Notify
        for (l in mDownloadInfoListeners) {
            l!!.onAdd(info, list, 0)
        }
    }

    fun stopDownload(gid: Long) {
        val info = stopDownloadInternal(gid)
        if (info != null) {
            // Update listener
            val list: List<DownloadInfo>? = getInfoListForLabel(info.label)
            if (list != null) {
                for (l in mDownloadInfoListeners) {
                    l!!.onUpdate(info, list)
                }
            }
            // Ensure download
            ensureDownload()
        }
    }

    fun stopCurrentDownload() {
        val info = stopCurrentDownloadInternal()
        if (info != null) {
            // Update listener
            val list: List<DownloadInfo>? = getInfoListForLabel(info.label)
            if (list != null) {
                for (l in mDownloadInfoListeners) {
                    l!!.onUpdate(info, list)
                }
            }
            // Ensure download
            ensureDownload()
        }
    }

    fun stopRangeDownload(gidList: LongList) {
        stopRangeDownloadInternal(gidList)

        // Update listener
        for (l in mDownloadInfoListeners) {
            l!!.onUpdateAll()
        }

        // Ensure download
        ensureDownload()
    }

    fun stopAllDownload() {
        val stopped = ArrayList<DownloadInfo>(mWaitList.size + 1)
        // Stop all in wait list
        for (info in mWaitList) {
            info.state = DownloadInfo.STATE_NONE
            stopped.add(info)
        }
        mWaitList.clear()

        // Stop current
        stopCurrentDownloadInternal(persist = false)?.let { stopped.add(it) }

        if (stopped.isNotEmpty()) {
            mStore.upsertDownloads(stopped)
        }

        // Notify mDownloadInfoListener
        for (l in mDownloadInfoListeners) {
            l!!.onUpdateAll()
        }
    }

    fun deleteDownload(gid: Long) {
        stopDownloadInternal(gid, persist = false)
        val info = mAllInfoMap[gid]
        if (info != null) {
            // Remove from pending drag state, all list and map
            mPendingOrderDownloads.remove(info)
            mAllInfoList.remove(info)
            mAllInfoMap.remove(info.gid)

            // Remove from DB
            mStore.deleteDownloads(listOf(gid), removeDirnames = false)

            // Remove label list
            val list = getInfoListForLabel(info.label)
            if (list != null) {
                val index = list.indexOf(info)
                if (index >= 0) {
                    list.remove(info)
                    // Update listener
                    for (l in mDownloadInfoListeners) {
                        l!!.onRemove(info, list, index)
                    }
                }
            }

            // Ensure download
            ensureDownload()
        }
    }

    fun deleteRangeDownload(gidList: LongList, removeDirname: Boolean = false) {
        stopRangeDownloadInternal(gidList, persist = false)
        val deletedGids = ArrayList<Long>(gidList.size)
        for (i in 0 until gidList.size) {
            val gid = gidList[i]
            val info = mAllInfoMap[gid]
            if (null == info) {
                Log.d(TAG, "Can't get download info with gid: $gid")
                continue
            }

            deletedGids.add(gid)

            // Remove from pending drag state, all info list and map
            mPendingOrderDownloads.remove(info)
            mAllInfoList.remove(info)
            mAllInfoMap.remove(info.gid)
            if (removeDirname) {
                mAllDownloadDirname.remove(gid)
            }

            // Remove from label list
            val list = getInfoListForLabel(info.label)
            list?.remove(info)
        }

        if (deletedGids.isNotEmpty()) {
            mStore.deleteDownloads(deletedGids, removeDirnames = removeDirname)
        }

        // Update listener
        for (l in mDownloadInfoListeners) {
            l!!.onReload()
        }

        // Ensure download
        ensureDownload()
    }

    fun pinDownloads(infos: List<DownloadInfo>) {
        if (infos.isEmpty()) {
            return
        }
        val nowTimeStamp = System.currentTimeMillis()
        val affectedLists = HashSet<MutableList<DownloadInfo>>()
        for (i in infos.indices) {
            val info = infos[i]
            info.time = nowTimeStamp + i
            getInfoListForLabel(info.label)?.let { affectedLists.add(it) }
        }
        mAllInfoList.sortByDateDescending()
        for (list in affectedLists) {
            list.sortByDateDescending()
        }
        mStore.upsertDownloads(infos)
    }

    fun moveDownload(fromPosition: Int, toPosition: Int, persist: Boolean = true) {
        if (fromPosition == toPosition) {
            return
        }
        val low = minOf(fromPosition, toPosition)
        val high = maxOf(fromPosition, toPosition)
        val oldTimes = LongArray(high - low + 1) { mAllInfoList[low + it].time }
        val moved = mAllInfoList.removeAt(fromPosition)
        mAllInfoList.add(toPosition, moved)

        val changed = ArrayList<DownloadInfo>(high - low + 1)
        var prevTime = if (low > 0) mAllInfoList[low - 1].time else Long.MAX_VALUE
        for (i in low..high) {
            val maxAllowed = if (prevTime == Long.MAX_VALUE) Long.MAX_VALUE else prevTime - 1
            val targetTime = minOf(oldTimes[i - low], maxAllowed)
            val info = mAllInfoList[i]
            if (info.time != targetTime) {
                info.time = targetTime
                changed.add(info)
            }
            prevTime = targetTime
        }
        var nextIndex = high + 1
        while (nextIndex < mAllInfoList.size && mAllInfoList[nextIndex].time >= prevTime) {
            prevTime -= 1
            val info = mAllInfoList[nextIndex]
            info.time = prevTime
            changed.add(info)
            nextIndex++
        }

        if (changed.isNotEmpty()) {
            if (persist) {
                mStore.upsertDownloads(changed)
            } else {
                mPendingOrderDownloads.addAll(changed)
            }
        }
        val list = getInfoListForLabel(moved.label)!!
        list.remove(moved)
        var insertIndex = 0
        for (i in 0 until toPosition) {
            if (mAllInfoList[i].label == moved.label) {
                insertIndex++
            }
        }
        list.add(insertIndex, moved)
    }

    fun moveDownload(label: String?, fromPosition: Int, toPosition: Int, persist: Boolean = true) {
        val list = getInfoListForLabel(label)
        list?.let {
            val absFromPosition = mAllInfoList.indexOf(it[fromPosition])
            val absToPosition = mAllInfoList.indexOf(it[toPosition])
            moveDownload(absFromPosition, absToPosition, persist)
        }
    }

    fun commitDownloadOrder() {
        if (mPendingOrderDownloads.isNotEmpty()) {
            val dirty = mPendingOrderDownloads.toList()
            mPendingOrderDownloads.clear()
            mStore.upsertDownloads(dirty)
        }
    }

    suspend fun resetAllReadingProgress() = EhDB.clearProgressInfo()

    // Update in DB
    // Update listener
    // No ensureDownload
    private fun stopDownloadInternal(gid: Long, persist: Boolean = true): DownloadInfo? {
        // Check current task
        if (mCurrentTask != null && mCurrentTask!!.gid == gid) {
            // Stop current
            return stopCurrentDownloadInternal(persist)
        }
        val iterator = mWaitList.iterator()
        while (iterator.hasNext()) {
            val info = iterator.next()
            if (info.gid == gid) {
                // Remove from wait list
                iterator.remove()
                // Update state
                info.state = DownloadInfo.STATE_NONE
                // Update in DB
                if (persist) {
                    mStore.upsertDownload(info)
                }
                return info
            }
        }
        return null
    }

    // Update in DB
    // Update mDownloadListener
    private fun stopCurrentDownloadInternal(persist: Boolean = true): DownloadInfo? {
        val info = mCurrentTask
        val spider = mCurrentSpider
        // Release spider
        if (spider != null) {
            spider.removeOnSpiderListener(this@DownloadManager)
            SpiderQueen.releaseSpiderQueen(spider, SpiderQueen.MODE_DOWNLOAD)
        }
        mCurrentTask = null
        mCurrentTaskGeneration++
        mCurrentSpider = null
        // Stop speed reminder
        mSpeedReminder.stop()
        if (info == null) {
            return null
        }

        // Update state
        info.state = DownloadInfo.STATE_NONE
        // Update in DB
        if (persist) {
            mStore.upsertDownload(info)
        }
        // Listener
        if (mDownloadListener != null) {
            mDownloadListener!!.onCancel(info)
        }
        return info
    }

    // Update in DB
    // Update mDownloadListener
    private fun stopRangeDownloadInternal(gidList: LongList, persist: Boolean = true) {
        val stopped = if (persist) ArrayList<DownloadInfo>() else null
        // Two way
        if (gidList.size < mWaitList.size) {
            for (i in 0 until gidList.size) {
                stopDownloadInternal(gidList[i], persist = false)?.let { stopped?.add(it) }
            }
        } else {
            // Check current task
            if (mCurrentTask != null && gidList.contains(mCurrentTask!!.gid)) {
                // Stop current
                stopCurrentDownloadInternal(persist = false)?.let { stopped?.add(it) }
            }

            // Check all in wait list
            val iterator = mWaitList.iterator()
            while (iterator.hasNext()) {
                val info = iterator.next()
                if (gidList.contains(info.gid)) {
                    // Remove from wait list
                    iterator.remove()
                    // Update state
                    info.state = DownloadInfo.STATE_NONE
                    stopped?.add(info)
                }
            }
        }
        if (stopped != null && stopped.isNotEmpty()) {
            mStore.upsertDownloads(stopped)
        }
    }

    /**
     * @param label Not allow new label
     */
    fun changeLabel(list: List<DownloadInfo>, label: String?) {
        if (null != label && !containLabel(label)) {
            Log.e(TAG, "Not exits label: $label")
            return
        }
        val dstList: MutableList<DownloadInfo>? = getInfoListForLabel(label)
        if (dstList == null) {
            Log.e(TAG, "Can't find label with label: $label")
            return
        }
        val changed = ArrayList<DownloadInfo>(list.size)
        for (info in list) {
            if (ObjectUtils.equal(info.label, label)) {
                continue
            }
            val srcList: MutableList<DownloadInfo>? = getInfoListForLabel(info.label)
            if (srcList == null) {
                Log.e(TAG, "Can't find label with label: " + info.label)
                continue
            }
            srcList.remove(info)
            dstList.add(info)
            info.label = label
            changed.add(info)
        }
        if (changed.isNotEmpty()) {
            dstList.sortByDateDescending()
            // Save to DB
            mStore.upsertDownloads(changed)
        }
        for (l in mDownloadInfoListeners) {
            l!!.onReload()
        }
    }

    fun addLabel(label: String?) {
        if (label == null || containLabel(label)) {
            return
        }
        val raw = DownloadLabel(label = label, time = System.currentTimeMillis())
        mLabelList.add(raw)
        mMap[label] = ArrayList()
        mStore.addLabel(raw)
        for (l in mDownloadInfoListeners) {
            l!!.onUpdateLabels()
        }
    }

    fun moveLabel(fromPosition: Int, toPosition: Int, persist: Boolean = true) {
        if (fromPosition == toPosition ||
            fromPosition !in mLabelList.indices ||
            toPosition !in mLabelList.indices
        ) {
            return
        }
        val slice = if (fromPosition > toPosition) {
            val toTime = mLabelList[toPosition].time
            for (i in toPosition until fromPosition) {
                val aTime = mLabelList[i].time
                val bTime = mLabelList[i + 1].time
                mLabelList[i].time = if (aTime == bTime) bTime + 1 else bTime
            }
            mLabelList[fromPosition].time = toTime
            mLabelList.slice(toPosition..fromPosition)
        } else {
            val toTime = mLabelList[toPosition].time
            for (i in toPosition downTo fromPosition + 1) {
                val aTime = mLabelList[i].time
                val bTime = mLabelList[i - 1].time
                mLabelList[i].time = if (aTime == bTime) bTime - 1 else bTime
            }
            mLabelList[fromPosition].time = toTime
            mLabelList.slice(fromPosition..toPosition)
        }
        val item = mLabelList.removeAt(fromPosition)
        mLabelList.add(toPosition, item)
        if (persist) {
            mStore.updateLabels(slice)
            for (l in mDownloadInfoListeners) {
                l!!.onUpdateLabels()
            }
        } else {
            mPendingOrderLabels.addAll(slice)
        }
    }

    fun commitLabelOrder() {
        if (mPendingOrderLabels.isNotEmpty()) {
            val dirty = mPendingOrderLabels.toList()
            mPendingOrderLabels.clear()
            mStore.updateLabels(dirty)
            for (l in mDownloadInfoListeners) {
                l!!.onUpdateLabels()
            }
        }
    }

    fun renameLabel(from: String, to: String) {
        // Find in label list
        var found = false
        for (raw in mLabelList) {
            if (from == raw.label) {
                found = true
                raw.label = to
                break
            }
        }
        if (!found) {
            return
        }
        val list = mMap.remove(from) ?: return

        // Update info label
        for (info in list) {
            info.label = to
        }
        // Put list back with new label
        mMap[to] = list

        // Update in DB
        mStore.renameLabel(from, to)

        // Notify listener
        for (l in mDownloadInfoListeners) {
            l!!.onRenameLabel(from, to)
        }
    }

    fun deleteLabel(label: String) {
        // Find in label list and remove
        var found = false
        val iterator = mLabelList.iterator()
        while (iterator.hasNext()) {
            val raw = iterator.next()
            if (label == raw.label) {
                found = true
                iterator.remove()
                mPendingOrderLabels.remove(raw)
                break
            }
        }
        if (!found) {
            return
        }
        val list = mMap.remove(label) ?: return

        // Update info label
        for (info in list) {
            info.label = null
            mDefaultInfoList.add(info)
        }

        // Sort
        mDefaultInfoList.sortByDateDescending()

        // Update in DB
        mStore.deleteLabel(label)

        // Notify listener
        for (l in mDownloadInfoListeners) {
            l!!.onChange()
        }
    }

    val isIdle: Boolean
        get() = mCurrentTask == null && mWaitList.isEmpty()

    override fun onGetPages(pages: Int) {
        val generation = mCurrentTaskGeneration
        val gid = mCurrentTask?.gid ?: return
        var task = mNotifyTaskPool.pop()
        if (task == null) {
            task = NotifyTask()
        }
        task.setOnGetPagesData(gid, generation, pages)
        SimpleHandler.getInstance().post(task)
    }

    override fun onGet509(index: Int) {
        val generation = mCurrentTaskGeneration
        val gid = mCurrentTask?.gid ?: return
        var task = mNotifyTaskPool.pop()
        if (task == null) {
            task = NotifyTask()
        }
        task.setOnGet509Data(gid, generation, index)
        SimpleHandler.getInstance().post(task)
    }

    override fun onPageDownload(
        index: Int,
        contentLength: Long,
        receivedSize: Long,
        bytesRead: Int,
    ) {
        val generation = mCurrentTaskGeneration
        val gid = mCurrentTask?.gid ?: return
        var task = mNotifyTaskPool.pop()
        if (task == null) {
            task = NotifyTask()
        }
        task.setOnPageDownloadData(gid, generation, index, contentLength, receivedSize, bytesRead)
        SimpleHandler.getInstance().post(task)
    }

    override fun onPageSuccess(index: Int, finished: Int, downloaded: Int, total: Int) {
        val generation = mCurrentTaskGeneration
        val gid = mCurrentTask?.gid ?: return
        var task = mNotifyTaskPool.pop()
        if (task == null) {
            task = NotifyTask()
        }
        task.setOnPageSuccessData(gid, generation, index, finished, downloaded, total)
        SimpleHandler.getInstance().post(task)
    }

    override fun onPageFailure(
        index: Int,
        error: String?,
        finished: Int,
        downloaded: Int,
        total: Int,
    ) {
        val generation = mCurrentTaskGeneration
        val gid = mCurrentTask?.gid ?: return
        var task = mNotifyTaskPool.pop()
        if (task == null) {
            task = NotifyTask()
        }
        task.setOnPageFailureDate(gid, generation, index, error, finished, downloaded, total)
        SimpleHandler.getInstance().post(task)
    }

    override fun onFinish(finished: Int, downloaded: Int, total: Int) {
        val generation = mCurrentTaskGeneration
        val gid = mCurrentTask?.gid ?: return
        var task = mNotifyTaskPool.pop()
        if (task == null) {
            task = NotifyTask()
        }
        task.setOnFinishDate(gid, generation, finished, downloaded, total)
        SimpleHandler.getInstance().post(task)
    }

    override fun onGetImageSuccess(index: Int, image: Image?) {
        // Ignore
    }

    override fun onGetImageFailure(index: Int, error: String?) {
        // Ignore
    }

    override fun onPageNetworkInfo(index: Int, info: String) {
        // Ignore
    }

    interface DownloadInfoListener {
        /**
         * Add the special info to the special position
         */
        fun onAdd(info: DownloadInfo, list: List<DownloadInfo>, position: Int)

        /**
         * The special info is changed
         */
        fun onUpdate(info: DownloadInfo, list: List<DownloadInfo>)

        /**
         * Maybe all data is changed, but size is the same
         */
        fun onUpdateAll()

        /**
         * Maybe all data is changed, maybe list is changed
         */
        fun onReload()

        /**
         * The list is gone, use default list please
         */
        fun onChange()

        /**
         * Rename label
         */
        fun onRenameLabel(from: String, to: String)

        /**
         * Remove the special info from the special position
         */
        fun onRemove(info: DownloadInfo, list: List<DownloadInfo>, position: Int)
        fun onUpdateLabels()
    }

    interface DownloadListener {
        /**
         * Get 509 error
         */
        fun onGet509()

        /**
         * Start download
         */
        fun onStart(info: DownloadInfo)

        /**
         * Update download speed
         */
        fun onDownload(info: DownloadInfo)

        /**
         * Update page downloaded
         */
        fun onGetPage(info: DownloadInfo)

        /**
         * Download done
         */
        fun onFinish(info: DownloadInfo)

        /**
         * Download done
         */
        fun onCancel(info: DownloadInfo)
    }

    private class NotifyTask : Runnable {
        private var mGid: Long = -1L
        private var mGeneration: Long = -1L
        private var mType = 0
        private var mPages = 0
        private var mIndex = 0
        private var mContentLength: Long = 0
        private var mReceivedSize: Long = 0
        private var mBytesRead = 0
        private var mError: String? = null
        private var mFinished = 0
        private var mDownloaded = 0
        private var mTotal = 0
        fun setOnGetPagesData(gid: Long, generation: Long, pages: Int) {
            mGid = gid
            mGeneration = generation
            mType = TYPE_ON_GET_PAGES
            mPages = pages
        }

        fun setOnGet509Data(gid: Long, generation: Long, index: Int) {
            mGid = gid
            mGeneration = generation
            mType = TYPE_ON_GET_509
            mIndex = index
        }

        fun setOnPageDownloadData(
            gid: Long,
            generation: Long,
            index: Int,
            contentLength: Long,
            receivedSize: Long,
            bytesRead: Int,
        ) {
            mGid = gid
            mGeneration = generation
            mType = TYPE_ON_PAGE_DOWNLOAD
            mIndex = index
            mContentLength = contentLength
            mReceivedSize = receivedSize
            mBytesRead = bytesRead
        }

        fun setOnPageSuccessData(gid: Long, generation: Long, index: Int, finished: Int, downloaded: Int, total: Int) {
            mGid = gid
            mGeneration = generation
            mType = TYPE_ON_PAGE_SUCCESS
            mIndex = index
            mFinished = finished
            mDownloaded = downloaded
            mTotal = total
        }

        fun setOnPageFailureDate(
            gid: Long,
            generation: Long,
            index: Int,
            error: String?,
            finished: Int,
            downloaded: Int,
            total: Int,
        ) {
            mGid = gid
            mGeneration = generation
            mType = TYPE_ON_PAGE_FAILURE
            mIndex = index
            mError = error
            mFinished = finished
            mDownloaded = downloaded
            mTotal = total
        }

        fun setOnFinishDate(gid: Long, generation: Long, finished: Int, downloaded: Int, total: Int) {
            mGid = gid
            mGeneration = generation
            mType = TYPE_ON_FINISH
            mFinished = finished
            mDownloaded = downloaded
            mTotal = total
        }

        override fun run() {
            try {
                val info = mCurrentTask ?: return
                if (info.gid != mGid || mGeneration != mCurrentTaskGeneration) {
                    return
                }
                when (mType) {
                    TYPE_ON_GET_PAGES -> {
                        info.total = mPages
                        val list: List<DownloadInfo>? = getInfoListForLabel(info.label)
                        if (list != null) {
                            for (l in mDownloadInfoListeners) {
                                l!!.onUpdate(info, list)
                            }
                        }
                    }

                    TYPE_ON_GET_509 -> {
                        if (mDownloadListener != null) {
                            mDownloadListener!!.onGet509()
                        }
                    }

                    TYPE_ON_PAGE_DOWNLOAD -> mSpeedReminder.onDownload(
                        mIndex,
                        mContentLength,
                        mReceivedSize,
                        mBytesRead,
                    )

                    TYPE_ON_PAGE_SUCCESS -> {
                        mSpeedReminder.onDone(mIndex)
                        info.finished = mFinished
                        info.downloaded = mDownloaded
                        info.total = mTotal
                        if (mDownloadListener != null) {
                            mDownloadListener!!.onGetPage(info)
                        }
                        val list: List<DownloadInfo>? = getInfoListForLabel(info.label)
                        if (list != null) {
                            for (l in mDownloadInfoListeners) {
                                l!!.onUpdate(info, list)
                            }
                        }
                    }

                    TYPE_ON_PAGE_FAILURE -> {
                        mSpeedReminder.onDone(mIndex)
                        info.finished = mFinished
                        info.downloaded = mDownloaded
                        info.total = mTotal
                        val list: List<DownloadInfo>? = getInfoListForLabel(info.label)
                        if (list != null) {
                            for (l in mDownloadInfoListeners) {
                                l!!.onUpdate(info, list)
                            }
                        }
                    }

                    TYPE_ON_FINISH -> {
                        mSpeedReminder.onFinish()
                        // Download done
                        mCurrentTask = null
                        mCurrentTaskGeneration++
                        val spider = mCurrentSpider
                        mCurrentSpider = null
                        // Release spider
                        if (spider != null) {
                            spider.removeOnSpiderListener(DownloadManager)
                            SpiderQueen.releaseSpiderQueen(spider, SpiderQueen.MODE_DOWNLOAD)
                        }
                        // Check null
                        if (spider == null) {
                            Log.e(TAG, "Current stuff is null, but it should not be")
                        } else {
                            // Stop speed count
                            mSpeedReminder.stop()
                            // Update state
                            info.finished = mFinished
                            info.downloaded = mDownloaded
                            info.total = mTotal
                            info.legacy = mTotal - mFinished
                            if (info.legacy == 0) {
                                info.state = DownloadInfo.STATE_FINISH
                            } else {
                                info.state = DownloadInfo.STATE_FAILED
                            }
                            // Update in DB
                            mStore.upsertDownload(info)
                            // Notify
                            if (mDownloadListener != null) {
                                mDownloadListener!!.onFinish(info)
                            }
                            val list: List<DownloadInfo>? = getInfoListForLabel(info.label)
                            if (list != null) {
                                for (l in mDownloadInfoListeners) {
                                    l!!.onUpdate(info, list)
                                }
                            }
                            // Start next download
                            ensureDownload()
                        }
                    }
                }
            } finally {
                mGid = -1L
                mGeneration = -1L
                mNotifyTaskPool.push(this)
            }
        }
    }

    internal class SpeedReminder : Runnable {
        private val mContentLengthMap = SparseLongArray()
        private val mReceivedSizeMap = SparseLongArray()
        private var mStop = true
        private var mBytesRead: Long = 0
        private var oldSpeed: Long = -1
        fun start() {
            if (mStop) {
                mStop = false
                SimpleHandler.getInstance().post(this)
            }
        }

        fun stop() {
            if (!mStop) {
                mStop = true
                mBytesRead = 0
                oldSpeed = -1
                mContentLengthMap.clear()
                mReceivedSizeMap.clear()
                SimpleHandler.getInstance().removeCallbacks(this)
            }
        }

        fun onDownload(index: Int, contentLength: Long, receivedSize: Long, bytesRead: Int) {
            mContentLengthMap.put(index, contentLength)
            mReceivedSizeMap.put(index, receivedSize)
            mBytesRead += bytesRead.toLong()
        }

        fun onDone(index: Int) {
            mContentLengthMap.delete(index)
            mReceivedSizeMap.delete(index)
        }

        fun onFinish() {
            mContentLengthMap.clear()
            mReceivedSizeMap.clear()
        }

        override fun run() {
            val info = mCurrentTask
            if (info != null) {
                var newSpeed = mBytesRead / 2
                if (oldSpeed != -1L) {
                    newSpeed =
                        MathUtils.lerp(oldSpeed.toFloat(), newSpeed.toFloat(), 0.75f).toLong()
                }
                oldSpeed = newSpeed
                info.speed = newSpeed

                // Calculate remaining
                if (info.total <= 0) {
                    info.remaining = -1
                } else if (newSpeed == 0L) {
                    info.remaining = 300L * 24L * 60L * 60L * 1000L // 300 days
                } else {
                    var downloadingCount = 0
                    var downloadingContentLengthSum: Long = 0
                    var totalSize: Long = 0
                    for (i in 0 until maxOf(mContentLengthMap.size, mReceivedSizeMap.size)) {
                        val contentLength = mContentLengthMap.valueAt(i)
                        val receivedSize = mReceivedSizeMap.valueAt(i)
                        downloadingCount++
                        downloadingContentLengthSum += contentLength
                        totalSize += contentLength - receivedSize
                    }
                    if (downloadingCount != 0) {
                        totalSize += downloadingContentLengthSum * (info.total - info.downloaded - downloadingCount) / downloadingCount
                        info.remaining = totalSize / newSpeed * 1000
                    }
                }
                if (mDownloadListener != null) {
                    mDownloadListener!!.onDownload(info)
                }
                val list: List<DownloadInfo>? = getInfoListForLabel(info.label)
                if (list != null) {
                    for (l in mDownloadInfoListeners) {
                        l!!.onUpdate(info, list)
                    }
                }
            }
            mBytesRead = 0
            if (!mStop) {
                SimpleHandler.getInstance().postDelayed(this, 2000)
            }
        }
    }

    private val TAG = DownloadManager::class.java.simpleName
    private const val TYPE_ON_GET_PAGES = 0
    private const val TYPE_ON_GET_509 = 1
    private const val TYPE_ON_PAGE_DOWNLOAD = 2
    private const val TYPE_ON_PAGE_SUCCESS = 3
    private const val TYPE_ON_PAGE_FAILURE = 4
    private const val TYPE_ON_FINISH = 5

    private fun MutableList<DownloadInfo>.sortByDateDescending() {
        sortByDescending { it.time }
    }
}
