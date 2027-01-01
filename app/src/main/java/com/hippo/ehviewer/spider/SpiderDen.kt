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
package com.hippo.ehviewer.spider

import com.hippo.ehviewer.EhApplication.Companion.nonCacheOkHttpClient
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhRequestBuilder
import com.hippo.ehviewer.client.EhUtils.getSuitableTitle
import com.hippo.ehviewer.client.data.GalleryInfo
import com.hippo.ehviewer.client.exception.EhException
import com.hippo.ehviewer.client.exception.InsufficientFundsException
import com.hippo.ehviewer.client.exception.NotLoggedInException
import com.hippo.ehviewer.client.exception.QuotaExceededException
import com.hippo.ehviewer.client.getImageKey
import com.hippo.ehviewer.coil.edit
import com.hippo.ehviewer.coil.read
import com.hippo.ehviewer.download.DownloadManager
import com.hippo.ehviewer.gallery.GalleryProvider2.Companion.SUPPORT_IMAGE_EXTENSIONS
import com.hippo.image.UniFileSource
import com.hippo.network.StatusCodeException
import com.hippo.unifile.UniFile
import com.hippo.unifile.openOutputStream
import com.hippo.util.runInterruptibleOkio
import com.hippo.util.runSuspendCatching
import com.hippo.util.sendTo
import com.hippo.yorozuya.FileUtils
import com.hippo.yorozuya.cleanAsDirname
import okhttp3.Response
import okhttp3.coroutines.executeAsync
import okio.HashingSource
import okio.buffer
import okio.sink
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import com.hippo.ehviewer.EhApplication.Companion.imageCache as sCache

class SpiderDen(private val mGalleryInfo: GalleryInfo) {
    private val fileHashRegex = Regex("/h/([0-9a-f]{40})")
    private val url509Regex = Regex("/509s?\\.gif(?:[?#]|$)")
    private val urlKokomadeRegex = Regex("/img/kokomade\\.jpg(?:[?#]|$)")
    private val mGid = mGalleryInfo.gid
    private val downloadDirIndex = DownloadDirIndex(mGalleryInfo.gid)

    @Volatile
    var downloadDir: UniFile? = null
        set(value) {
            if (field !== value) {
                field = value
                downloadDirIndex.invalidate()
            }
        }

    @Volatile
    @SpiderQueen.Mode
    var mode = SpiderQueen.MODE_READ
        set(value) {
            field = value
            if (field == SpiderQueen.MODE_DOWNLOAD && downloadDir == null) {
                val title = getSuitableTitle(mGalleryInfo)
                val dirname = FileUtils.sanitizeFilename("$mGid-$title")
                downloadDir = perSafeDownloadDir(mGid, dirname)
            }
        }

    private fun containInCache(index: Int): Boolean {
        val key = getImageKey(mGid, index)
        return sCache.openSnapshot(key)?.use { true } == true
    }

    private fun containInDownloadDir(index: Int): Boolean {
        val dir = downloadDir ?: return false
        return downloadDirIndex.find(dir, index) != null
    }

    private fun copyFromCacheToDownloadDir(index: Int, skip: Boolean): Boolean {
        val dir = downloadDir ?: return false
        // Find image file in cache
        val key = getImageKey(mGid, index)
        return runCatching {
            sCache.read(key) {
                // Get extension
                val extension = fixExtension("." + metadata.toFile().readText())
                // Don't copy from cache if `download original image` enabled, ignore gif
                if (skip && extension != GIF_IMAGE_EXTENSION) {
                    return false
                }
                // Copy from cache to download dir
                val file = dir.createFile(perFilename(index, extension)) ?: return false
                UniFile.fromFile(data.toFile())!! sendTo file
                downloadDirIndex.put(dir, index, file, extension)
            }
        }.getOrElse {
            it.printStackTrace()
            false
        }
    }

    fun copyFromUniFileToDownloadDir(oldDir: UniFile, oldIndex: Int, index: Int): Boolean {
        val dir = downloadDir ?: return false
        return runCatching {
            val oldFile = findImageFile(oldDir, oldIndex) ?: return false
            val extension = oldFile.name.let { name -> FileUtils.getExtensionFromFilename(name) }
            val file = dir.createFile(perFilename(index, ".$extension")) ?: return false
            oldFile sendTo file
            extension?.let { downloadDirIndex.put(dir, index, file, ".$it") }
            true
        }.getOrElse {
            it.printStackTrace()
            false
        }
    }

