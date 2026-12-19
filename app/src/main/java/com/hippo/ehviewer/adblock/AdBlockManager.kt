/*
 * Copyright 2026 AdNotFound *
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
package com.hippo.ehviewer.adblock

import android.graphics.Bitmap
import com.hippo.ehviewer.AppConfig
import com.hippo.ehviewer.debug.DevDiagnostics
import com.hippo.ehviewer.jni.getDHash
import com.hippo.ehviewer.jni.hasQrCode
import com.hippo.util.launchIO
import kotlinx.coroutines.DelicateCoroutinesApi
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class AdClassification(
    val dHash: Long = 0L,
    val isBlockedByHash: Boolean = false,
    val hasQrCode: Boolean = false,
) {
    val isAd: Boolean get() = isBlockedByHash || hasQrCode
}

object AdBlockManager {
    private const val CHUNK_BITS = 16
    private const val CHUNK_COUNT = 4
    private const val CHUNK_MASK = 0xFFFFL
    // 4-chunk MIH guarantees at least one exact bucket match for Hamming distance <= 3 (pigeonhole principle),
    // absorbing 1-3 bit drift from preview sprite downscaling and JPEG recompression.
    const val DHASH_HAMMING_THRESHOLD = 3
    private const val MATCH_CACHE_SIZE = 512
    private const val MIN_HASH_BITS = 4
    private const val MAX_HASH_BITS = 64 - MIN_HASH_BITS

    private val blockedHashes = HashSet<Long>()
    private val chunkIndexes = Array(CHUNK_COUNT) { hashMapOf<Int, MutableSet<Long>>() }
    private val matchCache = object : LinkedHashMap<Long, Boolean>(MATCH_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Boolean>?): Boolean = size > MATCH_CACHE_SIZE
    }
    private val file = File(AppConfig.getFilesDir("adblock"), "ad_blocked_hashes.txt")
    private val isSaving = AtomicBoolean(false)
    private val mutationVersion = AtomicLong(0)
    private val dataLock = Any()
    private val loadLock = Any()

    @Volatile
    private var isLoaded = false

    @Volatile
    private var isEmptyCache = true
    private var matchCacheVersion = 0L

    fun isEmpty(): Boolean {
        ensureLoaded()
        return isEmptyCache
    }

    fun version(): Long {
        ensureLoaded()
        return mutationVersion.get()
    }

    internal fun isLockableSoftwareConfig(bitmap: Bitmap): Boolean =
        bitmap.config == Bitmap.Config.ARGB_8888 || bitmap.config == Bitmap.Config.RGB_565

    internal inline fun <T> withLockableSoftwareBitmap(bitmap: Bitmap, block: (Bitmap) -> T): T? {
        if (bitmap.isRecycled) return null
        if (isLockableSoftwareConfig(bitmap)) return block(bitmap)
        val copy = try {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        } catch (_: Throwable) {
            null
        } ?: return null
        return try {
            block(copy)
        } finally {
            if (!copy.isRecycled) {
                copy.recycle()
            }
        }
    }

    fun computeDHash(bitmap: Bitmap): Long =
        withLockableSoftwareBitmap(bitmap) { getDHash(it) } ?: 0L

    fun classifyBitmap(
        bitmap: Bitmap,
        scanQr: Boolean = true,
        persistQrHash: Boolean = false,
        gid: Long = -1L,
        pageIndex: Int = -1,
        stage: String = "full",
    ): AdClassification {
        val needHashCheck = !isEmpty()
        if (!scanQr && !needHashCheck) {
            return AdClassification()
        }
        return withLockableSoftwareBitmap(bitmap) { softwareBitmap ->
            val diagEnabled = DevDiagnostics.isEnabled()
            var hashNs = 0L
            var qrNs = 0L
            var hash = if (needHashCheck) {
                if (diagEnabled) {
                    val t0 = System.nanoTime()
                    val h = getDHash(softwareBitmap)
                    hashNs += System.nanoTime() - t0
                    h
                } else {
                    getDHash(softwareBitmap)
                }
            } else {
                0L
            }
            val blockedByHash = hash != 0L && isBlocked(hash)
            val hasQr = if (scanQr && !blockedByHash) {
                if (diagEnabled) {
                    val t0 = System.nanoTime()
                    val q = hasQrCode(softwareBitmap)
                    qrNs += System.nanoTime() - t0
                    q
                } else {
                    hasQrCode(softwareBitmap)
                }
            } else {
                false
            }
            if (hasQr && hash == 0L) {
                if (diagEnabled) {
                    val t0 = System.nanoTime()
                    hash = getDHash(softwareBitmap)
                    hashNs += System.nanoTime() - t0
                } else {
                    hash = getDHash(softwareBitmap)
                }
            }
            if (diagEnabled) {
                val outcome = when {
                    blockedByHash -> DevDiagnostics.AdOutcome.DHASH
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
                    width = softwareBitmap.width,
                    height = softwareBitmap.height,
                )
            }
            if (persistQrHash && hasQr && hash != 0L) {
                addHash(hash)
            }
            AdClassification(
                dHash = hash,
                isBlockedByHash = blockedByHash,
                hasQrCode = hasQr,
            )
        } ?: AdClassification()
    }

    fun clear() {
        ensureLoaded()
        val changed = synchronized(dataLock) {
            if (blockedHashes.isEmpty() && !file.exists()) {
                false
            } else {
                blockedHashes.clear()
                clearIndexesLocked()
                isEmptyCache = true
                mutationVersion.incrementAndGet()
                invalidateMatchCacheLocked()
                true
            }
        }
        if (!changed) {
            return
        }
        save()
    }

    private fun ensureLoaded() {
        if (isLoaded) {
            return
        }
        synchronized(loadLock) {
            if (isLoaded) {
                return
            }
            val targetFile = if (file.exists()) file else File(file.parentFile, "${file.name}.tmp").takeIf { it.exists() }
            if (targetFile != null && targetFile.exists()) {
                runCatching {
                    val loadedHashes = ArrayList<Long>()
                    FileInputStream(targetFile).use { input ->
                        input.bufferedReader().useLines { lines ->
                            lines.forEach { line ->
                                line.toLongOrNull()?.let(loadedHashes::add)
                            }
                        }
                    }
                    synchronized(dataLock) {
                        loadedHashes.forEach { if (isInformativeHash(it)) addHashLocked(it) }
                    }
                }.onFailure { it.printStackTrace() }
            }
            isLoaded = true
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun save() {
        if (!isSaving.compareAndSet(false, true)) {
            return
        }
        launchIO {
            var attemptedVersion = mutationVersion.get()
            try {
                while (true) {
                    attemptedVersion = mutationVersion.get()
                    val currentHashes = synchronized(dataLock) {
                        blockedHashes.toList()
                    }
                    file.parentFile?.mkdirs()
                    val tempFile = File(file.parentFile, "${file.name}.tmp")
                    FileOutputStream(tempFile).use { output ->
                        output.bufferedWriter().use { writer ->
                            currentHashes.forEach { hash ->
                                writer.write(hash.toString())
                                writer.newLine()
                            }
                        }
                    }
                    if (!tempFile.renameTo(file)) {
                        tempFile.copyTo(file, overwrite = true)
                        tempFile.delete()
                    }
                    if (mutationVersion.get() == attemptedVersion) {
                        break
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                isSaving.set(false)
            }
            // Race window: a mutation may land between the last version check
            // and isSaving.set(false). That mutation's save() saw isSaving=true
            // and returned early. Re-check once to avoid lost writes.
            // Retry only for newer data, even when the last write failed.
            if (mutationVersion.get() != attemptedVersion) {
                save()
            }
        }
    }

    fun addHash(hash: Long): Boolean {
        if (!isInformativeHash(hash)) return false
        ensureLoaded()
        val changed = synchronized(dataLock) {
            if (addHashLocked(hash)) {
                mutationVersion.incrementAndGet()
                invalidateMatchCacheLocked()
                true
            } else {
                false
            }
        }
        if (changed) {
            save()
        }
        return changed
    }

    fun removeHash(hash: Long) {
        ensureLoaded()
        val changed = synchronized(dataLock) {
            if (removeHashLocked(hash)) {
                mutationVersion.incrementAndGet()
                invalidateMatchCacheLocked()
                true
            } else {
                false
            }
        }
        if (changed) {
            save()
        }
    }

    fun unblock(hash: Long) {
        if (hash == 0L) return
        ensureLoaded()
        val changed = synchronized(dataLock) {
            val toRemove = collectCandidateHashesLocked(hash)
                .filter { hammingDistance(it, hash) <= DHASH_HAMMING_THRESHOLD }
            if (toRemove.isNotEmpty()) {
                toRemove.forEach { removeHashLocked(it) }
                mutationVersion.incrementAndGet()
                invalidateMatchCacheLocked()
                true
            } else {
                false
            }
        }
        if (changed) {
            save()
        }
    }

    fun isBlocked(hash: Long): Boolean {
        if (!isInformativeHash(hash)) return false
        ensureLoaded()
        return synchronized(dataLock) {
            refreshMatchCacheLocked()
            matchCache[hash]?.let { return@synchronized it }
            if (blockedHashes.contains(hash)) {
                cacheMatchResultLocked(hash, true)
                return@synchronized true
            }
            val blocked = hasMatchingHashLocked(hash)
            cacheMatchResultLocked(hash, blocked)
            blocked
        }
    }

    private fun addHashLocked(hash: Long): Boolean {
        if (!blockedHashes.add(hash)) {
            return false
        }
        isEmptyCache = false
        repeat(CHUNK_COUNT) { index ->
            chunkIndexes[index]
                .getOrPut(chunkOf(hash, index)) { HashSet() }
                .add(hash)
        }
        return true
    }

    private fun removeHashLocked(hash: Long): Boolean {
        if (!blockedHashes.remove(hash)) {
            return false
        }
        repeat(CHUNK_COUNT) { index ->
            val key = chunkOf(hash, index)
            val bucket = chunkIndexes[index][key] ?: return@repeat
            bucket.remove(hash)
            if (bucket.isEmpty()) {
                chunkIndexes[index].remove(key)
            }
        }
        isEmptyCache = blockedHashes.isEmpty()
        return true
    }

    private fun clearIndexesLocked() {
        chunkIndexes.forEach { it.clear() }
    }

    private fun refreshMatchCacheLocked() {
        val version = mutationVersion.get()
        if (matchCacheVersion != version) {
            matchCache.clear()
            matchCacheVersion = version
        }
    }

    private fun invalidateMatchCacheLocked() {
        matchCache.clear()
        matchCacheVersion = mutationVersion.get()
    }

    private fun cacheMatchResultLocked(hash: Long, blocked: Boolean) {
        refreshMatchCacheLocked()
        matchCache[hash] = blocked
    }

    private fun hasMatchingHashLocked(hash: Long): Boolean {
        repeat(CHUNK_COUNT) { index ->
            val bucket = chunkIndexes[index][chunkOf(hash, index)] ?: return@repeat
            for (candidate in bucket) {
                if (hammingDistance(candidate, hash) <= DHASH_HAMMING_THRESHOLD) {
                    return true
                }
            }
        }
        return false
    }

    private fun collectCandidateHashesLocked(hash: Long): Set<Long> {
        val candidates = HashSet<Long>()
        repeat(CHUNK_COUNT) { index ->
            chunkIndexes[index][chunkOf(hash, index)]?.let(candidates::addAll)
        }
        return candidates
    }

    private fun chunkOf(hash: Long, index: Int): Int = ((hash ushr (index * CHUNK_BITS)) and CHUNK_MASK).toInt()

    private fun isInformativeHash(hash: Long): Boolean {
        if (hash == 0L) return false
        return java.lang.Long.bitCount(hash) in MIN_HASH_BITS..MAX_HASH_BITS
    }

    private fun hammingDistance(h1: Long, h2: Long): Int = java.lang.Long.bitCount(h1 xor h2)
}
