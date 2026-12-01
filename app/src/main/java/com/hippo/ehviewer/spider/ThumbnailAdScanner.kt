package com.hippo.ehviewer.spider

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import coil3.BitmapImage
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.size.SizeResolver
import coil3.toBitmap
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.adblock.AdBlockManager
import com.hippo.ehviewer.client.EhEngine
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.client.data.GalleryPreview
import com.hippo.ehviewer.coil.BitmapImageWithExtraInfo
import com.hippo.ehviewer.coil.loadReaderPreviewCache
import com.hippo.ehviewer.coil.saveReaderPreviewCache
import com.hippo.ehviewer.jni.getDHash
import com.hippo.ehviewer.jni.hasQrCode
import com.hippo.util.runSuspendCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

data class AdBlockEvent(
    val gid: Long,
    val pageIndex: Int,
    val isBlocked: Boolean = true,
)

object ThumbnailAdScanner {
    private val _adBlockEvents = MutableSharedFlow<AdBlockEvent>(extraBufferCapacity = 64)
    val adBlockEvents = _adBlockEvents.asSharedFlow()

    fun notifyAdBlocked(gid: Long, pageIndex: Int, isBlocked: Boolean = true, token: String? = null) {
        _adBlockEvents.tryEmit(AdBlockEvent(gid, pageIndex, isBlocked))
        if (!token.isNullOrEmpty()) {
            CoroutineScope(Dispatchers.IO).launch {
                loadReaderPreviewCache(gid, token)?.let { cache ->
                    cache[pageIndex]?.let { p ->
                        if (p.isAdBlocked != isBlocked) {
                            p.isAdBlocked = isBlocked
                            saveReaderPreviewCache(gid, token, cache)
                        }
                    }
                }
            }
        }
    }

    private val activeScans = ConcurrentHashMap<Long, Job>()

    fun launchScan(
        context: Context,
        gid: Long,
        token: String,
        totalPages: Int,
        previewPerPage: Int = 40,
        bypassPages: Set<Int> = emptySet(),
    ): Job {
        val appContext = context.applicationContext
        return launchScan(gid) {
            scanGalleryPreviews(
                appContext,
                gid,
                token,
                totalPages,
                previewPerPage,
                bypassPages,
            )
        }
    }

    @Synchronized
    internal fun launchScan(gid: Long, scan: suspend () -> Unit): Job {
        val existing = activeScans[gid]
        val job = if (existing?.isActive == true) {
            existing
        } else {
            // Register before starting, and let a completing job remove only itself.
            CoroutineScope(Dispatchers.IO).launch(start = CoroutineStart.LAZY) { scan() }.also { job ->
                activeScans[gid] = job
                job.invokeOnCompletion { activeScans.remove(gid, job) }
                job.start()
            }
        }
        // Each caller owns only its wait, not the shared scan. Releasing a temporary
        // SpiderQueen must not cancel work still needed by detail/preview scenes.
        return CoroutineScope(Dispatchers.IO).launch(start = CoroutineStart.UNDISPATCHED) { job.join() }
    }