    operator fun contains(index: Int): Boolean = when (mode) {
        SpiderQueen.MODE_READ -> {
            containInCache(index) || containInDownloadDir(index)
        }

        SpiderQueen.MODE_DOWNLOAD -> {
            containInDownloadDir(index) || copyFromCacheToDownloadDir(index, Settings.skipCopyImage)
        }

        else -> {
            false
        }
    }

    private fun removeFromCache(index: Int): Boolean {
        val key = getImageKey(mGid, index)
        return sCache.remove(key)
    }

    private fun removeFromDownloadDir(index: Int): Boolean {
        val dir = downloadDir ?: return false
        val file = downloadDirIndex.find(dir, index)?.file ?: return false
        val deleted = file.delete()
        if (deleted || !file.exists()) {
            downloadDirIndex.remove(dir, index, file)
        }
        return deleted
    }

    fun remove(index: Int): Boolean = removeFromCache(index) or removeFromDownloadDir(index)

    private fun findDownloadFileForIndex(index: Int, extension: String): UniFile? {
        val dir = downloadDir ?: return null
        val ext = fixExtension(".$extension")
        return dir.createFile(perFilename(index, ext))?.also { file ->
            downloadDirIndex.put(dir, index, file, ext)
        }
    }

    @Throws(IOException::class)
    suspend fun saveImageFromUrl(
        url: String,
        referer: String?,
        dir: UniFile,
        filename: String,
    ): UniFile? {
        nonCacheOkHttpClient.newCall(EhRequestBuilder(url, referer).build()).executeAsync().use {
            if (it.code >= 400) return null
            val contentType = it.body.contentType()
            if (contentType != null && contentType.type.equals("text", ignoreCase = true)) return null
            val ext = contentType?.subtype ?: "jpg"
            val dst = dir.subFile("$filename.$ext") ?: return null
            val contentLength = it.body.contentLength()
            var succeeded = false
            return runSuspendCatching {
                var ret = 0L
                runInterruptibleOkio {
                    val output = dst.openOutputStream()
                    output.sink().buffer().use { sink ->
                        it.body.source().use { source ->
                            while (true) {
                                val bytesRead = source.read(sink.buffer, 65536)
                                if (bytesRead == -1L) break
                                ret += bytesRead
                                sink.emitCompleteSegments()
                            }
                        }
                        sink.flush()
                        runCatching { output.fd.sync() }
                    }
                }
                succeeded = ret > 0 && (contentLength < 0 || ret == contentLength)
                if (succeeded) dst else null
            }.onFailure { e ->
                e.printStackTrace()
            }.getOrNull().also { result ->
                if (result == null && !succeeded) {
                    dst.delete()
                }
            }
        }
    }

    @Throws(IOException::class)
    suspend fun makeHttpCallAndSaveImage(
        index: Int,
        url: String,
        referer: String?,
        notifyProgress: (Long, Long, Int) -> Unit,
    ): Boolean {
        // TODO: Use HttpEngine[https://developer.android.com/reference/android/net/http/HttpEngine] directly here if available
        // Since we don't want unnecessary copy between jvm heap & native heap
        nonCacheOkHttpClient.newCall(EhRequestBuilder(url, referer).build()).executeAsync().use {
            if (it.code >= 400) throw StatusCodeException(it.code)
            return saveFromHttpResponse(index, it, notifyProgress)
        }
    }

