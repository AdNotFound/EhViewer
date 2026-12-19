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
import com.hippo.util.runSuspendCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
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
        clearCleanPage(gid, pageIndex)
        _adBlockEvents.tryEmit(AdBlockEvent(gid, pageIndex, isBlocked))
    }

    private const val TAIL_SCAN_CONCURRENCY = 4
    private const val MAX_CLEAN_GALLERIES = 256

    private val activeScans = ConcurrentHashMap<Long, Job>()

    @Synchronized
    fun cancelAllScans() {
        val jobs = activeScans.values.toList()
        activeScans.clear()
        jobs.forEach { it.cancel() }
    }
    private val cleanCacheLock = Any()
    private val scannedCleanPages = object : LinkedHashMap<Long, MutableSet<Int>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, MutableSet<Int>>?): Boolean =
            size > MAX_CLEAN_GALLERIES
    }
    private var cleanCacheVersion = -1L

    private fun refreshCleanCacheVersionLocked() {
        val currentVersion = AdBlockManager.version()
        if (cleanCacheVersion != currentVersion) {
            scannedCleanPages.clear()
            cleanCacheVersion = currentVersion
        }
    }

    private fun getCleanPages(gid: Long): Set<Int> {
        if (gid <= 0L) return emptySet()
        return synchronized(cleanCacheLock) {
            refreshCleanCacheVersionLocked()
            scannedCleanPages[gid]?.toSet() ?: emptySet()
        }
    }

    private fun markPageClean(gid: Long, pageIndex: Int) {
        if (gid <= 0L || pageIndex < 0) return
        synchronized(cleanCacheLock) {
            refreshCleanCacheVersionLocked()
            scannedCleanPages.getOrPut(gid) { HashSet() }.add(pageIndex)
        }
    }

    private fun clearCleanPage(gid: Long, pageIndex: Int) {
        if (gid <= 0L || pageIndex < 0) return
        synchronized(cleanCacheLock) {
            val pages = scannedCleanPages[gid] ?: return
            pages.remove(pageIndex)
            if (pages.isEmpty()) {
                scannedCleanPages.remove(gid)
            }
        }
    }

    private fun clearCleanPages(gid: Long, indices: Collection<Int>) {
        if (gid <= 0L || indices.isEmpty()) return
        synchronized(cleanCacheLock) {
            val pages = scannedCleanPages[gid] ?: return
            pages.removeAll(indices.toSet())
            if (pages.isEmpty()) {
                scannedCleanPages.remove(gid)
            }
        }
    }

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
        val cleanPages = getCleanPages(gid)
        val targetIndices = tailScanIndices(
            totalPages = totalPages,
            blockedPages = initialState.blockedPages,
            bypassedPages = effectiveBypassed,
        ).filter { it !in cleanPages }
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

        val tailStart = tailScanStartIndex(totalPages)
        val earliestCascadeStart = AtomicInteger(Int.MAX_VALUE)
        val detectedHits = HashSet<Int>()
        val hitLock = Any()
        val semaphore = Semaphore(TAIL_SCAN_CONCURRENCY)
        val jobs = ArrayList<Pair<Int, Job>>(candidates.size)

        coroutineScope {
            for ((index, preview) in candidates) {
                val job = launch(start = CoroutineStart.LAZY) {
                    val cascade = earliestCascadeStart.get()
                    if (cascade != Int.MAX_VALUE && index > cascade + 1) return@launch
                    semaphore.withPermit {
                        val activeCascade = earliestCascadeStart.get()
                        if (activeCascade != Int.MAX_VALUE && index > activeCascade + 1) return@withPermit
                        val scanOutcome = runSuspendCatching {
                            scanPreviewOutcome(context, preview, gid = gid)
                        }.onFailure {
                            Log.e("AdBlockDebug", "scanPreview failed for page $index", it)
                        }.getOrNull()
                        val isAd = scanOutcome == true
                        if (scanOutcome == false) {
                            markPageClean(gid, index)
                        }

                        Log.d("AdBlockDebug", "scanGalleryPreviews: page $index isAd=$isAd")
                        if (isAd) {
                            val currentBypassed = AdPageStateStore.loadBypassedPages(gid) + bypassPages
                            if (index !in currentBypassed) {
                                val cascadeStart = synchronized(hitLock) {
                                    detectedHits.add(index)
                                    val prevBlocked = (index - 1) >= tailStart &&
                                        (index - 1) !in currentBypassed &&
                                        ((index - 1) in detectedHits || (index - 1) in initialBlocked)
                                    val nextBlocked = index >= tailStart &&
                                        (index + 1) < totalPages &&
                                        (index + 1) !in currentBypassed &&
                                        ((index + 1) in detectedHits || (index + 1) in initialBlocked)
                                    when {
                                        prevBlocked -> index - 1
                                        nextBlocked -> index
                                        else -> null
                                    }
                                }
                                if (cascadeStart != null) {
                                    val prev = earliestCascadeStart.getAndAccumulate(cascadeStart, ::minOf)
                                    if (cascadeStart < prev) {
                                        // Cancel pages strictly after the consecutive pair, while letting
                                        // earlier pages finish so earlier hits or pairs are not missed.
                                        for ((otherIndex, otherJob) in jobs) {
                                            if (otherIndex > cascadeStart + 1) {
                                                otherJob.cancel()
                                            }
                                        }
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

        val hitsSnapshot = synchronized(hitLock) { detectedHits.toSet() }
        if (hitsSnapshot.isNotEmpty()) {
            val finalState = AdPageStateStore.loadSnapshot(gid)
            val finalBypassed = finalState.bypassedPages + bypassPages
            val pagesToBlock = resolveTailPagesToBlock(
                hitIndices = hitsSnapshot,
                existingBlocked = initialBlocked + finalState.blockedPages,
                totalPages = totalPages,
                bypassedPages = finalBypassed,
            )
            val newlyBlocked = persistBlockedTailPages(
                gid = gid,
                token = token,
                totalPages = totalPages,
                pages = pagesToBlock,
            )
            if (newlyBlocked.isNotEmpty()) {
                Log.d(
                    "AdBlockDebug",
                    "scanGalleryPreviews: hits=$hitsSnapshot, blocked=${newlyBlocked.size} pages ($newlyBlocked)",
                )
            }
        }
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

    internal fun resolveTailPagesToBlock(
        hitIndices: Set<Int>,
        existingBlocked: Set<Int>,
        totalPages: Int,
        bypassedPages: Set<Int>,
    ): List<Int> {
        if (totalPages <= 0 || hitIndices.isEmpty()) return emptyList()
        val validHits = hitIndices.filterTo(HashSet()) { it in 0 until totalPages && it !in bypassedPages }
        if (validHits.isEmpty()) return emptyList()

        val allAdPages = HashSet<Int>(existingBlocked.size + validHits.size)
        for (page in existingBlocked) {
            if (page in 0 until totalPages && page !in bypassedPages) {
                allAdPages.add(page)
            }
        }
        allAdPages.addAll(validHits)

        val tailStart = tailScanStartIndex(totalPages)
        val cascadeStart = allAdPages
            .asSequence()
            .filter { it in tailStart until (totalPages - 1) }
            .filter { (it + 1) in allAdPages && (it in validHits || (it + 1) in validHits) }
            .minOrNull()

        val result = linkedSetOf<Int>()
        result.addAll(validHits)
        if (cascadeStart != null) {
            for (page in cascadeStart until totalPages) {
                if (page !in bypassedPages) {
                    result.add(page)
                }
            }
        }
        return result.sorted()
    }

    internal fun tailPagesToBlockFrom(
        startAdIndex: Int,
        totalPages: Int,
        bypassedPages: Set<Int>,
        existingBlocked: Set<Int> = emptySet(),
    ): List<Int> = resolveTailPagesToBlock(
        hitIndices = setOf(startAdIndex),
        existingBlocked = existingBlocked,
        totalPages = totalPages,
        bypassedPages = bypassedPages,
    )

    private suspend fun persistBlockedTailPages(
        gid: Long,
        token: String,
        totalPages: Int,
        pages: List<Int>,
    ): List<Int> = withContext(Dispatchers.IO) {
        if (pages.isEmpty()) return@withContext emptyList()
        val newlyBlocked = AdPageStateStore.persistBlockedPages(
            gid = gid,
            token = token,
            totalPages = totalPages,
            pages = pages,
        )
        clearCleanPages(gid, newlyBlocked)
        for (page in newlyBlocked) {
            _adBlockEvents.tryEmit(AdBlockEvent(gid, page, true))
        }
        newlyBlocked
    }

    internal fun canClip(preview: GalleryPreview, bitmapWidth: Int, bitmapHeight: Int): Boolean = preview.hasClipAspect() &&
        preview.offsetX >= 0 && preview.offsetY >= 0 &&
        preview.clipWidth <= bitmapWidth && preview.offsetX <= bitmapWidth - preview.clipWidth &&
        preview.clipHeight <= bitmapHeight && preview.offsetY <= bitmapHeight - preview.clipHeight

    suspend fun scanPreview(context: Context, preview: GalleryPreview, gid: Long = -1L): Boolean =
        scanPreviewOutcome(context, preview, gid = gid) == true

    private suspend fun scanPreviewOutcome(
        context: Context,
        preview: GalleryPreview,
        gid: Long = -1L,
    ): Boolean? = withContext(Dispatchers.IO) {
        val url = preview.imageUrl?.takeIf { it.isNotBlank() } ?: run {
            Log.d("AdBlockDebug", "scanPreview: preview ${preview.position} has no imageUrl")
            return@withContext null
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
            return@withContext null
        }
        var convertedBitmap: Bitmap? = null
        val originalBitmap = (image as? BitmapImageWithExtraInfo)?.image?.bitmap
            ?: (image as? BitmapImage)?.bitmap
            ?: runCatching { image.toBitmap() }.getOrNull()?.also { convertedBitmap = it }
            ?: run {
                Log.d("AdBlockDebug", "scanPreview: failed to extract bitmap from image $image")
                return@withContext null
            }

        try {
            if (originalBitmap.isRecycled) return@withContext null

            val canClip = canClip(preview, originalBitmap.width, originalBitmap.height)
            // Never classify an entire sprite when the requested slice is invalid.
            if (preview.hasClipAspect() && !canClip) return@withContext null

            // MergeInterceptor deduplicates preview requests by memoryCacheKey alone (ignoring allowHardware(false)),
            // so originalBitmap may be HARDWARE or another non-8888/565 config that JNI cannot lock and API 26-28
            // Bitmap.createBitmap cannot clip. Copy before clipping; return null on failure to avoid marking clean.
            AdBlockManager.withLockableSoftwareBitmap(originalBitmap) { softwareSource ->
                val targetBitmap = if (canClip) {
                    Bitmap.createBitmap(
                        softwareSource,
                        preview.offsetX,
                        preview.offsetY,
                        preview.clipWidth,
                        preview.clipHeight,
                    )
                } else {
                    softwareSource
                }
                try {
                    val classification = AdBlockManager.classifyBitmap(
                        bitmap = targetBitmap,
                        scanQr = true,
                        persistQrHash = true,
                        gid = gid,
                        pageIndex = preview.position,
                        stage = "thumb",
                    )
                    Log.d(
                        "AdBlockDebug",
                        "scanPreview page ${preview.position}: size=${targetBitmap.width}x${targetBitmap.height}, canClip=$canClip, hash=${classification.dHash}, isHashBlocked=${classification.isBlockedByHash}, hasQr=${classification.hasQrCode}",
                    )
                    classification.isAd
                } finally {
                    if (targetBitmap !== softwareSource && !targetBitmap.isRecycled) {
                        targetBitmap.recycle()
                    }
                }
            }
        } finally {
            convertedBitmap?.takeIf { !it.isRecycled }?.recycle()
        }
    }
}