    suspend fun scanGalleryPreviews(
        context: Context,
        gid: Long,
        token: String,
        totalPages: Int,
        previewPerPage: Int = 40,
        bypassPages: Set<Int> = emptySet(),
    ) = withContext(Dispatchers.IO) {
        if (!Settings.stripExtraneousAds || totalPages <= 0) return@withContext
        val cachedSpiderInfo = readFromCache(gid)
        val alreadyBlocked = cachedSpiderInfo?.blockedAdPagesSnapshot().orEmpty()
        val bypassedAtStart = cachedSpiderInfo?.bypassedAdPagesSnapshot().orEmpty()
        fun isBypassed(index: Int): Boolean = index in bypassPages ||
            readFromCache(gid)?.isBypassedAdPage(index) == true
        val targetIndices = tailScanIndices(
            totalPages = totalPages,
            blockedPages = alreadyBlocked,
            bypassedPages = bypassedAtStart + bypassPages,
        )
        Log.d("AdBlockDebug", "scanGalleryPreviews: gid=$gid, targetIndices=$targetIndices, totalPages=$totalPages")
        if (targetIndices.isEmpty()) return@withContext

        val cachedPreviews = if (token.isNotEmpty()) loadReaderPreviewCache(gid, token) else null
        val previewMap = cachedPreviews?.toMutableMap() ?: mutableMapOf()

        val missingIndices = targetIndices.filter { it !in previewMap }
        if (missingIndices.isNotEmpty() && token.isNotEmpty()) {
            var ppp = previewPerPage.takeIf { it > 0 } ?: 40
            if (previewMap.isNotEmpty()) {
                val page0Max = previewMap.keys.filter { it < 50 }.maxOrNull()
                if (page0Max != null && page0Max in 19..20) {
                    ppp = 20
                }
            }
            val neededPreviewPages = missingIndices.map { it / ppp }.distinct().toMutableList()
            var i = 0
            while (i < neededPreviewPages.size) {
                val previewPage = neededPreviewPages[i++]
                runSuspendCatching {
                    val previewSet = EhEngine.getPreviewSet(
                        EhUrl.getGalleryDetailUrl(gid, token, previewPage, false),
                    ).first
                    val actualSize = previewSet.size()
                    if (actualSize > 0 && actualSize != ppp) {
                        ppp = actualSize
                        val remainingMissing = targetIndices.filter { it !in previewMap }
                        val newNeeded = remainingMissing.map { it / ppp }.distinct().filter { it !in neededPreviewPages }
                        neededPreviewPages.addAll(newNeeded)
                    }
                    for (j in 0 until previewSet.size()) {
                        val p = previewSet.getGalleryPreview(gid, j)
                        previewMap[p.position] = p
                    }
                }.onFailure { it.printStackTrace() }
            }
            saveReaderPreviewCache(gid, token, previewMap)
        }

        for (index in targetIndices) {
            currentCoroutineContext().ensureActive()
            val currentInfo = readFromCache(gid)
            if (index in bypassPages || currentInfo?.isBypassedAdPage(index) == true) continue
            val blockedPages = currentInfo?.blockedAdPagesSnapshot().orEmpty()
            if (index in blockedPages) continue
            val preview = previewMap[index]
            if (preview == null) {
                Log.d("AdBlockDebug", "scanGalleryPreviews: preview is null for page $index")
                continue
            }
            val isAd = runSuspendCatching {
                scanPreview(context, preview)
            }.onFailure {
                Log.e("AdBlockDebug", "scanPreview failed for page $index", it)
            }.getOrDefault(false)

            Log.d("AdBlockDebug", "scanGalleryPreviews: page $index isAd=$isAd")
            if (isAd && !isBypassed(index)) {
                blockTailAdsFrom(
                    gid = gid,
                    token = token,
                    totalPages = totalPages,
                    startAdIndex = index,
                    previewMap = previewMap,
                    bypassPages = bypassPages,
                )
                Log.d("AdBlockDebug", "scanGalleryPreviews: ad detected for page $index, blocked tail and skipped remaining scans")
                break
            }
        }

        // Deep check candidates preceding tail ad clusters
        val blockedNow = (readFromCache(gid)?.blockedAdPagesSnapshot() ?: emptySet()).toMutableSet()
        if (blockedNow.isNotEmpty() && token.isNotEmpty()) {
            val minBlocked = blockedNow.filter { it >= maxOf(0, totalPages - 10) }.minOrNull()
            if (minBlocked != null && minBlocked > 0) {
                val candidates = ((minBlocked - 2).coerceAtLeast(0) until minBlocked)
                    .filter { it !in blockedNow && !isBypassed(it) }
                    .reversed()
                for (candIndex in candidates) {
                    currentCoroutineContext().ensureActive()
                    if (isBypassed(candIndex)) continue
                    val p = previewMap[candIndex] ?: continue
                    val isFullAd = verifyWithFullImage(context, gid, token, p)
                    if (isBypassed(candIndex)) continue
                    if (isFullAd) {
                        val blocked = blockTailAdsFrom(
                            gid = gid,
                            token = token,
                            totalPages = totalPages,
                            startAdIndex = candIndex,
                            previewMap = previewMap,
                            bypassPages = bypassPages,
                        )
                        if (blocked.isNotEmpty()) {
                            Log.d("AdBlockDebug", "verifyWithFullImage: candidate page $candIndex confirmed as ad!")
                            blockedNow.addAll(blocked)
                        }
                    } else {
                        break
                    }
                }
            }
        }
    }