    private suspend fun saveFromHttpResponse(index: Int, response: Response, notifyProgress: (Long, Long, Int) -> Unit): Boolean {
        val url = response.request.url.toString()
        if (url509Regex in url) {
            throw QuotaExceededException()
        }
        if (urlKokomadeRegex in url || url.contains("bounce_login")) {
            throw NotLoggedInException()
        }
        val contentType = response.body.contentType()
        if (contentType != null && contentType.type.equals("text", ignoreCase = true)) {
            val snippet = try {
                response.peekBody(8192).string()
            } catch (_: IOException) {
                ""
            }
            if (snippet.contains("temporarily banned", ignoreCase = true)) {
                throw EhException(snippet.trim().ifEmpty { "Your IP address has been temporarily banned" })
            }
            if (snippet.contains("image viewing limits", ignoreCase = true) ||
                snippet.contains("reached the image limit", ignoreCase = true)
            ) {
                throw QuotaExceededException()
            }
            if (snippet.contains("requires GP", ignoreCase = true)) {
                throw InsufficientFundsException()
            }
            throw IOException("Unexpected text response: ${contentType.type}/${contentType.subtype}")
        }
        val extension = contentType?.subtype ?: "jpg"
        val length = response.body.contentLength()
        if (length == 0L) {
            throw IOException("Empty image response")
        }

        suspend fun doSave(outFile: UniFile, sync: Boolean): Long {
            var ret = 0L
            runInterruptibleOkio {
                // Hash received bytes directly instead of re-reading from slow/proxied storage
                val hashing = HashingSource.sha1(response.body.source())
                val output = outFile.openOutputStream()
                output.sink().buffer().use { sink ->
                    hashing.use { source ->
                        while (true) {
                            val bytesRead = source.read(sink.buffer, 65536)
                            if (bytesRead == -1L) break
                            ret += bytesRead
                            if (sink.buffer.size >= 65536) {
                                sink.emitCompleteSegments()
                            }
                            notifyProgress(length, ret, bytesRead.toInt())
                        }
                    }
                    // Ensure data reaches storage before decoding on slow SD cards
                    sink.flush()
                    if (sync) {
                        runCatching { output.fd.sync() }
                    }
                }
                fileHashRegex.find(url)?.let {
                    val expected = it.groupValues[1]
                    val actual = hashing.hash.hex()
                    if (expected != actual) {
                        throw FileHashMismatchException("File hash mismatch: expected $expected, but got $actual\nURL: $url")
                    }
                }
            }
            return ret
        }

        findDownloadFileForIndex(index, extension)?.let { outFile ->
            val received = try {
                doSave(outFile, sync = true)
            } catch (e: Throwable) {
                outFile.delete()
                downloadDir?.let { downloadDirIndex.remove(it, index, outFile) }
                throw e
            }
            val valid = received > 0 && (length < 0 || received == length)
            if (!valid) {
                outFile.delete()
                downloadDir?.let { downloadDirIndex.remove(it, index, outFile) }
            }
            return valid
        }

        // Read Mode, allow save to cache (Coil DiskCache commits atomically via journal)
        if (mode == SpiderQueen.MODE_READ) {
            val key = getImageKey(mGid, index)
            var received = 0L
            val edited = runSuspendCatching {
                sCache.edit(key) {
                    metadata.toFile().writeText(extension)
                    received = doSave(UniFile.fromFile(data.toFile())!!, sync = false)
                    if (received <= 0 || (length >= 0 && received != length)) {
                        throw IOException("Incomplete image download: $received / $length")
                    }
                }
            }.getOrDefault(false)
            if (edited) return true
        }

        return false
    }

    fun saveToUniFile(index: Int, file: UniFile): Boolean {
        val key = getImageKey(mGid, index)

        // Read from diskCache first
        sCache.read(key) {
            runCatching {
                UniFile.fromFile(data.toFile())!! sendTo file
                return true
            }.onFailure {
                it.printStackTrace()
                return false
            }
        }

        // Read from download dir
        val dir = downloadDir ?: return false
        val cached = downloadDirIndex.find(dir, index)?.file ?: return false
        runCatching {
            cached sendTo file
        }.onFailure {
            if (!cached.exists()) {
                downloadDirIndex.remove(dir, index, cached)
            }
            it.printStackTrace()
            return false
        }.onSuccess {
            return true
        }
        return false
    }

    fun getExtension(index: Int): String? {
        val key = getImageKey(mGid, index)
        return sCache.openSnapshot(key)?.use { it.metadata.toFile().readText() }
            ?: downloadDir?.let { downloadDirIndex.find(it, index)?.extension }
    }

    fun getImageSource(index: Int): UniFileSource? {
        if (mode == SpiderQueen.MODE_READ) {
            val key = getImageKey(mGid, index)
            sCache.openSnapshot(key)?.let {
                val source = UniFile.fromFile(it.data.toFile())!!
                return object : UniFileSource, AutoCloseable by it {
                    override val source = source
                }
            }
        }
        val dir = downloadDir ?: return null
        val source = downloadDirIndex.find(dir, index)?.file ?: return null
        return object : UniFileSource {
            override val source = source
            override fun close() {}
        }
    }

