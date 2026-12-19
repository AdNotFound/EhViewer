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
package com.hippo.ehviewer.gallery

import com.hippo.ehviewer.GetText
import com.hippo.ehviewer.R
import com.hippo.ehviewer.adblock.AdPageMarkUndo
import com.hippo.ehviewer.adblock.AdPageMode
import com.hippo.ehviewer.client.data.GalleryInfo
import com.hippo.ehviewer.spider.SpiderQueen
import com.hippo.ehviewer.spider.SpiderQueen.Companion.obtainSpiderQueen
import com.hippo.ehviewer.spider.SpiderQueen.Companion.releaseSpiderQueen
import com.hippo.ehviewer.spider.SpiderQueen.OnSpiderListener
import com.hippo.image.Image
import com.hippo.unifile.UniFile
import com.hippo.util.launchIO
import com.hippo.util.withUIContext
import com.hippo.yorozuya.SimpleHandler
import java.util.Locale

class EhGalleryProvider(private val mGalleryInfo: GalleryInfo) :
    GalleryProvider2(),
    OnSpiderListener {
    private lateinit var mSpiderQueen: SpiderQueen
    override fun start() {
        mSpiderQueen = obtainSpiderQueen(mGalleryInfo, SpiderQueen.MODE_READ)
        mSpiderQueen.addOnSpiderListener(this)
    }

    override fun stop() {
        super.stop()
        mSpiderQueen.removeOnSpiderListener(this)
        // Activity recreate may called, so wait 3000s
        SimpleHandler.getInstance().postDelayed(ReleaseTask(mSpiderQueen), 3000)
    }

    override val startPage
        get() = mSpiderQueen.startPage

    override fun getImageFilename(index: Int): String = String.format(
        Locale.US,
        "%d-%s-%08d",
        mGalleryInfo.gid,
        mGalleryInfo.token,
        index + 1,
    )

    override fun getImageFilenameWithExtension(index: Int): String {
        val extension = mSpiderQueen.getExtension(index)
        if (extension != null) {
            return String.format(
                Locale.US,
                "%d-%s-%08d.%s",
                mGalleryInfo.gid,
                mGalleryInfo.token,
                index + 1,
                extension,
            )
        }
        return String.format(
            Locale.US,
            "%d-%s-%08d",
            mGalleryInfo.gid,
            mGalleryInfo.token,
            index + 1,
        )
    }

    override fun save(index: Int, file: UniFile): Boolean = mSpiderQueen.save(index, file)

    override fun save(index: Int, dir: UniFile, filename: String): UniFile? = mSpiderQueen.save(index, dir, filename)

    override suspend fun downloadOriginal(index: Int, dir: UniFile, filename: String): UniFile? = mSpiderQueen.downloadOriginal(index, dir, filename)

    override fun putStartPage(page: Int) {
        mSpiderQueen.putStartPage(page)
    }

    override val size: Int
        get() = mSpiderQueen.size

    override fun getImageUrl(index: Int): String? = mSpiderQueen.getImageUrl(index)

    override fun onRequest(index: Int) {
        onRequest(index, true)
    }

    override fun onRequest(index: Int, isVisible: Boolean) {
        if (mSpiderQueen.isAdBlocked(index)) {
            notifyPageFailed(index, GetText.getString(R.string.error_ad_detected))
            return
        }
        notifyPageWait(index)
        mSpiderQueen.request(index, isVisible)
    }

    override fun onForceRequest(index: Int) {
        if (mSpiderQueen.isAdBlocked(index)) {
            notifyPageFailed(index, GetText.getString(R.string.error_ad_detected))
            return
        }
        notifyPageWait(index)
        mSpiderQueen.forceRequest(index)
    }

    fun showOnce(index: Int) {
        mSpiderQueen.showAdPageOnce(index)
        val retained = mSpiderQueen.takeRetainedBlockedImage(index)
        if (retained != null) {
            notifyPageSucceed(index, retained)
            return
        }
        removeCache(index)
        notifyPageWait(index)
        mSpiderQueen.forceRequest(index)
    }

    fun alwaysShow(index: Int) {
        mSpiderQueen.keepAdPageVisible(index)
        val retained = mSpiderQueen.takeRetainedBlockedImage(index)
        if (retained != null) {
            notifyPageSucceed(index, retained)
        }
    }

    fun restoreAdBlocking(index: Int) {
        mSpiderQueen.restoreAdBlocking(index)
        removeCache(index)
        if (mSpiderQueen.isAdBlocked(index)) {
            notifyPageFailed(index, GetText.getString(R.string.error_ad_detected))
        } else {
            notifyPageWait(index)
            mSpiderQueen.forceRequest(index)
        }
    }

    fun endReaderSession() {
        mSpiderQueen.endReaderSession()
    }

    fun adPageMode(index: Int): AdPageMode = mSpiderQueen.adPageMode(index)

    fun markAsAd(index: Int, onMarked: (AdPageMarkUndo) -> Unit) {
        mSpiderQueen.launchIO {
            val undo = mSpiderQueen.markAsAd(index) ?: return@launchIO
            removeCache(index)
            notifyPageFailed(index, GetText.getString(R.string.error_ad_detected))
            withUIContext { onMarked(undo) }
        }
    }

    fun undoMarkAsAd(undo: AdPageMarkUndo, onUndone: () -> Unit) {
        mSpiderQueen.launchIO {
            mSpiderQueen.undoMarkAsAd(undo)
            removeCache(undo.pageIndex)
            if (mSpiderQueen.isAdBlocked(undo.pageIndex)) {
                notifyPageFailed(undo.pageIndex, GetText.getString(R.string.error_ad_detected))
            } else {
                notifyPageWait(undo.pageIndex)
                mSpiderQueen.forceRequest(undo.pageIndex)
            }
            withUIContext { onUndone() }
        }
    }

    override fun isAdBlocked(index: Int): Boolean = mSpiderQueen.isAdBlocked(index)

    override fun isAdBypassed(index: Int): Boolean = mSpiderQueen.isAdBypassed(index)

    override val hasAds: Boolean
        get() = mSpiderQueen.hasAds

    override val isWebtoon: Boolean
        get() = mSpiderQueen.isWebtoon

    override suspend fun awaitReady(): Boolean = mSpiderQueen.awaitReady()

    override val isReady: Boolean
        get() = mSpiderQueen.isReady

    override fun onCancelRequest(index: Int) {
        mSpiderQueen.cancelRequest(index)
    }

    override fun onGetPages(pages: Int) {}

    override fun onGet509(index: Int) {}

    override fun onPageDownload(
        index: Int,
        contentLength: Long,
        receivedSize: Long,
        bytesRead: Int,
    ) {
        if (contentLength > 0) {
            notifyPagePercent(index, receivedSize.toFloat() / contentLength)
        }
    }

    override fun onPageSuccess(index: Int, finished: Int, downloaded: Int, total: Int) {}

    override fun onPageFailure(
        index: Int,
        error: String?,
        finished: Int,
        downloaded: Int,
        total: Int,
    ) {
        notifyPageFailed(index, error)
    }

    override fun onPageNetworkInfo(index: Int, info: String) {
        notifyPageNetworkInfo(index, info)
    }

    override fun onFinish(finished: Int, downloaded: Int, total: Int) {}
    override fun onGetImageSuccess(index: Int, image: Image?) {
        notifyPageSucceed(index, image!!)
    }

    override fun onGetImageFailure(index: Int, error: String?) {
        if (error == GetText.getString(R.string.error_ad_detected)) {
            removeCache(index)
        }
        notifyPageFailed(index, error)
    }

    override fun updateWindow(
        visiblePages: Set<Int>,
        adjacentPages: Set<Int>,
        preloadPages: List<Int>,
        keepBounds: Pair<Int, Int>,
    ) {
        mSpiderQueen.updateWindow(visiblePages, adjacentPages, preloadPages, keepBounds)
    }

    private class ReleaseTask(private var mSpiderQueen: SpiderQueen?) : Runnable {
        override fun run() {
            mSpiderQueen?.let { releaseSpiderQueen(it, SpiderQueen.MODE_READ) }
            mSpiderQueen = null
        }
    }
}
