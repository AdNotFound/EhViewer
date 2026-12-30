/*
 * Copyright 2016 Hippo Seven
 * Rewrite with Kotlin coroutines, Tarsin Norbin 2023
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
package com.hippo.ehviewer.spider

import android.util.Log
import androidx.annotation.IntDef
import androidx.collection.LongSparseArray
import androidx.collection.set
import coil3.BitmapImage
import com.hippo.ehviewer.EhApplication
import com.hippo.ehviewer.GetText
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.adblock.AdBlockManager
import com.hippo.ehviewer.adblock.AdPageAction
import com.hippo.ehviewer.adblock.AdPageMarkUndo
import com.hippo.ehviewer.adblock.GalleryAdPageState
import com.hippo.ehviewer.client.EhEngine
import com.hippo.ehviewer.client.EhRequestBuilder
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.client.EhUtils.isMPVAvailable
import com.hippo.ehviewer.client.data.GalleryInfo
import com.hippo.ehviewer.client.data.hasAds
import com.hippo.ehviewer.client.data.isWebtoon
import com.hippo.ehviewer.client.exception.EhException
import com.hippo.ehviewer.client.exception.InsufficientFundsException
import com.hippo.ehviewer.client.exception.NotLoggedInException
import com.hippo.ehviewer.client.exception.QuotaExceededException
import com.hippo.ehviewer.client.parser.GalleryDetailParser
import com.hippo.ehviewer.client.parser.GalleryPageUrlParser
import com.hippo.ehviewer.coil.BitmapImageWithExtraInfo
import com.hippo.ehviewer.debug.DevDiagnostics
import com.hippo.image.AdDetectedException
import com.hippo.image.Image
import com.hippo.network.StatusCodeException
import com.hippo.unifile.UniFile
import com.hippo.util.ExceptionUtils
import com.hippo.util.LowSpeedException
import com.hippo.util.launchIO
import com.hippo.util.runSuspendCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.coroutines.executeAsync
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import com.hippo.ehviewer.EhApplication.Companion.okHttpClient as plainTextOkHttpClient

class SpiderQueen private constructor(val galleryInfo: GalleryInfo) : CoroutineScope {
    override val coroutineContext = Dispatchers.IO + Job()

    @Volatile
    lateinit var mPageStateArray: IntArray
    lateinit var mSpiderInfo: SpiderInfo

    val mSpiderDen: SpiderDen = SpiderDen(galleryInfo)
    private val mPageStateLock = Any()
    private val mImageUrls = LongSparseArray<String>()
    private val mDownloadedPages = AtomicInteger(0)
    private val mFinishedPages = AtomicInteger(0)
    private val mSpiderListeners: MutableList<OnSpiderListener> = ArrayList()

    private var mOldDownloadDir: UniFile? = null
    private var mOldHashMap: MutableMap<String, Int>? = null

    @Volatile
    private var mReadReference = 0

    @Volatile
    private var mDownloadReference = 0
    private val mAdState = GalleryAdPageState()
    private val mTailAdLock = Any()
    private var mThumbnailScanJob: Job? = null
    private var mAdBlockJob: Job? = null

    val hasAds: Boolean
        get() = galleryInfo.hasAds || (::mSpiderInfo.isInitialized && mSpiderInfo.hasAds)

    val isWebtoon: Boolean
        get() = galleryInfo.isWebtoon || (::mSpiderInfo.isInitialized && mSpiderInfo.isWebtoon)

    fun adMenuActions(index: Int): List<AdPageAction> = if (hasAds && Settings.stripExtraneousAds) {
        mAdState.modeFor(index, stripAdsEnabled = true).availableActions()
    } else {
        emptyList()
    }

    fun isAdBlocked(index: Int): Boolean = mAdState.isEffectiveBlocked(index, Settings.stripExtraneousAds)

    suspend fun applyAdAction(index: Int, action: AdPageAction): AdPageMarkUndo? = when (action) {
        AdPageAction.SHOW_PAGE -> {
            mAdState.bypass(index)
            if (::mSpiderInfo.isInitialized) {
                mSpiderInfo.addBypassedAdPage(index)
                launchIO { mSpiderInfo.saveToCache() }
            }
            null
        }

        AdPageAction.RESTORE_BLOCKING -> {
            mAdState.restoreBlocking(index, Settings.stripExtraneousAds)
            if (::mSpiderInfo.isInitialized) {
                mSpiderInfo.removeBypassedAdPage(index)
                launchIO { mSpiderInfo.saveToCache() }
            }
            null
        }

        AdPageAction.MARK_AS_AD -> markAsAd(index)
    }

    fun undoAdMark(undo: AdPageMarkUndo) {
        if (undo.hashAdded && undo.hash != null) {
            AdBlockManager.removeHash(undo.hash)
        }
        recordBlockedPageState(undo.pageIndex, blocked = false)
    }

    private var mStopped = false
    private val mRetainedBlockedImages = object : LinkedHashMap<Int, Image>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Image>?): Boolean {
            if (size > MAX_RETAINED_BLOCKED_IMAGES) {
                eldest?.value?.recycle()
                return true
            }
            return false
        }
    }

    private fun retainBlockedImage(index: Int, image: Image?) {
        if (image == null) return
        var shouldRecycleNew = false
        val previous = synchronized(mRetainedBlockedImages) {
            if (mStopped || mReadReference <= 0) {
                shouldRecycleNew = true
                null
            } else {
                mRetainedBlockedImages.put(index, image)
            }
        }
        if (shouldRecycleNew) {
            image.recycle()
        } else if (previous !== image) {
            previous?.recycle()
        }
    }

    fun takeRetainedBlockedImage(index: Int): Image? = synchronized(mRetainedBlockedImages) {
        mRetainedBlockedImages.remove(index)
    }?.takeIf { !it.isRecycled }

    private fun clearRetainedBlockedImages(markStopped: Boolean = false) {
        val images = synchronized(mRetainedBlockedImages) {
            if (markStopped) mStopped = true
            if (mRetainedBlockedImages.isEmpty()) return
            mRetainedBlockedImages.values.toList().also { mRetainedBlockedImages.clear() }
        }
        images.forEach { it.recycle() }
    }

    private fun recordBlockedPageState(index: Int, blocked: Boolean) {
        if (blocked) {
            mAdState.markManuallyBlocked(index)
            if (::mSpiderInfo.isInitialized) {
                mSpiderInfo.removeBypassedAdPage(index)
                mSpiderInfo.addBlockedAdPage(index)
                launchIO { mSpiderInfo.saveToCache() }
            }
        } else {
            mAdState.unmarkBlocked(index)
            if (::mSpiderInfo.isInitialized) {
                mSpiderInfo.removeBlockedAdPage(index)
                launchIO { mSpiderInfo.saveToCache() }
            }
        }
        ThumbnailAdScanner.notifyAdBlocked(galleryInfo.gid, index, blocked)
    }

    private suspend fun markAsAd(index: Int): AdPageMarkUndo? {
        if (!hasAds) return null
        val src = mSpiderDen.getImageSource(index) ?: return null
        val image = try {
            Image.decode(src, analyzeFeatures = true, blockOnQr = false)
        } catch (e: AdDetectedException) {
            // src already closed by Image.decode's onFailure
            recordBlockedPageState(index, blocked = true)
            return AdPageMarkUndo(index, null, false)
        }
        // null: src already closed by Image.decode's onFailure
        // non-null: image owns src, recycle() will close it
        return image?.let {
            try {
                var hash = (it.image as? BitmapImageWithExtraInfo)?.dHash ?: 0L
                if (hash == 0L) {
                    val bitmap = (it.image as? BitmapImageWithExtraInfo)?.image?.bitmap
                        ?: (it.image as? BitmapImage)?.bitmap
                    hash = bitmap?.let { b -> AdBlockManager.computeDHash(b) } ?: 0L
                }
                val hashAdded = hash != 0L && AdBlockManager.addHash(hash)
                recordBlockedPageState(index, blocked = true)
                AdPageMarkUndo(index, hash.takeIf { value -> value != 0L }, hashAdded)
            } finally {
                it.recycle()
            }
        }
    }

    private fun markTailAdsFrom(startIndex: Int, downloadMode: Boolean = false) {
        val newlyBlocked = synchronized(mTailAdLock) {
            val bypassedPages = buildSet {
                addAll(mAdState.bypassedSnapshot())
                if (::mSpiderInfo.isInitialized) {
                    addAll(mSpiderInfo.bypassedAdPagesSnapshot())
                }
            }
            val existingBlocked = buildSet {
                addAll(mAdState.blockedSnapshot())
                if (::mSpiderInfo.isInitialized) {
                    addAll(mSpiderInfo.blockedAdPagesSnapshot())
                }
            }
            val filteredPages = ThumbnailAdScanner.tailPagesToBlockFrom(
                startAdIndex = startIndex,
                totalPages = mPageStateArray.size,
                bypassedPages = bypassedPages,
                existingBlocked = existingBlocked,
            )
            val addedInState = mAdState.markBlockedRespectingBypass(filteredPages)
            buildList {
                for (page in filteredPages) {
                    val addedInInfo = if (::mSpiderInfo.isInitialized) mSpiderInfo.addBlockedAdPage(page) else false
                    if (page in addedInState || addedInInfo || page == startIndex) {
                        add(page)
                    }
                }
            }
        }
        if (newlyBlocked.isEmpty()) return
        if (::mSpiderInfo.isInitialized) {
            launchIO { mSpiderInfo.saveToCache() }
        }
        for (page in newlyBlocked) {
            if (downloadMode && page != startIndex && getPageState(page) == STATE_FINISHED) {
                mSpiderDen.remove(page)
            }
            ThumbnailAdScanner.notifyAdBlocked(galleryInfo.gid, page, true)
            if (page != startIndex) {
                notifyGetImageFailure(page, AD_DETECTED_ERROR)
            }
        }
    }

    fun addOnSpiderListener(listener: OnSpiderListener) {
        synchronized(mSpiderListeners) { mSpiderListeners.add(listener) }
    }

    fun removeOnSpiderListener(listener: OnSpiderListener) {
        synchronized(mSpiderListeners) { mSpiderListeners.remove(listener) }
    }

    private fun notifyGetPages(pages: Int) {
        synchronized(mSpiderListeners) {
            mSpiderListeners.forEach { it.onGetPages(pages) }
        }
    }

    fun notifyGet509(index: Int) {
        synchronized(mSpiderListeners) {
            mSpiderListeners.forEach { it.onGet509(index) }
        }
    }

    fun notifyPageDownload(index: Int, contentLength: Long, receivedSize: Long, bytesRead: Int) {
        synchronized(mSpiderListeners) {
            mSpiderListeners.forEach {
                it.onPageDownload(
                    index,
                    contentLength,
                    receivedSize,
                    bytesRead,
                )
            }
        }
    }

    fun notifyPageNetworkInfo(index: Int, info: String) {
        if (!Settings.developerMode) return
        DevDiagnostics.recordPageNetwork(galleryInfo.gid, index, info)
        synchronized(mSpiderListeners) {
            mSpiderListeners.forEach {
                it.onPageNetworkInfo(index, info)
            }
        }
    }

    private fun notifyPageSuccess(index: Int) {
        synchronized(mSpiderListeners) {
            mSpiderListeners.forEach {
                it.onPageSuccess(
                    index,
                    mFinishedPages.get(),
                    mDownloadedPages.get(),
                    mPageStateArray.size,
                )
            }
        }
    }

    private fun notifyPageFailure(index: Int, error: String?) {
        synchronized(mSpiderListeners) {
            mSpiderListeners.forEach {
                it.onPageFailure(
                    index,
                    error,
                    mFinishedPages.get(),
                    mDownloadedPages.get(),
                    mPageStateArray.size,
                )
            }
        }
    }

    private fun notifyAllPageDownloaded() {
        synchronized(mSpiderListeners) {
            mSpiderListeners.forEach {
                it.onFinish(
                    mFinishedPages.get(),
                    mDownloadedPages.get(),
                    mPageStateArray.size,
                )
            }
        }
        mSpiderInfo.upgradeFrom = null
    }

    fun notifyGetImageSuccess(index: Int, image: Image) {
        synchronized(mSpiderListeners) {
            mSpiderListeners.forEach {
                it.onGetImageSuccess(index, image)
            }
        }
    }

    fun notifyGetImageFailure(index: Int, error: String) {
        synchronized(mSpiderListeners) {
            mSpiderListeners.forEach {
                it.onGetImageFailure(index, error)
            }
        }
    }

    private var downloadMode = false
    val isReady
        get() = this::mSpiderInfo.isInitialized && this::mPageStateArray.isInitialized

    @Synchronized
    private fun updateMode() {
        if (!isReady) return
        val mode: Int = if (mDownloadReference > 0) {
            MODE_DOWNLOAD
        } else {
            MODE_READ
        }
        mSpiderDen.mode = mode

        // Update download page
        val intoDownloadMode = mode == MODE_DOWNLOAD
        if (intoDownloadMode && !downloadMode) {
            // Clear download state
            synchronized(mPageStateLock) {
                val temp: IntArray = mPageStateArray
                var i = 0
                val n = temp.size
                while (i < n) {
                    val oldState = temp[i]
                    if (STATE_DOWNLOADING != oldState) {
                        temp[i] = STATE_NONE
                    }
                    i++
                }
                mDownloadedPages.lazySet(0)
                mFinishedPages.lazySet(0)
            }
            mWorkerScope.enterDownloadMode()
        } else if (!intoDownloadMode && downloadMode) {
            mWorkerScope.exitDownloadMode()
        }
        downloadMode = intoDownloadMode
    }

    private fun clearAdBlocksInternal() {
        if (!::mSpiderInfo.isInitialized) return
        val previousBlocked = mSpiderInfo.storedBlockedAdPagesSnapshot()
        mSpiderInfo.reconcileAdBlockEpoch(Settings.adBlockEpoch)
        mSpiderInfo.replaceBlockedAdPages(emptyList())
        mSpiderInfo.hasAds = false
        mAdState.loadPersisted(
            blocked = emptySet(),
            bypassed = mSpiderInfo.bypassedAdPagesSnapshot(),
        )
        if (previousBlocked.isNotEmpty()) {
            synchronized(mPageStateLock) {
                if (this::mPageStateArray.isInitialized) {
                    for (page in previousBlocked) {
                        if (page in mPageStateArray.indices && mPageStateArray[page] == STATE_FAILED) {
                            mPageStateArray[page] = STATE_NONE
                        }
                    }
                }
            }
            for (page in previousBlocked) {
                ThumbnailAdScanner.notifyAdBlocked(galleryInfo.gid, page, false)
            }
        }
        launchIO {
            mSpiderInfo.saveToCache()
            mSpiderDen.downloadDir?.findFile(SPIDER_INFO_FILENAME)?.let { file ->
                mSpiderInfo.saveToUniFile(file)
            }
        }
    }

    private fun resetStates() {
        synchronized(mPageStateLock) {
            if (this::mPageStateArray.isInitialized) {
                mPageStateArray.fill(STATE_NONE)
            }
            mDownloadedPages.set(0)
            mFinishedPages.set(0)
        }
        mWorkerScope.clearRAList()
    }

    private fun setMode(@Mode mode: Int) {
        when (mode) {
            MODE_READ -> mReadReference++

            MODE_DOWNLOAD -> {
                check(mDownloadReference == 0) { "mDownloadReference can't more than 1" }
                mDownloadReference++
            }
        }
    }

    private fun clearMode(@Mode mode: Int) {
        when (mode) {
            MODE_READ -> {
                check(mReadReference > 0) { "Mode reference < 0" }
                mReadReference--
            }

            MODE_DOWNLOAD -> {
                check(mDownloadReference > 0) { "Mode reference < 0" }
                mDownloadReference--
            }
        }
    }

    private val prepareJob = launch(Dispatchers.IO, start = CoroutineStart.LAZY) { doPrepare() }

    private suspend fun doPrepare() {
        mSpiderDen.downloadDir = SpiderDen.getGalleryDownloadDir(galleryInfo.gid)?.takeIf { it.isDirectory }
        mSpiderInfo = readSpiderInfoFromLocal() ?: readSpiderInfoFromInternet() ?: return
        var spiderInfoUpdated = false
        if (galleryInfo.hasAds && !mSpiderInfo.hasAds) {
            mSpiderInfo.hasAds = true
            spiderInfoUpdated = true
        }
        if (galleryInfo.isWebtoon && !mSpiderInfo.isWebtoon) {
            mSpiderInfo.isWebtoon = true
            spiderInfoUpdated = true
        }
        if (spiderInfoUpdated) {
            launchIO { mSpiderInfo.saveToCache() }
        }
        mAdState.loadPersisted(
            blocked = mSpiderInfo.storedBlockedAdPagesSnapshot(),
            bypassed = mSpiderInfo.bypassedAdPagesSnapshot(),
        )
        mPageStateArray = IntArray(mSpiderInfo.pages)
        prepareUpgrade()
        mAdBlockJob?.cancel()
        mAdBlockJob = launchIO {
            ThumbnailAdScanner.adBlockEvents
                .onSubscription { reconcileAdStateFromStore() }
                .collect { event ->
                    if (event.gid == galleryInfo.gid &&
                        mAdState.applyExternalEvent(event.pageIndex, event.isBlocked, Settings.stripExtraneousAds)
                    ) {
                        notifyGetImageFailure(event.pageIndex, AD_DETECTED_ERROR)
                    }
                }
        }
        notifyGetPages(mSpiderInfo.pages)
        launchThumbnailAdScan()
    }

    private suspend fun prepareUpgrade() {
        mOldDownloadDir = mSpiderInfo.upgradeFrom?.let { gid ->
            SpiderDen.getGalleryDownloadDir(gid)?.takeIf { it.isDirectory }
        }
        mOldDownloadDir?.findFile(SPIDER_INFO_FILENAME)?.let { oldSpiderInfoFile ->
            val oldSpiderInfo = readFromUniFile(oldSpiderInfoFile)
            if (oldSpiderInfo != null && oldSpiderInfo.gid == mSpiderInfo.upgradeFrom) {
                if (oldSpiderInfo.pTokenMap.size != oldSpiderInfo.pages) {
                    getPTokenFromMultiPageViewer(
                        oldSpiderInfo.gid,
                        oldSpiderInfo.token!!,
                        oldSpiderInfo,
                    )
                    if (oldSpiderInfo.pTokenMap.size == oldSpiderInfo.pages) {
                        oldSpiderInfo.saveToUniFile(oldSpiderInfoFile)
                    }
                }
                mOldHashMap = oldSpiderInfo.pTokenMap.entries.associateBy({ it.value }, { it.key }).toMutableMap()
            }
        }
    }

    private fun reconcileAdStateFromStore() {
        val snapshot = AdPageStateStore.loadSnapshot(galleryInfo.gid)
        val newlySynced = mAdState.markBlockedRespectingBypass(snapshot.blockedPages)
        for (page in newlySynced) {
            if (::mSpiderInfo.isInitialized) {
                mSpiderInfo.addBlockedAdPage(page)
            }
            if (Settings.stripExtraneousAds && !mAdState.isBypassed(page)) {
                notifyGetImageFailure(page, AD_DETECTED_ERROR)
            }
        }
    }

    private fun launchThumbnailAdScan() {
        if (!Settings.stripExtraneousAds || !hasAds || size <= 0) return
        mThumbnailScanJob?.cancel()
        mThumbnailScanJob = ThumbnailAdScanner.launchScan(
            context = EhApplication.application,
            gid = galleryInfo.gid,
            token = galleryInfo.token.orEmpty(),
            totalPages = size,
            previewPerPage = mSpiderInfo.previewPerPage.takeIf { it > 0 } ?: 40,
            bypassPages = mAdState.bypassedSnapshot(),
        )
    }

    suspend fun awaitReady(): Boolean {
        prepareJob.join()
        return isReady
    }

    private fun stop() {
        mThumbnailScanJob?.cancel()
        mAdBlockJob?.cancel()
        clearRetainedBlockedImages(markStopped = true)
        val queenScope = this
        launchIO {
            queenScope.cancel()
            runCatching {
                writeSpiderInfoToLocal()
            }.onFailure {
                it.printStackTrace()
            }
        }
    }

    val size
        get() = mPageStateArray.size

    fun getImageUrl(index: Int): String? = synchronized(mImageUrls) {
        return mImageUrls[index.toLong()]
    }

    fun forceRequest(index: Int) {
        if (isAdBlocked(index)) {
            notifyGetImageFailure(index, AD_DETECTED_ERROR)
            return
        }
        request(index, isVisible = true, force = true)
    }

    fun request(index: Int, isVisible: Boolean = true) {
        if (isAdBlocked(index)) {
            notifyGetImageFailure(index, AD_DETECTED_ERROR)
            return
        }
        request(index, isVisible = isVisible, force = false)
    }

    private fun getPageState(index: Int): Int {
        synchronized(mPageStateLock) {
            return if (index >= 0 && index < mPageStateArray.size) {
                mPageStateArray[index]
            } else {
                STATE_NONE
            }
        }
    }

    fun cancelRequest(index: Int) {
        mWorkerScope.cancelDecode(index)
    }

    fun updateWindow(
        visiblePages: Set<Int>,
        adjacentPages: Set<Int>,
        preloadPages: List<Int>,
        keepBounds: Pair<Int, Int>,
    ) {
        mWorkerScope.updateWindow(visiblePages, adjacentPages, preloadPages, keepBounds)
    }

    private fun request(index: Int, isVisible: Boolean, force: Boolean) {
        // Get page state
        val state = getPageState(index)

        // Fix state for force
        if (force && (state == STATE_FINISHED || state == STATE_FAILED)) {
            // Update state to none at once
            updatePageState(index, STATE_NONE)
        }
        mWorkerScope.launch(index, isVisible, force)
    }

    suspend fun downloadOriginal(index: Int, dir: UniFile, filename: String): UniFile? {
        val pToken = getPToken(index) ?: return null
        val pageUrl = EhUrl.getPageUrl(mSpiderInfo.gid, index, pToken)
        val originImageUrl = EhEngine.getGalleryPage(pageUrl, mSpiderInfo.gid, mSpiderInfo.token)
            .originImageUrl ?: return save(index, dir, filename)
        return runSuspendCatching {
            val targetImageUrl = EhEngine.getOriginalImageUrl(originImageUrl, pageUrl)
            mSpiderDen.saveImageFromUrl(targetImageUrl, pageUrl, dir, filename)
        }.onFailure {
            it.printStackTrace()
        }.getOrNull()
    }

    fun save(index: Int, file: UniFile): Boolean {
        val state = getPageState(index)
        return if (STATE_FINISHED != state) {
            false
        } else {
            mSpiderDen.saveToUniFile(index, file)
        }
    }

    fun save(index: Int, dir: UniFile, filename: String): UniFile? {
        val state = getPageState(index)
        if (STATE_FINISHED != state) {
            return null
        }
        val ext = mSpiderDen.getExtension(index)
        val dst = dir.subFile(if (null != ext) "$filename.$ext" else filename) ?: return null
        return if (!mSpiderDen.saveToUniFile(index, dst)) null else dst
    }

    fun getExtension(index: Int): String? {
        val state = getPageState(index)
        return if (STATE_FINISHED != state) {
            null
        } else {
            mSpiderDen.getExtension(index)
        }
    }

    private fun readSpiderInfoFromLocal(): SpiderInfo? = mSpiderDen.downloadDir?.run {
        findFile(SPIDER_INFO_FILENAME)?.let { file ->
            readFromUniFile(file)?.takeIf {
                it.gid == galleryInfo.gid && it.token == galleryInfo.token
            }
        }
    }
        ?: readFromCache(galleryInfo.gid)?.takeIf { it.gid == galleryInfo.gid && it.token == galleryInfo.token }

    private suspend fun readSpiderInfoFromInternet(): SpiderInfo? {
        val url = EhUrl.getGalleryDetailUrl(
            galleryInfo.gid,
            galleryInfo.token,
            0,
            false,
            GET_FULL_HASH,
        )
        val request = EhRequestBuilder(url, EhUrl.referer).build()
        return runSuspendCatching {
            plainTextOkHttpClient.newCall(request).executeAsync().use { response ->
                val body = response.body.string()
                val pages = GalleryDetailParser.parsePages(body)
                val spiderInfo = SpiderInfo(galleryInfo.gid, galleryInfo.token, pages)
                readPreviews(body, 0, spiderInfo)
                if (galleryInfo.hasAds || GalleryDetailParser.hasExtraneousAdsTag(body)) {
                    spiderInfo.hasAds = true
                }
                if (galleryInfo.isWebtoon || GalleryDetailParser.hasWebtoonTag(body)) {
                    spiderInfo.isWebtoon = true
                }
                spiderInfo
            }
        }.onFailure {
            it.printStackTrace()
        }.getOrNull()
    }

    private suspend fun getPTokenFromMultiPageViewer(gid: Long, token: String, spiderInfo: SpiderInfo) {
        if (!isMPVAvailable) return
        runSuspendCatching {
            EhEngine.getPTokenFromMultiPageViewer(
                gid,
                token,
                GET_FULL_HASH,
            ).forEachIndexed { index, pToken ->
                synchronized(spiderInfo.pTokenMap) {
                    spiderInfo.pTokenMap[index] = pToken
                }
            }
        }.onFailure {
            it.printStackTrace()
        }
    }

    private suspend fun getPTokenFromMultiPageViewer(index: Int): String? {
        getPTokenFromMultiPageViewer(galleryInfo.gid, galleryInfo.token!!, mSpiderInfo)
        return synchronized(mSpiderInfo.pTokenMap) { mSpiderInfo.pTokenMap[index] }
    }

    private suspend fun getPTokenFromInternet(index: Int): String? {
        // Check previewIndex
        val previewIndex = if (mSpiderInfo.previewPerPage > 0) {
            (index / mSpiderInfo.previewPerPage).coerceAtMost(mSpiderInfo.previewPages.takeIf { it > 0 }?.minus(1) ?: Int.MAX_VALUE)
        } else {
            0
        }
        val url = EhUrl.getGalleryDetailUrl(
            galleryInfo.gid,
            galleryInfo.token,
            previewIndex,
            false,
            GET_FULL_HASH,
        )
        val request = EhRequestBuilder(url, EhUrl.referer).build()
        return runSuspendCatching {
            plainTextOkHttpClient.newCall(request).executeAsync().use { response ->
                val body = response.body.string()
                readPreviews(body, previewIndex, mSpiderInfo)
                synchronized(mSpiderInfo.pTokenMap) { mSpiderInfo.pTokenMap[index] }
            }
        }.getOrElse {
            it.printStackTrace()
            null
        }
    }

    suspend fun getPToken(index: Int): String? {
        if (index !in 0 until size) return null
        synchronized(mSpiderInfo.pTokenMap) { mSpiderInfo.pTokenMap[index] }?.let { return it }
        return getPTokenFromMultiPageViewer(index)
            ?: getPTokenFromInternet(index)
            // Preview size may changed, so try to get pToken twice
            ?: getPTokenFromInternet(index)
    }

    @Synchronized
    private fun writeSpiderInfoToLocal() {
        if (!isReady) return
        mSpiderInfo.replaceBlockedAdPages(mAdState.blockedSnapshot())
        if (hasAds) {
            mSpiderInfo.hasAds = true
        }
        if (isWebtoon) {
            mSpiderInfo.isWebtoon = true
        }
        synchronized(mSpiderInfo.pTokenMap) {
            mSpiderDen.downloadDir?.run { createFile(SPIDER_INFO_FILENAME)?.also { mSpiderInfo.saveToUniFile(it) } }
            mSpiderInfo.saveToCache()
        }
    }

    private fun isStateDone(state: Int): Boolean = state == STATE_FINISHED || state == STATE_FAILED

    fun updatePageState(index: Int, @State state: Int, error: String? = null) {
        var oldState: Int
        synchronized<Unit>(mPageStateLock) {
            oldState = mPageStateArray[index]
            mPageStateArray[index] = state
            if (!isStateDone(oldState) && isStateDone(state)) {
                mDownloadedPages.incrementAndGet()
            } else if (isStateDone(oldState) && !isStateDone(state)) {
                mDownloadedPages.decrementAndGet()
            }
            if (oldState != STATE_FINISHED && state == STATE_FINISHED) {
                mFinishedPages.incrementAndGet()
            } else if (oldState == STATE_FINISHED && state != STATE_FINISHED) {
                mFinishedPages.decrementAndGet()
            }
        }

        // Notify listeners
        if (state == STATE_FAILED) {
            notifyPageFailure(index, error)
        } else if (state == STATE_FINISHED) {
            notifyPageSuccess(index)
        }
        if (mDownloadedPages.get() == size) notifyAllPageDownloaded()
    }

    @IntDef(MODE_READ, MODE_DOWNLOAD)
    @Retention
    annotation class Mode

    @IntDef(STATE_NONE, STATE_DOWNLOADING, STATE_FINISHED, STATE_FAILED)
    @Retention(AnnotationRetention.SOURCE)
    annotation class State
    interface OnSpiderListener {
        fun onGetPages(pages: Int)
        fun onGet509(index: Int)
        fun onPageDownload(index: Int, contentLength: Long, receivedSize: Long, bytesRead: Int)
        fun onPageSuccess(index: Int, finished: Int, downloaded: Int, total: Int)
        fun onPageFailure(index: Int, error: String?, finished: Int, downloaded: Int, total: Int)
        fun onFinish(finished: Int, downloaded: Int, total: Int)
        fun onGetImageSuccess(index: Int, image: Image?)
        fun onGetImageFailure(index: Int, error: String?)
        fun onPageNetworkInfo(index: Int, info: String)
    }

    private val mWorkerScope = object {
        private val pTokenLock = Mutex()
        private val delayLock = Mutex()
        private val delayTimeLock = Any()

        @Volatile
        private var showKey: String? = null
        private val showKeyLock = Mutex()
        private val mDownloadDelay = Settings.downloadDelay.milliseconds
        private var lastRequestTime = TimeSource.Monotonic.markNow()
        private var delayWakeup: CompletableDeferred<Unit>? = null
        private val isDownloadMode get() = scheduler.isDownloadMode

        private val scheduler = PageFetcherScheduler(
            scope = this@SpiderQueen,
            downloadThreadCount = Settings.downloadThreadCount,
            isPageFinished = { index -> mPageStateArray[index] == STATE_FINISHED },
            onPromoteToVisible = {
                synchronized(delayTimeLock) { delayWakeup }?.complete(Unit)
            },
            onFailure = { index, throwable ->
                if (throwable is CancellationException) {
                    if (mReadReference > 0) {
                        Log.d(WORKER_DEBUG_TAG, "Download image $index cancelled")
                        if (throwable.message != FORCE_RETRY) {
                            updatePageState(index, STATE_FAILED, "Cancelled")
                        }
                    }
                } else {
                    val errorMessage = ExceptionUtils.getReadableString(throwable)
                    if (errorMessage == "Invalid page.") {
                        synchronized(mSpiderInfo.pTokenMap) { mSpiderInfo.pTokenMap.remove(index) }
                    }
                    updatePageState(index, STATE_FAILED, errorMessage)
                }
            },
            doDownload = { index, force, skipHath, isVisible -> doInJob(index, force, skipHath, isVisible) },
        )

        fun cancelDecode(index: Int) {
            decoder.cancel(index)
        }

        fun enterDownloadMode() {
            scheduler.enterDownloadMode(size)
        }

        fun exitDownloadMode() {
            scheduler.exitDownloadMode()
        }

        fun updateWindow(
            visiblePages: Set<Int>,
            adjacentPages: Set<Int>,
            preloadPages: List<Int>,
            keepBounds: Pair<Int, Int>,
        ) {
            scheduler.updateWindow(visiblePages, adjacentPages, preloadPages, keepBounds)
        }

        fun clearRAList() {
            scheduler.clearRAList()
        }

        fun launch(index: Int, isVisible: Boolean = true, force: Boolean = false) {
            check(index in 0 until size)
            val priority = if (isVisible) FetchPriority.VISIBLE else FetchPriority.ADJACENT
            if (force || getPageState(index) != STATE_FINISHED) {
                scheduler.launchForeground(index, priority, force)
            }
            if (force) decoder.cancel(index)
            decoder.launch(index, force)
        }

        private suspend fun getPTokenDedup(index: Int): String? {
            if (index !in 0 until size) return null
            synchronized(mSpiderInfo.pTokenMap) { mSpiderInfo.pTokenMap[index] }?.let { return it }
            return pTokenLock.withLock {
                getPToken(index)
            }
        }

        private suspend fun awaitDownloadDelayIfNeeded(isVisible: () -> Boolean) {
            if (mDownloadDelay <= Duration.ZERO || isVisible()) {
                synchronized(delayTimeLock) {
                    lastRequestTime = TimeSource.Monotonic.markNow()
                }
                return
            }
            delayLock.withLock {
                if (!isVisible()) {
                    val remaining = synchronized(delayTimeLock) {
                        mDownloadDelay - lastRequestTime.elapsedNow()
                    }
                    if (remaining > Duration.ZERO) {
                        val signal = CompletableDeferred<Unit>()
                        synchronized(delayTimeLock) { delayWakeup = signal }
                        try {
                            if (!isVisible()) {
                                withTimeoutOrNull(remaining) { signal.await() }
                            }
                        } finally {
                            synchronized(delayTimeLock) {
                                if (delayWakeup === signal) delayWakeup = null
                            }
                        }
                    }
                }
                synchronized(delayTimeLock) {
                    lastRequestTime = TimeSource.Monotonic.markNow()
                }
            }
        }

        private suspend fun doInJob(index: Int, force: Boolean, skipHath: Boolean, isVisible: () -> Boolean) {
            if (isAdBlocked(index)) {
                Log.d(WORKER_DEBUG_TAG, "Page $index is an ad, skipping download")
                updatePageState(index, STATE_FINISHED)
                return
            }
            if (!force && index in mSpiderDen) {
                notifyPageNetworkInfo(index, "Image found in cache/disk")
                return updatePageState(index, STATE_FINISHED)
            }
            notifyPageNetworkInfo(index, "Fetching page token...")
            val pToken = getPTokenDedup(index) ?: return updatePageState(index, STATE_FAILED, PTOKEN_FAILED_MESSAGE)
            val previousPToken = getPTokenDedup(index - 1)

            mOldDownloadDir?.let { oldDir ->
                (mOldHashMap?.get(pToken) ?: mOldHashMap?.get(pToken.take(10)))?.let { oldIndex ->
                    if (mSpiderDen.copyFromUniFileToDownloadDir(oldDir, oldIndex, index)) {
                        return updatePageState(index, STATE_FINISHED)
                    }
                }
            }

            awaitDownloadDelayIfNeeded(isVisible)
            updatePageState(index, STATE_DOWNLOADING)

            var errorMessage: String? = null
            var skipHathKey: String? = null
            val usedSkipHathKeys = HashSet<String>()
            var baseOriginImageUrl: String? = null
            var forceHtml = false
            fun appendNl(url: String, nl: String): String = if ("?" in url) "$url&nl=$nl" else "$url?nl=$nl"
            fun isFatalError(e: Throwable): Boolean = when (e) {
                is QuotaExceededException,
                is InsufficientFundsException,
                is NotLoggedInException,
                -> true
                is EhException -> {
                    val msg = e.message.orEmpty()
                    msg.contains("has been banned", ignoreCase = true) ||
                        msg.contains("temporarily banned", ignoreCase = true) ||
                        msg.contains("Sad Panda", ignoreCase = true) ||
                        msg == "Invalid page."
                }
                else -> false
            }
            fun shouldRetrySameUrl(e: Throwable, receivedBytes: Long): Boolean {
                if (isFatalError(e)) return false
                return when (e) {
                    is LowSpeedException,
                    is FileHashMismatchException,
                    -> false
                    is StatusCodeException -> e.responseCode >= 500
                    is SocketTimeoutException -> receivedBytes > 0L
                    is IOException -> true
                    else -> false
                }
            }
            suspend fun fetchPageViaHtml(): String {
                var pageUrl = EhUrl.getPageUrl(mSpiderInfo.gid, index, pToken)
                // Skipping H@H costs 50 points, only use it as last resort
                val nl = skipHathKey
                if (nl != null) {
                    usedSkipHathKeys.add(nl)
                    pageUrl = appendNl(pageUrl, nl)
                }
                return EhEngine.getGalleryPage(pageUrl, mSpiderInfo.gid, mSpiderInfo.token)
                    .let { result ->
                        check509(result.imageUrl)
                        skipHathKey = result.skipHathKey
                        baseOriginImageUrl = result.originImageUrl
                        showKey = result.showKey
                        result.imageUrl
                    }
            }
            runSuspendCatching {
                for (retries in 0 until 3) {
                    if (retries > 0 && skipHathKey != null && skipHathKey in usedSkipHathKeys) {
                        Log.d(WORKER_DEBUG_TAG, "Download image $index: duplicate skipHathKey $skipHathKey, stopping retries")
                        break
                    }
                    var imageUrl: String? = null
                    var usedNlInHtmlThisRound = false
                    val wantOrigin = Settings.getDownloadOriginImage(mSpiderDen.downloadDir != null)
                    if (!(retries > 0 && wantOrigin && baseOriginImageUrl != null && !forceHtml)) {
                        var localShowKey = showKey
                        if (localShowKey == null) {
                            showKeyLock.withLock {
                                localShowKey = showKey
                                if (localShowKey == null) {
                                notifyPageNetworkInfo(index, "Fetching page HTML...")
                                    usedNlInHtmlThisRound = skipHathKey != null
                                    imageUrl = fetchPageViaHtml()
                                    localShowKey = showKey
                                }
                            }
                        } else if (forceHtml) {
                        notifyPageNetworkInfo(index, "Fetching page HTML...")
                            usedNlInHtmlThisRound = skipHathKey != null
                            imageUrl = fetchPageViaHtml()
                            localShowKey = showKey
                        }

                        if (imageUrl == null) {
                        notifyPageNetworkInfo(index, "Fetching page via API...")
                            runSuspendCatching {
                                EhEngine.getGalleryPageApi(
                                    mSpiderInfo.gid,
                                    index,
                                    pToken,
                                    localShowKey,
                                    previousPToken,
                                )
                            }.onSuccess {
                                check509(it.imageUrl)
                                imageUrl = it.imageUrl
                                skipHathKey = it.skipHathKey
                                baseOriginImageUrl = it.originImageUrl
                            }.onFailure {
                                if (isFatalError(it)) throw it
                                if (it.message?.contains("Key mismatch", ignoreCase = true) == true) {
                                    showKey = null
                                }
                                errorMessage = ExceptionUtils.getReadableString(it)
                                forceHtml = true
                                runSuspendCatching {
                                    usedNlInHtmlThisRound = skipHathKey != null
                                    imageUrl = fetchPageViaHtml()
                                }.onFailure { htmlError ->
                                    if (isFatalError(htmlError) || retries >= 2) {
                                        throw htmlError
                                    }
                                    errorMessage = ExceptionUtils.getReadableString(htmlError)
                                    continue
                                }
                            }
                        }
                    }

                    if (retries == 0 && skipHath) {
                        forceHtml = true
                        continue
                    }

                    val targetImageUrl: String?
                    val referer: String?

                    val originUrl = baseOriginImageUrl
                    if (wantOrigin && originUrl != null) {
                        val requestOriginUrl = if (retries > 0 && !usedNlInHtmlThisRound && skipHathKey != null) {
                            usedSkipHathKeys.add(skipHathKey!!)
                            appendNl(originUrl, skipHathKey!!)
                        } else {
                            originUrl
                        }
                        val pageUrl = EhUrl.getPageUrl(mSpiderInfo.gid, index, pToken)
                        val resolvedOrigin = runSuspendCatching {
                            EhEngine.getOriginalImageUrl(requestOriginUrl, pageUrl)
                        }.onFailure { originErr ->
                            if (isFatalError(originErr) || retries >= 2) {
                                throw originErr
                            }
                            errorMessage = ExceptionUtils.getReadableString(originErr)
                            delay(SAME_URL_RETRY_DELAY_MS)
                        }.getOrNull() ?: continue
                        targetImageUrl = resolvedOrigin
                        referer = EhUrl.referer
                    } else {
                        // Original image url won't change, so only set forceHtml in this case
                        forceHtml = true
                        targetImageUrl = imageUrl
                        referer = null
                    }
                    checkNotNull(targetImageUrl)
                    synchronized(mImageUrls) {
                        mImageUrls[index.toLong()] = targetImageUrl
                    }

                    for (sameUrlAttempt in 0..1) {
                        val received = AtomicLong(0)
                        val downloadResult = runCatching {
                            notifyPageNetworkInfo(index, "Start download attempt #$retries.$sameUrlAttempt: $targetImageUrl")
                            Log.d(WORKER_DEBUG_TAG, "Start download image $index attempt #$retries.$sameUrlAttempt")
                            coroutineScope {
                                val watchdog = launch {
                                    val startTime = System.nanoTime()
                                    var lastReceived = 0L
                                    var lastCheck = startTime
                                    var prevBytesDelta = 0L
                                    var lowSpeedCounter = 0
                                    delay(2000) // Initial grace period
                                    while (isActive) {
                                        delay(1000)
                                        val currentReceived = received.get()
                                        val now = System.nanoTime()
                                        if (currentReceived == 0L) {
                                            if (now - startTime >= FIRST_BYTE_TIMEOUT_NANOS) {
                                                Log.d(WORKER_DEBUG_TAG, "Download image $index: first byte timeout")
                                                throw SocketTimeoutException("First byte timeout")
                                            }
                                            lastCheck = now
                                            continue
                                        }
                                        val interval = now - lastCheck
                                        if (interval >= 1_000_000_000) {
                                            val currentBytesDelta = currentReceived - lastReceived
                                            val windowBytes = prevBytesDelta + currentBytesDelta
                                            val windowSeconds = (interval + 1_000_000_000).coerceAtMost(2_000_000_000) / 1_000_000_000.0
                                            val speed = (windowBytes / windowSeconds).toLong()
                                            val minSpeed = Settings.timeoutSpeed.toLong() * 1024
                                            if (minSpeed > 0 && speed < minSpeed) {
                                                lowSpeedCounter++
                                                if (lowSpeedCounter >= 3) {
                                                    val msg = "Speed: ${speed / 1024} KB/s < ${minSpeed / 1024} KB/s"
                                                    Log.d(WORKER_DEBUG_TAG, "Download image $index: $msg")
                                                    throw LowSpeedException(targetImageUrl, speed)
                                                }
                                            } else {
                                                lowSpeedCounter = 0
                                            }
                                            prevBytesDelta = currentBytesDelta
                                            lastReceived = currentReceived
                                            lastCheck = now
                                        }
                                    }
                                }

                                try {
                                    val success = mSpiderDen.makeHttpCallAndSaveImage(
                                        index,
                                        targetImageUrl,
                                        referer,
                                    ) { contentLength: Long, receivedSize: Long, bytesRead: Int ->
                                        received.set(receivedSize)
                                        notifyPageDownload(index, contentLength, receivedSize, bytesRead)
                                    }
                                    check(success) { "Failed to download image $index" }
                                } finally {
                                    watchdog.cancel()
                                }
                            }
                        }

                        if (downloadResult.isSuccess) {
                            if (isDownloadMode && isAdBlocked(index)) {
                                mSpiderDen.remove(index)
                                updatePageState(index, STATE_FINISHED)
                                return
                            }
                            val totalPages = mPageStateArray.size
                            val mayBeAd = index >= ThumbnailAdScanner.tailScanStartIndex(totalPages)
                            // Reading checks ads during display decoding; downloads need a separate check.
                            if (isDownloadMode && mayBeAd && hasAds &&
                                mAdState.shouldAnalyzeFeatures(index, Settings.stripExtraneousAds)
                            ) {
                                val src = mSpiderDen.getImageSource(index)
                                if (src != null) {
                                    val isAd = try {
                                        src.use {
                                            val img = Image.decode(
                                                it,
                                                analyzeFeatures = true,
                                                blockOnQr = true,
                                                gid = galleryInfo.gid,
                                                pageIndex = index,
                                                diagStage = "dl",
                                            )
                                            img?.recycle()
                                            false
                                        }
                                    } catch (e: AdDetectedException) {
                                        true
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Throwable) {
                                        false
                                    }
                                    if (isAd) {
                                        Log.d(WORKER_DEBUG_TAG, "Page $index is an ad (detected from downloaded image), removing file and marking blocked")
                                        mSpiderDen.remove(index)
                                        markTailAdsFrom(index, downloadMode = true)
                                        updatePageState(index, STATE_FINISHED)
                                        return
                                    }
                                }
                            }

                            Log.d(WORKER_DEBUG_TAG, "Download image $index succeed")
                            updatePageState(index, STATE_FINISHED)
                            return
                        }

                        val err = downloadResult.exceptionOrNull()!!
                        mSpiderDen.remove(index)
                        Log.d(WORKER_DEBUG_TAG, "Download image $index attempt #$retries.$sameUrlAttempt failed: ${err.javaClass.simpleName}")
                        if (err is CancellationException || isFatalError(err)) {
                            throw err
                        }
                        errorMessage = when (err) {
                            is LowSpeedException -> "Too slow: ${err.speed / 1024} KB/s"
                            else -> ExceptionUtils.getReadableString(err)
                        }
                        if (sameUrlAttempt == 0 && shouldRetrySameUrl(err, received.get())) {
                            delay(SAME_URL_RETRY_DELAY_MS)
                            continue
                        }
                        break
                    }
                }
            }.onFailure {
                if (it is CancellationException) {
                    if (mReadReference > 0) {
                        Log.d(WORKER_DEBUG_TAG, "Download image $index cancelled")
                        if (it.message != FORCE_RETRY) {
                            updatePageState(index, STATE_FAILED, "Cancelled")
                        }
                    }
                    throw it
                }
                errorMessage = ExceptionUtils.getReadableString(it)
                if (errorMessage == "Invalid page.") {
                    synchronized(mSpiderInfo.pTokenMap) { mSpiderInfo.pTokenMap.remove(index) }
                }
                if (it is QuotaExceededException) notifyGet509(index)
            }
            updatePageState(index, STATE_FAILED, errorMessage)
        }

        private val decoder = object {
            private val mSemaphore = Semaphore(4)
            private val mDecodeJobMap = hashMapOf<Int, Job>()

            fun cancel(index: Int) {
                synchronized(mDecodeJobMap) {
                    mDecodeJobMap.remove(index)?.cancel()
                }
            }

            fun launch(index: Int, force: Boolean = false) {
                synchronized(mDecodeJobMap) {
                    val currentJob = mDecodeJobMap[index]
                    if (currentJob?.isActive != true) {
                        mDecodeJobMap[index] = launch {
                            doInJob(index, force)
                        }
                    }
                }
            }

            private suspend fun decodeAndNotify(index: Int, src: com.hippo.image.UniFileSource) {
                src.use {
                    if (isAdBlocked(index)) {
                        notifyGetImageFailure(index, AD_DETECTED_ERROR)
                        return
                    }
                    val totalPages = mPageStateArray.size
                    val mayBeAd = index >= ThumbnailAdScanner.tailScanStartIndex(totalPages)
                    val hasAdsTag = hasAds
                    val analyzeFeatures = mayBeAd && hasAdsTag &&
                        mAdState.shouldAnalyzeFeatures(index, Settings.stripExtraneousAds)
                    val image = try {
                        mSemaphore.withPermit {
                            Image.decode(
                                it,
                                analyzeFeatures = analyzeFeatures,
                                blockOnQr = analyzeFeatures,
                                gid = galleryInfo.gid,
                                pageIndex = index,
                                diagStage = "reader",
                                retainBlockedImage = true,
                            )
                        }
                    } catch (e: AdDetectedException) {
                        retainBlockedImage(index, e.blockedImage)
                        markTailAdsFrom(index)
                        notifyGetImageFailure(index, AD_DETECTED_ERROR)
                        return
                    }

                    try {
                        currentCoroutineContext().ensureActive()
                    } catch (e: CancellationException) {
                        image?.recycle()
                        throw e
                    }
                    if (image == null) {
                        notifyGetImageFailure(index, DECODE_ERROR)
                    } else {
                        notifyGetImageSuccess(index, image)
                    }
                }
            }

            private suspend fun doInJob(index: Int, force: Boolean) {
                runCatching {
                    if (isAdBlocked(index)) {
                        notifyGetImageFailure(index, AD_DETECTED_ERROR)
                        return
                    }
                    if (!force && getPageState(index) != STATE_DOWNLOADING) {
                        val cachedSrc = mSpiderDen.getImageSource(index)
                        if (cachedSrc != null) {
                            try {
                                scheduler.cancelSilently(index)
                                if (getPageState(index) != STATE_FINISHED) {
                                    updatePageState(index, STATE_FINISHED)
                                }
                            } catch (t: Throwable) {
                                cachedSrc.close()
                                throw t
                            }
                            decodeAndNotify(index, cachedSrc)
                            return
                        }
                    }
                    scheduler.awaitPage(index)
                    if (isAdBlocked(index)) {
                        notifyGetImageFailure(index, AD_DETECTED_ERROR)
                        return
                    }
                    val src = mSpiderDen.getImageSource(index)
                    if (src == null) {
                        if (getPageState(index) == STATE_FINISHED) {
                            updatePageState(index, STATE_NONE)
                            request(index)
                        }
                        return
                    }
                    decodeAndNotify(index, src)
                }.onFailure {
                    if (it is CancellationException) throw it
                    notifyGetImageFailure(index, ExceptionUtils.getReadableString(it))
                }
            }
        }
    }

    companion object {
        const val MODE_READ = 0
        const val MODE_DOWNLOAD = 1
        const val STATE_NONE = 0
        const val STATE_DOWNLOADING = 1
        const val STATE_FINISHED = 2
        const val STATE_FAILED = 3
        const val SPIDER_INFO_FILENAME = ".ehviewer"
        const val GET_FULL_HASH = true
        private val sQueenLock = Any()
        private val sQueenMap = LongSparseArray<SpiderQueen>()
        private val PTOKEN_FAILED_MESSAGE get() = GetText.getString(R.string.error_get_ptoken_error)
        private val DECODE_ERROR get() = GetText.getString(R.string.error_decoding_failed)
        private const val MAX_RETAINED_BLOCKED_IMAGES = 4
        private val AD_DETECTED_ERROR get() = GetText.getString(R.string.error_ad_detected)
        private val URL_509_PATTERN = Regex("\\.org/.+/509s?\\.gif")
        private const val FORCE_RETRY = PageFetcherScheduler.FORCE_RETRY
        private const val FIRST_BYTE_TIMEOUT_NANOS = 10_000_000_000L
        private const val SAME_URL_RETRY_DELAY_MS = 300L
        private const val WORKER_DEBUG_TAG = "SpiderQueenWorker"

        fun reset(gid: Long) {
            val queen = synchronized(sQueenLock) { sQueenMap[gid] }
            queen?.resetStates()
        }

        fun clearAllAdBlocks() {
            val queens = synchronized(sQueenLock) {
                buildList(sQueenMap.size()) {
                    for (i in 0 until sQueenMap.size()) {
                        add(sQueenMap.valueAt(i))
                    }
                }
            }
            queens.forEach { it.clearAdBlocksInternal() }
        }

        private fun check509(url: String) {
            if (URL_509_PATTERN in url) throw QuotaExceededException()
        }

        fun obtainSpiderQueen(galleryInfo: GalleryInfo, @Mode mode: Int): SpiderQueen {
            val gid = galleryInfo.gid
            var created = false
            val queen = synchronized(sQueenLock) {
                (
                    sQueenMap[gid] ?: SpiderQueen(galleryInfo).also {
                        sQueenMap[gid] = it
                        created = true
                    }
                    ).also {
                    it.setMode(mode)
                }
            }
            if (created) {
                queen.prepareJob.start()
            }
            queen.launchIO { if (queen.awaitReady()) queen.updateMode() }
            return queen
        }

        fun releaseSpiderQueen(queen: SpiderQueen, @Mode mode: Int) {
            val shouldStop = synchronized(sQueenLock) {
                queen.clearMode(mode)
                if (queen.mReadReference == 0 && queen.mDownloadReference == 0) {
                    if (sQueenMap[queen.galleryInfo.gid] === queen) {
                        sQueenMap.remove(queen.galleryInfo.gid)
                    }
                    true
                } else {
                    false
                }
            }
            if (shouldStop) {
                queen.stop()
            } else {
                queen.launchIO { if (queen.awaitReady()) queen.updateMode() }
            }
        }

        suspend inline fun <T> withQueen(
            galleryInfo: GalleryInfo,
            @Mode mode: Int,
            block: (SpiderQueen) -> T,
        ): T {
            val queen = obtainSpiderQueen(galleryInfo, mode)
            return try {
                block(queen)
            } finally {
                releaseSpiderQueen(queen, mode)
            }
        }

        fun readPreviews(body: String, index: Int, spiderInfo: SpiderInfo) {
            spiderInfo.previewPages = GalleryDetailParser.parsePreviewPages(body)
            val previewSet = GalleryDetailParser.parsePreviewSet(body)
            if (previewSet.size() > 0) {
                if (index == 0) {
                    spiderInfo.previewPerPage = previewSet.size()
                } else {
                    spiderInfo.previewPerPage = previewSet.getPosition(0) / index
                }
            }
            synchronized(spiderInfo.pTokenMap) {
                for (i in 0 until previewSet.size()) {
                    if (GET_FULL_HASH) {
                        spiderInfo.pTokenMap[previewSet.getPosition(i)] = previewSet.getSha1At(i)
                    } else {
                        GalleryPageUrlParser.parse(previewSet.getPageUrlAt(i))?.let {
                            spiderInfo.pTokenMap[it.page] = it.pToken
                        }
                    }
                }
            }
        }
    }
}