    private class IndexedFile(
        val file: UniFile,
        val extension: String?,
        val rank: Int,
    )

    private class ParsedIndexedFile(
        val index: Int,
        val entry: IndexedFile,
    )

    private class DirIndexSnapshot(
        val dir: UniFile,
        val files: ConcurrentHashMap<Int, IndexedFile>,
    )

    /**
     * Thread-safe lazy index of image files inside [downloadDir].
     *
     * Avoids repeated per-extension `UniFile.findFile()` SAF Binder IPCs by indexing
     * `dir.listFiles()` once into a [ConcurrentHashMap] keyed by 0-based page index.
     * Filenames are extracted from `file.uri.path` rather than `file.name` so indexing
     * does not trigger a per-file `DocumentsContractApi19.getName()` Binder IPC on SAF.
     *
     * Stale-handle trade-off: cached lookups do not call `UniFile.exists()` (which is a
     * SAF Binder IPC on `TreeDocumentFile`). External deletions are handled on read/delete
     * failure paths by evicting the stale entry only when `!file.exists()`.
     */
    private class DownloadDirIndex(private val gid: Long) {
        private sealed class PendingMutation {
            class Put(val entry: IndexedFile) : PendingMutation()
            class Remove(val expected: UniFile?) : PendingMutation()
        }

        private val buildLock = Any()
        private val stateLock = Any()
        private var dirGeneration = 0L
        private var pendingDir: UniFile? = null
        private val pendingMutations = HashMap<Int, PendingMutation>()

        @Volatile
        private var snapshot: DirIndexSnapshot? = null

        fun invalidate() {
            synchronized(stateLock) {
                dirGeneration++
                snapshot = null
                pendingDir = null
                pendingMutations.clear()
            }
            LocalGalleryPreviews.invalidate(gid)
        }

        fun find(dir: UniFile, index: Int): IndexedFile? {
            val current = getOrBuild(dir)
            if (current != null) {
                return current.files[index]
            }
            val file = findImageFile(dir, index) ?: return null
            val ext = FileUtils.getExtensionFromFilename(extractFilename(file))
            return IndexedFile(file, ext, ext?.let { extensionRank(".$it") } ?: Int.MAX_VALUE)
        }

        fun put(dir: UniFile, index: Int, file: UniFile, extensionWithDot: String) {
            val rank = extensionRank(extensionWithDot)
            if (rank < 0) return
            val entry = IndexedFile(file, extensionWithDot.substring(1), rank)
            synchronized(stateLock) {
                val current = snapshot
                if (current != null) {
                    if (current.dir === dir) {
                        current.files[index] = entry
                    }
                } else if (pendingDir == null || pendingDir === dir) {
                    pendingDir = dir
                    pendingMutations[index] = PendingMutation.Put(entry)
                }
            }
            LocalGalleryPreviews.invalidate(gid)
        }

        fun remove(dir: UniFile, index: Int, expected: UniFile? = null) {
            synchronized(stateLock) {
                val current = snapshot
                if (current != null) {
                    if (current.dir === dir) {
                        val existing = current.files[index]
                        if (existing != null && (expected == null || existing.file === expected)) {
                            current.files.remove(index, existing)
                        }
                    }
                } else if (pendingDir == null || pendingDir === dir) {
                    pendingDir = dir
                    val existingPending = pendingMutations[index]
                    if (existingPending is PendingMutation.Put) {
                        if (expected == null || existingPending.entry.file === expected) {
                            pendingMutations[index] = PendingMutation.Remove(expected)
                        }
                    } else {
                        pendingMutations[index] = PendingMutation.Remove(expected)
                    }
                }
            }
            LocalGalleryPreviews.invalidate(gid)
        }

