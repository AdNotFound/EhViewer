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
import com.hippo.ehviewer.adblock.AdPageAction
import com.hippo.ehviewer.adblock.AdPageMarkUndo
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

    fun adMenuActions(index: Int): List<AdPageAction> = mSpiderQueen.adMenuActions(index)

    fun applyAdAction(
        index: Int,
        action: AdPageAction,
        onApplied: (AdPageMarkUndo?) -> Unit = {},
    ) {
        mSpiderQueen.launchIO {
            val undo = mSpiderQueen.applyAdAction(index, action)
            if (action == AdPageAction.MARK_AS_AD && undo == null) return@launchIO
            if (action == AdPageAction.SHOW_PAGE) {
                val retained = mSpiderQueen.takeRetainedBlockedImage(index)
                if (retained != null) {
                    notifyPageSucceed(index, retained)
                    withUIContext { onApplied(undo) }
                    return@launchIO
                }
            }
            refreshPageAfterAdChange(index)
            withUIContext { onApplied(undo) }
        }
    }

    fun undoAdMark(undo: AdPageMarkUndo, onUndone: () -> Unit) {
        mSpiderQueen.launchIO {
            mSpiderQueen.undoAdMark(undo)
            refreshPageAfterAdChange(undo.pageIndex)
            withUIContext { onUndone() }
        }
    }

    private fun refreshPageAfterAdChange(index: Int) {
        removeCache(index)
        onForceRequest(index)
    }

    override fun isAdBlocked(index: Int): Boolean = mSpiderQueen.isAdBlocked(index)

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
