package com.hippo.ehviewer.spider

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import coil3.BitmapImage
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.size.SizeResolver
import coil3.toBitmap
import com.hippo.ehviewer.EhApplication.Companion.imageCache
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.adblock.AdBlockManager
import com.hippo.ehviewer.debug.DevDiagnostics
import com.hippo.ehviewer.client.EhEngine
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.client.data.GalleryPreview
import com.hippo.ehviewer.client.getImageKey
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class AdBlockEvent(
    val gid: Long,
    val pageIndex: Int,
    val isBlocked: Boolean = true,
)

object ThumbnailAdScanner {
    private val _adBlockEvents = MutableSharedFlow<AdBlockEvent>(extraBufferCapacity = 64)
    val adBlockEvents = _adBlockEvents.asSharedFlow()

    fun notifyAdBlocked(gid: Long, pageIndex: Int, isBlocked: Boolean = true) {
        _adBlockEvents.tryEmit(AdBlockEvent(gid, pageIndex, isBlocked))
    }

    private const val TAIL_SCAN_CONCURRENCY = 4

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
        val initialState = AdPageStateStore.loadSnapshot(gid)
        val effectiveBypassed = initialState.bypassedPages + bypassPages
        val targetIndices = tailScanIndices(
            totalPages = totalPages,
            blockedPages = initialState.blockedPages,
            bypassedPages = effectiveBypassed,
        )
        Log.d("AdBlockDebug", "scanGalleryPreviews: gid=$gid, targetIndices=$targetIndices, totalPages=$totalPages")
        if (targetIndices.isEmpty()) return@withContext

        val previewMap = ensurePreviewsForIndices(
            gid = gid,
            token = token,
            targetIndices = targetIndices,
            initialPreviewPerPage = previewPerPage,
        )

        scanTailPreviews(
            context = context,
            gid = gid,
            token = token,
            totalPages = totalPages,
            targetIndices = targetIndices,
            initialBlocked = initialState.blockedPages,
            initialBypassed = effectiveBypassed,
            previewMap = previewMap,
            bypassPages = bypassPages,
        )