        private fun getOrBuild(dir: UniFile): DirIndexSnapshot? {
            snapshot?.let { current ->
                if (current.dir === dir) return current
            }
            return synchronized(buildLock) {
                snapshot?.let { current ->
                    if (current.dir === dir) return@synchronized current
                }
                val gen = synchronized(stateLock) {
                    if (pendingDir !== dir) {
                        pendingDir = dir
                        pendingMutations.clear()
                    }
                    dirGeneration
                }
                val listed = dir.listFiles() ?: return@synchronized null
                val map = ConcurrentHashMap<Int, IndexedFile>(listed.size)
                for (file in listed) {
                    val parsed = parseIndexedFile(file) ?: continue
                    val existing = map[parsed.index]
                    if (existing == null || parsed.entry.rank < existing.rank) {
                        map[parsed.index] = parsed.entry
                    }
                }
                val built = DirIndexSnapshot(dir, map)
                synchronized(stateLock) {
                    if (dirGeneration == gen) {
                        if (pendingDir === dir) {
                            for ((index, mutation) in pendingMutations) {
                                when (mutation) {
                                    is PendingMutation.Put -> map[index] = mutation.entry

                                    is PendingMutation.Remove -> {
                                        val existing = map[index]
                                        if (existing != null && (mutation.expected == null || existing.file === mutation.expected || existing.file.uri == mutation.expected.uri)) {
                                            map.remove(index, existing)
                                        }
                                    }
                                }
                            }
                            pendingMutations.clear()
                            pendingDir = null
                        }
                        snapshot = built
                    }
                }
                built
            }
        }
    }

    companion object {
        internal val COMPAT_IMAGE_EXTENSIONS = SUPPORT_IMAGE_EXTENSIONS + ".jpeg"
        private val GIF_IMAGE_EXTENSION = SUPPORT_IMAGE_EXTENSIONS[2]

        /**
         * @param extension with dot
         */
        private fun fixExtension(extension: String): String = extension.takeIf { SUPPORT_IMAGE_EXTENSIONS.contains(it) }
            ?: SUPPORT_IMAGE_EXTENSIONS[0]

        private fun extractFilename(file: UniFile): String? {
            val path = file.uri.path ?: return file.name
            val slash = path.lastIndexOf('/')
            return if (slash >= 0 && slash < path.length - 1) path.substring(slash + 1) else file.name
        }

        private fun extensionRank(extensionWithDot: String): Int {
            val exact = COMPAT_IMAGE_EXTENSIONS.indexOf(extensionWithDot)
            if (exact >= 0) return exact * 2
            val lower = COMPAT_IMAGE_EXTENSIONS.indexOf(extensionWithDot.lowercase(Locale.US))
            return if (lower >= 0) lower * 2 + 1 else -1
        }

        internal fun parsePageIndex(filename: String): Pair<Int, Int>? {
            val dot = filename.indexOf('.')
            if (dot < 8) return null
            if (dot > 8 && filename[0] == '0') return null
            var pageNumber = 0L
            for (i in 0 until dot) {
                val c = filename[i]
                if (c !in '0'..'9') return null
                pageNumber = pageNumber * 10L + (c - '0')
                if (pageNumber > Int.MAX_VALUE) return null
            }
            if (pageNumber <= 0L) return null
            val rank = extensionRank(filename.substring(dot))
            if (rank < 0) return null
            return (pageNumber - 1L).toInt() to rank
        }

        private fun parseIndexedFile(file: UniFile): ParsedIndexedFile? {
            val filename = extractFilename(file) ?: return null
            val (index, rank) = parsePageIndex(filename) ?: return null
            val dot = filename.indexOf('.')
            return ParsedIndexedFile(
                index = index,
                entry = IndexedFile(file, filename.substring(dot + 1), rank),
            )
        }

        fun findImageFile(dir: UniFile, index: Int): UniFile? = COMPAT_IMAGE_EXTENSIONS.firstNotNullOfOrNull { dir.findFile(perFilename(index, it)) }

        /**
         * @param extension with dot
         */
        fun perFilename(index: Int, extension: String?): String = String.format(Locale.US, "%08d%s", index + 1, extension)

        fun getGalleryDownloadDir(gid: Long): UniFile? {
            val dir = Settings.downloadLocation ?: return null
            val dirname = DownloadManager.getDownloadDirname(gid) ?: return null
            return dir.subFile(dirname)
        }

        private fun perDownloadDir(gid: Long, dirname: String): UniFile? {
            DownloadManager.putDownloadDirname(gid, dirname)
            return getGalleryDownloadDir(gid)?.takeIf { it.ensureDir() }
        }

        fun perSafeDownloadDir(gid: Long, dirname: String): UniFile? = perDownloadDir(gid, dirname) ?: perDownloadDir(gid, dirname.cleanAsDirname())
    }
}

internal class FileHashMismatchException(message: String) : IOException(message)