    internal fun tailScanIndices(
        totalPages: Int,
        blockedPages: Set<Int>,
        bypassedPages: Set<Int>,
    ): List<Int> {
        val startIndex = maxOf(0, totalPages - 10)
        return (startIndex until totalPages).filter {
            it !in blockedPages && it !in bypassedPages
        }
    }

    internal fun tailPagesToBlockFrom(
        startAdIndex: Int,
        totalPages: Int,
        bypassedPages: Set<Int>,
    ): List<Int> {
        if (startAdIndex < 0 || startAdIndex >= totalPages) return emptyList()
        val endRange = if (startAdIndex >= maxOf(0, totalPages - 10)) {
            startAdIndex until totalPages
        } else {
            startAdIndex..startAdIndex
        }
        return endRange.filter { it !in bypassedPages }
    }

    internal suspend fun markReaderPreviewCacheBlocked(
        gid: Long,
        token: String,
        pages: Collection<Int>,
    ) = withContext(Dispatchers.IO) {
        if (token.isEmpty() || pages.isEmpty()) return@withContext
        val cache = loadReaderPreviewCache(gid, token)?.toMutableMap() ?: return@withContext
        var changed = false
        for (page in pages) {
            cache[page]?.let { preview ->
                if (!preview.isAdBlocked) {
                    preview.isAdBlocked = true
                    changed = true
                }
            }
        }
        if (changed) {
            saveReaderPreviewCache(gid, token, cache)
        }
    }

    internal suspend fun blockTailAdsFrom(
        gid: Long,
        token: String,
        totalPages: Int,
        startAdIndex: Int,
        previewMap: MutableMap<Int, GalleryPreview>? = null,
        bypassPages: Set<Int> = emptySet(),
    ): List<Int> = withContext(Dispatchers.IO) {
        val info = readFromCache(gid) ?: SpiderInfo(gid, token, totalPages).apply {
            hasAds = true
        }
        val effectivePreviews = previewMap
            ?: if (token.isNotEmpty()) loadReaderPreviewCache(gid, token)?.toMutableMap() else null
        val pages = tailPagesToBlockFrom(
            startAdIndex = startAdIndex,
            totalPages = totalPages,
            bypassedPages = bypassPages,
        )
        val blockedNow = mutableListOf<Int>()
        var infoChanged = false
        var previewChanged = false
        for (page in pages) {
            if (info.isBypassedAdPage(page)) continue
            val added = info.addBlockedAdPage(page)
            if (added) infoChanged = true
            val preview = effectivePreviews?.get(page)
            val previewMarked = preview != null && !preview.isAdBlocked
            if (previewMarked) {
                preview.isAdBlocked = true
                previewChanged = true
            }
            if (added || previewMarked) {
                blockedNow.add(page)
            }
        }
        if (infoChanged) {
            info.saveToCache()
        }
        if (previewChanged && effectivePreviews != null && token.isNotEmpty()) {
            saveReaderPreviewCache(gid, token, effectivePreviews)
        }
        for (page in blockedNow) {
            _adBlockEvents.tryEmit(AdBlockEvent(gid, page, true))
        }
        blockedNow
    }

    internal fun canClip(preview: GalleryPreview, bitmapWidth: Int, bitmapHeight: Int): Boolean = preview.hasClipAspect() &&
        preview.offsetX >= 0 && preview.offsetY >= 0 &&
        preview.clipWidth <= bitmapWidth && preview.offsetX <= bitmapWidth - preview.clipWidth &&
        preview.clipHeight <= bitmapHeight && preview.offsetY <= bitmapHeight - preview.clipHeight