        deepCheckPrecedingCandidates(
            context = context,
            gid = gid,
            token = token,
            totalPages = totalPages,
            initialPreviewPerPage = previewPerPage,
            previewMap = previewMap,
            bypassPages = bypassPages,
        )
    }

    private suspend fun ensurePreviewsForIndices(
        gid: Long,
        token: String,
        targetIndices: List<Int>,
        initialPreviewPerPage: Int,
        existingPreviews: MutableMap<Int, GalleryPreview>? = null,
    ): MutableMap<Int, GalleryPreview> {
        val previewMap = existingPreviews ?: if (token.isNotEmpty()) {
            loadReaderPreviewCache(gid, token)?.toMutableMap() ?: mutableMapOf()
        } else {
            mutableMapOf()
        }
        if (token.isEmpty() || targetIndices.isEmpty()) return previewMap

        val missingIndices = targetIndices.filter { it !in previewMap }
        if (missingIndices.isEmpty()) return previewMap

        var ppp = inferInitialPreviewPerPage(initialPreviewPerPage, previewMap)
        val neededPreviewPages = missingIndices.map { it / ppp }.distinct().toMutableList()
        val fetchedPreviewPages = hashSetOf<Int>()
        var i = 0
        while (i < neededPreviewPages.size) {
            val previewPage = neededPreviewPages[i++]
            if (!fetchedPreviewPages.add(previewPage)) continue
            runSuspendCatching {
                val (previewSet, totalPreviewPages) = EhEngine.getPreviewSet(
                    EhUrl.getGalleryDetailUrl(gid, token, previewPage, false),
                )
                for (j in 0 until previewSet.size()) {
                    val preview = previewSet.getGalleryPreview(gid, j)
                    previewMap[preview.position] = preview
                }
                val actualSize = previewSet.size()
                if (shouldUpdatePreviewPerPage(previewPage, totalPreviewPages, actualSize, ppp)) {
                    ppp = actualSize
                    val remainingMissing = targetIndices.filter { it !in previewMap }
                    for (page in remainingMissing.map { it / ppp }.distinct()) {
                        if (page !in fetchedPreviewPages && page !in neededPreviewPages) {
                            neededPreviewPages.add(page)
                        }
                    }
                }
            }.onFailure { it.printStackTrace() }
        }
        saveReaderPreviewCache(gid, token, previewMap)
        return previewMap
    }

    private suspend fun scanTailPreviews(
        context: Context,
        gid: Long,
        token: String,
        totalPages: Int,
        targetIndices: List<Int>,
        initialBlocked: Set<Int>,
        initialBypassed: Set<Int>,
        previewMap: Map<Int, GalleryPreview>,
        bypassPages: Set<Int>,
    ) {
        val candidates = targetIndices.mapNotNull { index ->
            if (index in initialBypassed || index in initialBlocked) return@mapNotNull null
            val preview = previewMap[index]
            if (preview == null) {
                Log.d("AdBlockDebug", "scanGalleryPreviews: preview is null for page $index")
                return@mapNotNull null
            }
            index to preview
        }
        if (candidates.isEmpty()) return

        val earliestHit = AtomicInteger(Int.MAX_VALUE)
        val semaphore = Semaphore(TAIL_SCAN_CONCURRENCY)
        val jobs = ArrayList<Pair<Int, Job>>(candidates.size)

        coroutineScope {
            for ((index, preview) in candidates) {
                val job = launch(start = CoroutineStart.LAZY) {
                    if (index >= earliestHit.get()) return@launch
                    semaphore.withPermit {
                        if (index >= earliestHit.get()) return@withPermit
                        val isAd = runSuspendCatching {
                            scanPreview(context, preview, gid)
                        }.onFailure {
                            Log.e("AdBlockDebug", "scanPreview failed for page $index", it)
                        }.getOrDefault(false)

                        Log.d("AdBlockDebug", "scanGalleryPreviews: page $index isAd=$isAd")
                        if (isAd && index !in (AdPageStateStore.loadBypassedPages(gid) + bypassPages)) {
                            val prev = earliestHit.getAndAccumulate(index, ::minOf)
                            if (index < prev) {
                                // Cancel strictly later pages, while letting earlier pages finish
                                // so blocking always starts from the earliest ad page.
                                for ((otherIndex, otherJob) in jobs) {
                                    if (otherIndex > index) {
                                        otherJob.cancel()
                                    }
                                }
                            }
                        }
                    }
                }
                jobs.add(index to job)
            }
            for ((_, job) in jobs) {
                job.start()
            }
        }

        val hitIndex = earliestHit.get()
        if (hitIndex != Int.MAX_VALUE && hitIndex !in (AdPageStateStore.loadBypassedPages(gid) + bypassPages)) {
            blockTailAdsFrom(
                gid = gid,
                token = token,
                totalPages = totalPages,
                startAdIndex = hitIndex,
                bypassPages = bypassPages,
            )
            Log.d("AdBlockDebug", "scanGalleryPreviews: ad detected for page $hitIndex, blocked tail and skipped remaining scans")
        }
    }

    private suspend fun deepCheckPrecedingCandidates(
        context: Context,
        gid: Long,
        token: String,
        totalPages: Int,
        initialPreviewPerPage: Int,
        previewMap: MutableMap<Int, GalleryPreview>,
        bypassPages: Set<Int>,
    ) {
        if (token.isEmpty()) return
        val postScanState = AdPageStateStore.loadSnapshot(gid)
        val blockedNow = postScanState.blockedPages.toMutableSet()
        val bypassedNow = postScanState.bypassedPages + bypassPages
        if (blockedNow.isEmpty()) return

        val tailStart = tailScanStartIndex(totalPages)
        val minBlocked = blockedNow.filter { it >= tailStart }.minOrNull() ?: return
        if (minBlocked <= 1) return

        val candidates = ((minBlocked - 2).coerceAtLeast(1) until minBlocked)
            .filter { it !in blockedNow && it !in bypassedNow }
            .reversed()
        if (candidates.isEmpty()) return

        ensurePreviewsForIndices(
            gid = gid,
            token = token,
            targetIndices = candidates,
            initialPreviewPerPage = initialPreviewPerPage,
            existingPreviews = previewMap,
        )
        for (candIndex in candidates) {
            currentCoroutineContext().ensureActive()
            val preview = previewMap[candIndex] ?: continue
            val isFullAd = verifyWithFullImage(context, gid, token, preview)
            if (candIndex in (AdPageStateStore.loadBypassedPages(gid) + bypassPages)) continue
            if (!isFullAd) break

            val blocked = blockTailAdsFrom(
                gid = gid,
                token = token,
                totalPages = totalPages,
                startAdIndex = candIndex,
                bypassPages = bypassPages,
            )
            if (blocked.isNotEmpty()) {
                Log.d("AdBlockDebug", "verifyWithFullImage: candidate page $candIndex confirmed as ad!")
                blockedNow.addAll(blocked)
            }
        }
    }

    suspend fun scanLoadedTailPreviews(
        context: Context,
        gid: Long,
        token: String,
        totalPages: Int,
        previews: List<GalleryPreview>,
    ): List<Int> = withContext(Dispatchers.IO) {
        if (!Settings.stripExtraneousAds || totalPages <= 0) return@withContext emptyList()
        val state = AdPageStateStore.loadSnapshot(gid)
        val tailStart = tailScanStartIndex(totalPages)
        val candidates = previews.filter {
            it.position >= tailStart &&
                it.position !in state.blockedPages &&
                it.position !in state.bypassedPages
        }.sortedBy { it.position }
        for (preview in candidates) {
            currentCoroutineContext().ensureActive()
            val isAd = runSuspendCatching {
                scanPreview(context, preview, gid)
            }.getOrDefault(false)
            if (isAd && preview.position !in AdPageStateStore.loadBypassedPages(gid)) {
                return@withContext blockTailAdsFrom(
                    gid = gid,
                    token = token,
                    totalPages = totalPages,
                    startAdIndex = preview.position,
                )
            }
        }
        emptyList()
    }

    internal fun inferInitialPreviewPerPage(
        previewPerPage: Int,
        cachedPreviews: Map<Int, GalleryPreview>,
    ): Int {
        val fallback = previewPerPage.takeIf { it > 0 } ?: 40
        if (cachedPreviews.isEmpty()) return fallback
        val page0Max = cachedPreviews.keys.filter { it < 50 }.maxOrNull()
        return if (page0Max != null && page0Max in 19..20) 20 else fallback
    }

    internal fun shouldUpdatePreviewPerPage(
        previewPage: Int,
        totalPreviewPages: Int,
        actualSize: Int,
        currentPpp: Int,
    ): Boolean {
        if (actualSize <= 0 || actualSize == currentPpp) return false
        // The final preview page may be partially filled and does not reflect items per full page.
        return totalPreviewPages <= 0 || previewPage < totalPreviewPages - 1
    }

    internal fun tailScanStartIndex(totalPages: Int): Int {
        if (totalPages <= 1) return totalPages
        return maxOf(1, maxOf(totalPages / 2, totalPages - 10))
    }

    internal fun tailScanIndices(
        totalPages: Int,
        blockedPages: Set<Int>,
        bypassedPages: Set<Int>,
    ): List<Int> {
        val startIndex = tailScanStartIndex(totalPages)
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
        val endRange = if (startAdIndex >= tailScanStartIndex(totalPages)) {
            startAdIndex until totalPages
        } else {
            startAdIndex..startAdIndex
        }
        return endRange.filter { it !in bypassedPages }
    }

    internal suspend fun blockTailAdsFrom(
        gid: Long,
        token: String,
        totalPages: Int,
        startAdIndex: Int,
        bypassPages: Set<Int> = emptySet(),
    ): List<Int> = withContext(Dispatchers.IO) {
        val pages = tailPagesToBlockFrom(
            startAdIndex = startAdIndex,
            totalPages = totalPages,
            bypassedPages = bypassPages,
        )
        val newlyBlocked = AdPageStateStore.persistBlockedPages(
            gid = gid,
            token = token,
            totalPages = totalPages,
            pages = pages,
        )
        for (page in newlyBlocked) {
            _adBlockEvents.tryEmit(AdBlockEvent(gid, page, true))
        }
        newlyBlocked
    }

    internal fun canClip(preview: GalleryPreview, bitmapWidth: Int, bitmapHeight: Int): Boolean = preview.hasClipAspect() &&
        preview.offsetX >= 0 && preview.offsetY >= 0 &&
        preview.clipWidth <= bitmapWidth && preview.offsetX <= bitmapWidth - preview.clipWidth &&
        preview.clipHeight <= bitmapHeight && preview.offsetY <= bitmapHeight - preview.clipHeight

    suspend fun scanPreview(context: Context, preview: GalleryPreview, gid: Long = -1L): Boolean = withContext(Dispatchers.IO) {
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
        var convertedBitmap: Bitmap? = null
        val originalBitmap = (image as? BitmapImageWithExtraInfo)?.image?.bitmap
            ?: (image as? BitmapImage)?.bitmap
            ?: runCatching { image.toBitmap() }.getOrNull()?.also { convertedBitmap = it }
            ?: run {
                Log.d("AdBlockDebug", "scanPreview: failed to extract bitmap from image $image")
                return@withContext false
            }

        if (originalBitmap.isRecycled) {
            convertedBitmap?.takeIf { !it.isRecycled }?.recycle()
            return@withContext false
        }

        val canClip = canClip(preview, originalBitmap.width, originalBitmap.height)
        // Never classify an entire sprite when the requested slice is invalid.
        if (preview.hasClipAspect() && !canClip) {
            convertedBitmap?.takeIf { !it.isRecycled }?.recycle()
            return@withContext false
        }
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
            classifyBitmapAsAd(
                bitmap = targetBitmap,
                debugLabel = "scanPreview page ${preview.position}: size=${targetBitmap.width}x${targetBitmap.height}, canClip=$canClip",
                gid = gid,
                pageIndex = preview.position,
                stage = "thumb",
            )
        } finally {
            if (targetBitmap !== originalBitmap && !targetBitmap.isRecycled) {
                targetBitmap.recycle()
            }
            convertedBitmap?.takeIf { !it.isRecycled }?.recycle()
        }
    }

    private fun classifyBitmapAsAd(
        bitmap: Bitmap,
        debugLabel: String,
        gid: Long = -1L,
        pageIndex: Int = -1,
        stage: String = "thumb",
    ): Boolean {
        val diagEnabled = DevDiagnostics.isEnabled()
        var hashNs = 0L
        var qrNs = 0L
        var hash = if (!AdBlockManager.isEmpty()) {
            if (diagEnabled) {
                val t0 = System.nanoTime()
                val h = getDHash(bitmap)
                hashNs += System.nanoTime() - t0
                h
            } else {
                getDHash(bitmap)
            }
        } else {
            0L
        }
        val isHashBlocked = hash != 0L && AdBlockManager.isBlocked(hash)
        val hasQr = if (isHashBlocked) {
            false
        } else if (diagEnabled) {
            val t0 = System.nanoTime()
            val q = hasQrCode(bitmap)
            qrNs += System.nanoTime() - t0
            q
        } else {
            hasQrCode(bitmap)
        }
        if (hasQr && hash == 0L) {
            if (diagEnabled) {
                val t0 = System.nanoTime()
                hash = getDHash(bitmap)
                hashNs += System.nanoTime() - t0
            } else {
                hash = getDHash(bitmap)
            }
        }
        if (diagEnabled) {
            val outcome = when {
                isHashBlocked -> DevDiagnostics.AdOutcome.DHASH
                hasQr -> DevDiagnostics.AdOutcome.QR
                else -> DevDiagnostics.AdOutcome.CLEAN
            }
            DevDiagnostics.recordAdScan(
                gid = gid,
                pageIndex = pageIndex,
                stage = stage,
                qrMs = qrNs / 1_000_000f,
                hashMs = hashNs / 1_000_000f,
                dHash = hash,
                outcome = outcome,
                width = bitmap.width,
                height = bitmap.height,
            )
        }
        Log.d("AdBlockDebug", "$debugLabel, hash=$hash, isHashBlocked=$isHashBlocked, hasQr=$hasQr")
        if (isHashBlocked) return true
        if (hasQr) {
            if (hash != 0L) {
                AdBlockManager.addHash(hash)
            }
            return true
        }
        return false
    }

    private suspend fun classifyFullImageData(
        context: Context,
        data: Any,
        debugLabel: String,
        gid: Long = -1L,
        pageIndex: Int = -1,
        stage: String = "verify",
    ): Boolean? {
        val request = ImageRequest.Builder(context)
            .data(data)
            .allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .diskCachePolicy(CachePolicy.DISABLED)
            .size(SizeResolver.ORIGINAL)
            .build()
        val result = context.imageLoader.execute(request)
        val image = result.image ?: return null
        val bitmap = (image as? BitmapImageWithExtraInfo)?.image?.bitmap
            ?: (image as? BitmapImage)?.bitmap
            ?: runCatching { image.toBitmap() }.getOrNull()
            ?: return null

        return try {
            if (bitmap.isRecycled) return null
            classifyBitmapAsAd(bitmap, debugLabel, gid = gid, pageIndex = pageIndex, stage = stage)
        } finally {
            // Both memory and disk cache are disabled on this request, so we exclusively own the decoded bitmap.
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    private suspend fun verifyWithFullImage(
        context: Context,
        gid: Long,
        token: String,
        preview: GalleryPreview,
    ): Boolean = withContext(Dispatchers.IO) {
        // Read-only check against SpiderDen's local image cache / download dir first (zero network).
        runSuspendCatching {
            imageCache.openSnapshot(getImageKey(gid, preview.position))?.use { snapshot ->
                classifyFullImageData(
                    context = context,
                    data = snapshot.data.toFile(),
                    debugLabel = "verifyWithFullImage(cache) page ${preview.position}",
                    gid = gid,
                    pageIndex = preview.position,
                    stage = "v_cache",
                )
            }
        }.getOrNull()?.let { return@withContext it }

        runSuspendCatching {
            SpiderDen.getGalleryDownloadDir(gid)
                ?.takeIf { it.isDirectory }
                ?.let { SpiderDen.findImageFile(it, preview.position) }
                ?.let { file ->
                    classifyFullImageData(
                        context = context,
                        data = file.uri,
                        debugLabel = "verifyWithFullImage(download) page ${preview.position}",
                        gid = gid,
                        pageIndex = preview.position,
                        stage = "v_dl",
                    )
                }
        }.getOrNull()?.let { return@withContext it }

        val pageUrl = preview.pageUrl?.takeIf { it.isNotBlank() } ?: return@withContext false
        val pageResult = runSuspendCatching {
            EhEngine.getGalleryPage(pageUrl, gid, token)
        }.getOrNull() ?: return@withContext false
        val targetUrl = pageResult.imageUrl.takeIf { it.isNotBlank() } ?: return@withContext false

        classifyFullImageData(
            context = context,
            data = targetUrl,
            debugLabel = "verifyWithFullImage page ${preview.position}",
            gid = gid,
            pageIndex = preview.position,
            stage = "v_net",
        ) ?: false
    }
}
