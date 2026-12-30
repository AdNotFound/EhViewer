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
package com.hippo.ehviewer.preference

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.util.Xml
import com.hippo.ehviewer.GetText
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhEngine.fillGalleryListByApi
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.client.data.BaseGalleryInfo
import com.hippo.ehviewer.client.parser.GalleryDetailUrlParser
import com.hippo.ehviewer.dao.DownloadInfo
import com.hippo.ehviewer.download.DownloadManager
import com.hippo.ehviewer.spider.SpiderDen
import com.hippo.ehviewer.spider.SpiderInfo
import com.hippo.ehviewer.spider.SpiderQueen.Companion.SPIDER_INFO_FILENAME
import com.hippo.ehviewer.spider.readFromUniFile
import com.hippo.ehviewer.spider.saveToUniFile
import com.hippo.unifile.UniFile
import com.hippo.unifile.openInputStream
import com.hippo.util.launchUI
import com.hippo.util.runSuspendCatching
import com.hippo.util.withUIContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import okio.buffer
import okio.source
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.util.Locale

class RestoreDownloadPreference(
    context: Context,
    attrs: AttributeSet? = null,
) : TaskPreference(context, attrs) {
    @SuppressLint("ParcelCreator")
    private class RestoreItem(
        val dir: UniFile,
        val dirname: String,
        val fallbackTitle: String,
        val fallbackPages: Int,
        val localImageCount: Int?,
        val needsSpiderInfo: Boolean,
        gid: Long,
        token: String?,
    ) : BaseGalleryInfo(gid, token)

    override val jobTitle = JOB_TITLE_RESTORE_DOWNLOAD

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun launchJob() {
        val activeJob = singletonJob?.takeIf { it.isActive }
        if (activeJob != null) {
            trackCompletion(activeJob) {
                launchUI {
                    dismissTaskDialog()
                }
            }
        } else {
            val newJob = backgroundScope.async { doRealWorkAndApply() }
            singletonJob = newJob
            newJob.invokeOnCompletion {
                if (singletonJob === newJob) singletonJob = null
            }
            trackCompletion(newJob) { cause ->
                if (cause == null) {
                    val tip = newJob.getCompleted()
                    launchUI {
                        if (mTaskDialog != null) {
                            showTip(tip)
                            dismissTaskDialog()
                        }
                    }
                }
            }
        }
    }

    companion object {
        private fun getRestoreItem(
            dir: UniFile,
            seenGids: MutableSet<Long>,
            onRestoreDir: () -> Unit,
        ): RestoreItem? {
            if (!dir.isDirectory) return null
            return runCatching {
                var comicInfoTitle: String? = null
                var spiderPages = 0
                var needsSpiderInfo = false
                val gid: Long
                val token: String?
                val spiderInfo = dir.findFile(SPIDER_INFO_FILENAME)?.let { readFromUniFile(it) }
                if (spiderInfo != null) {
                    gid = spiderInfo.gid
                    token = spiderInfo.token
                    spiderPages = spiderInfo.pages
                } else {
                    val comicFile = dir.findFile(COMIC_INFO_FILE) ?: return null
                    val xml = comicFile.openInputStream().source().buffer().use { it.readUtf8() }
                    comicInfoTitle = parseComicInfoTitle(xml)
                    val parsed = GalleryDetailUrlParser.parse(xml) ?: return null
                    gid = parsed.gid
                    token = parsed.token
                    needsSpiderInfo = true
                }
                if (!seenGids.add(gid)) return null
                val dirname = dir.name ?: return null
                if (DownloadManager.containDownloadInfo(gid)) {
                    val dbDirname = DownloadManager.getDownloadDirname(gid)
                    if (null == dbDirname || dirname != dbDirname) {
                        DownloadManager.putDownloadDirname(gid, dirname)
                        onRestoreDir()
                    }
                    return null
                }
                val fallbackTitle = comicInfoTitle ?: stripGidPrefix(dirname, gid)
                val localImageCount = if (spiderPages > 0) null else countLocalImages(dir)
                val fallbackPages = if (spiderPages > 0) spiderPages else (localImageCount ?: 0)
                RestoreItem(dir, dirname, fallbackTitle, fallbackPages, localImageCount, needsSpiderInfo, gid, token)
            }.onFailure {
                it.printStackTrace()
            }.getOrNull()
        }

        private fun parseComicInfoTitle(xml: String): String? = runCatching {
            val parser = Xml.newPullParser()
            parser.setInput(StringReader(xml))
            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG && parser.name == "Title") {
                    return@runCatching parser.nextText().trim().takeIf { it.isNotEmpty() }
                }
                eventType = parser.next()
            }
            null
        }.getOrNull()

        private fun stripGidPrefix(dirname: String, gid: Long): String {
            val prefix = "$gid-"
            return if (dirname.startsWith(prefix) && dirname.length > prefix.length) {
                dirname.removePrefix(prefix)
            } else {
                dirname
            }
        }

        private fun countLocalImages(dir: UniFile): Int {
            val files = dir.listFiles() ?: return 0
            return files.count { file ->
                val name = file.name ?: return@count false
                if (!file.isFile || name.startsWith(".")) return@count false
                val dot = name.lastIndexOf('.')
                dot >= 0 && name.substring(dot).lowercase(Locale.US) in SpiderDen.COMPAT_IMAGE_EXTENSIONS
            }
        }

        private suspend fun doRealWorkAndApply(): String {
            val dir = Settings.downloadLocation ?: return RESTORE_FAILED
            val files = dir.listFiles() ?: return RESTORE_FAILED
            var restoreDirCount = 0
            val result = runSuspendCatching {
                val seenGids = HashSet<Long>()
                val items = files.mapNotNull { getRestoreItem(it, seenGids) { restoreDirCount++ } }
                val apiItems = items.filter { !it.token.isNullOrBlank() }
                if (apiItems.isNotEmpty()) {
                    runSuspendCatching {
                        fillGalleryListByApi(apiItems, EhUrl.referer)
                    }.onFailure {
                        it.printStackTrace()
                    }
                }
                items
            }.onFailure {
                it.printStackTrace()
            }.getOrNull() ?: return RESTORE_FAILED

            if (result.isEmpty()) {
                return RESTORE_COUNT_MSG(restoreDirCount)
            }

            val itemStates = result.map { item ->
                val isLocalFallback = item.title.isNullOrBlank()
                if (isLocalFallback) {
                    item.title = item.fallbackTitle
                }
                if (item.pages <= 0) {
                    item.pages = item.fallbackPages
                }
                if (item.needsSpiderInfo) {
                    runCatching {
                        item.dir.createFile(SPIDER_INFO_FILENAME)?.also {
                            SpiderInfo(item.gid, item.token, item.pages).saveToUniFile(it)
                        }
                    }.onFailure {
                        it.printStackTrace()
                    }
                }
                val state = if (isLocalFallback && item.pages > 0) {
                    val localCount = item.localImageCount ?: countLocalImages(item.dir)
                    if (localCount >= item.pages) DownloadInfo.STATE_FINISH else DownloadInfo.STATE_NONE
                } else {
                    DownloadInfo.STATE_NONE
                }
                item to state
            }
            var count = 0
            withUIContext {
                itemStates.forEach { (item, state) ->
                    DownloadManager.putDownloadDirname(item.gid, item.dirname)
                    DownloadManager.addDownload(item, null, state)
                    count++
                }
            }
            return RESTORE_COUNT_MSG(count + restoreDirCount)
        }

        private val JOB_TITLE_RESTORE_DOWNLOAD get() = GetText.getString(R.string.settings_download_restore_download_items)
        private val RESTORE_NOT_FOUND get() = GetText.getString(R.string.settings_download_restore_not_found)
        private val RESTORE_FAILED get() = GetText.getString(R.string.settings_download_restore_failed)
        private val RESTORE_COUNT_MSG =
            { cnt: Int -> if (cnt == 0) RESTORE_NOT_FOUND else GetText.getString(R.string.settings_download_restore_successfully, cnt) }
    }
}

private const val COMIC_INFO_FILE = "ComicInfo.xml"
private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

@Volatile
private var singletonJob: Deferred<String>? = null