    suspend fun scanPreview(context: Context, preview: GalleryPreview): Boolean = withContext(Dispatchers.IO) {
        val url = preview.imageUrl?.takeIf { it.isNotBlank() } ?: run {
            Log.d("AdBlockDebug", "scanPreview: preview ${preview.position} has no imageUrl")
            return@withContext false
        }
        val request = ImageRequest.Builder(context)
            .data(url)
            .allowHardware(false) // Required for JNI AndroidBitmap_lockPixels
            .size(SizeResolver.ORIGINAL)
            .apply {
                preview.imageKey?.takeIf { it.isNotBlank() }?.let { key ->
                    memoryCacheKey(key)
                    diskCacheKey(key)
                }
            }
            .build()
        val result = context.imageLoader.execute(request)
        val image = result.image ?: run {
            Log.d("AdBlockDebug", "scanPreview: execute returned null image for url=$url")
            return@withContext false
        }
        val originalBitmap = (image as? BitmapImageWithExtraInfo)?.image?.bitmap
            ?: (image as? BitmapImage)?.bitmap
            ?: runCatching { image.toBitmap() }.getOrNull()
            ?: run {
                Log.d("AdBlockDebug", "scanPreview: failed to extract bitmap from image $image")
                return@withContext false
            }

        if (originalBitmap.isRecycled) return@withContext false

        val canClip = canClip(preview, originalBitmap.width, originalBitmap.height)
        // Never classify an entire sprite when the requested slice is invalid.
        if (preview.hasClipAspect() && !canClip) return@withContext false
        val targetBitmap = if (canClip) {
            Bitmap.createBitmap(
                originalBitmap,
                preview.offsetX,
                preview.offsetY,
                preview.clipWidth,
                preview.clipHeight,
            )
        } else {
            originalBitmap
        }

        try {
            val hash = getDHash(targetBitmap)
            val isHashBlocked = hash != 0L && AdBlockManager.isBlocked(hash)
            val hasQr = if (isHashBlocked) false else hasQrCode(targetBitmap)
            Log.d("AdBlockDebug", "scanPreview page ${preview.position}: size=${targetBitmap.width}x${targetBitmap.height}, canClip=$canClip, hash=$hash, isHashBlocked=$isHashBlocked, hasQr=$hasQr")
            if (isHashBlocked) {
                return@withContext true
            }

            if (hasQr) {
                if (hash != 0L) {
                    AdBlockManager.addHash(hash)
                }
                return@withContext true
            }
            false
        } finally {
            if (targetBitmap !== originalBitmap) {
                targetBitmap.recycle()
            }
        }
    }

    private suspend fun verifyWithFullImage(
        context: Context,
        gid: Long,
        token: String,
        preview: GalleryPreview,
    ): Boolean = withContext(Dispatchers.IO) {
        val pageUrl = preview.pageUrl?.takeIf { it.isNotBlank() } ?: return@withContext false
        val pageResult = runCatching {
            EhEngine.getGalleryPage(pageUrl, gid, token)
        }.getOrNull() ?: return@withContext false
        val targetUrl = pageResult.imageUrl.takeIf { it.isNotBlank() } ?: return@withContext false

        val request = ImageRequest.Builder(context)
            .data(targetUrl)
            .allowHardware(false)
            .size(SizeResolver.ORIGINAL)
            .build()
        val result = context.imageLoader.execute(request)
        val image = result.image ?: return@withContext false
        val bitmap = (image as? BitmapImageWithExtraInfo)?.image?.bitmap
            ?: (image as? BitmapImage)?.bitmap
            ?: runCatching { image.toBitmap() }.getOrNull()
            ?: return@withContext false

        if (bitmap.isRecycled) return@withContext false
        val hash = getDHash(bitmap)
        if (hash != 0L && AdBlockManager.isBlocked(hash)) {
            return@withContext true
        }
        val hasQr = hasQrCode(bitmap)
        if (hasQr) {
            if (hash != 0L) {
                AdBlockManager.addHash(hash)
            }
            return@withContext true
        }
        false
    }
}
