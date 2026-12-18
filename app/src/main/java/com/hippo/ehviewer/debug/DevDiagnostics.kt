/*
 * Copyright 2026 AdNotFound
 *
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

package com.hippo.ehviewer.debug

import android.os.Debug
import com.hippo.ehviewer.BuildConfig
import com.hippo.ehviewer.Settings
import com.hippo.glgallery.GalleryView
import com.hippo.yorozuya.OSUtils
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

object DevDiagnostics {
    private const val MAX_EVENTS = 128
    private const val MAX_GALLERIES = 16

    data class MemorySnapshot(
        val javaUsedMb: Long,
        val javaMaxMb: Long,
        val nativeUsedMb: Long,
        val nativePeakMb: Long,
    )

    private class GalleryDiagState {
        val pageNetwork = HashMap<Int, String>()
    }

    private val lock = Any()
    private val events = ArrayDeque<String>(MAX_EVENTS)
    private val galleries = object : LinkedHashMap<Long, GalleryDiagState>(MAX_GALLERIES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, GalleryDiagState>?): Boolean =
            size > MAX_GALLERIES
    }
    private val nativePeakBytes = AtomicLong(0L)

    @JvmStatic
    fun isEnabled(): Boolean = Settings.developerMode

    fun recordPageNetwork(gid: Long, pageIndex: Int, info: String) {
        if (!Settings.developerMode) return
        val now = System.currentTimeMillis()
        val compact = compactNetworkInfo(info)
        val line = "${formatTime(now)} [NET] #${pageIndex + 1} $compact"
        synchronized(lock) {
            appendEventLocked(line)
            if (gid > 0L && pageIndex >= 0) {
                val state = galleries.getOrPut(gid) { GalleryDiagState() }
                state.pageNetwork[pageIndex] = compact
            }
        }
    }

private fun compactNetworkInfo(info: String): String {
        val trimmed = info.trim()
        if (trimmed.equals("Image found in cache/disk", ignoreCase = true)) {
            return "cache/disk"
        }
        if (trimmed.startsWith("Fetching page ", ignoreCase = true)) {
            return "fetch " + trimmed.removePrefix("Fetching page ").removeSuffix("...")
        }
        val attemptPrefix = "Start download attempt #"
        if (trimmed.startsWith(attemptPrefix)) {
            val colonIdx = trimmed.indexOf(':', attemptPrefix.length)
            if (colonIdx > 0) {
                val attemptNum = trimmed.substring(attemptPrefix.length, colonIdx).trim()
                val urlPart = trimmed.substring(colonIdx + 1).trim()
                val hostLabel = extractShortHost(urlPart)
                return "dl #$attemptNum $hostLabel"
            }
        }
        return if (trimmed.length > 36) trimmed.substring(0, 35) + "…" else trimmed
    }

    private fun extractShortHost(url: String): String {
        val noScheme = url.substringAfter("://", url)
        val hostPort = noScheme.substringBefore('/')
        val hathIdx = hostPort.indexOf(".hath.network")
        if (hathIdx >= 0) {
            val portPart = hostPort.substring(hathIdx + ".hath.network".length)
            return "hath$portPart"
        }
        return if (hostPort.length > 26) hostPort.substring(0, 25) + "…" else hostPort
    }

    fun latestPageNetwork(gid: Long, pageIndex: Int): String? {
        if (gid <= 0L || pageIndex < 0) return null
        synchronized(lock) {
            return galleries[gid]?.pageNetwork?.get(pageIndex)
        }
    }

    fun resetNativePeak() {
        nativePeakBytes.set(Debug.getNativeHeapAllocatedSize())
    }

    fun recentEvents(limit: Int): List<String> {
        synchronized(lock) {
            val count = minOf(limit, events.size)
            if (count <= 0) return emptyList()
            val out = ArrayList<String>(count)
            val start = events.size - count
            for (i in start until events.size) {
                out.add(events[i])
            }
            return out
        }
    }

    fun memorySnapshot(): MemorySnapshot {
        val javaUsed = OSUtils.getAppAllocatedMemory()
        val javaMax = OSUtils.getAppMaxMemory()
        val nativeUsed = Debug.getNativeHeapAllocatedSize()
        var peak = nativePeakBytes.get()
        while (nativeUsed > peak) {
            if (nativePeakBytes.compareAndSet(peak, nativeUsed)) {
                peak = nativeUsed
                break
            }
            peak = nativePeakBytes.get()
        }
        return MemorySnapshot(
            javaUsedMb = javaUsed / 1048576L,
            javaMaxMb = javaMax / 1048576L,
            nativeUsedMb = nativeUsed / 1048576L,
            nativePeakMb = peak / 1048576L,
        )
    }

    fun formatPageReport(
        gid: Long,
        pageIndex: Int,
        readerStats: GalleryView.ReaderStats?,
        imageUrl: String? = null,
    ): String {
        val mem = memorySnapshot()
        val netInfo = synchronized(lock) {
            if (gid > 0L && pageIndex >= 0) galleries[gid]?.pageNetwork?.get(pageIndex) else null
        }
        val tailEvents = recentEvents(12)

        return buildString {
            appendLine("=== EhViewer Dev Diagnostics ===")
            appendLine("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Gallery: gid=$gid page=${if (pageIndex >= 0) pageIndex + 1 else -1}")
            appendLine(
                "Memory: Java=${mem.javaUsedMb}M/${mem.javaMaxMb}M | Native=${mem.nativeUsedMb}M (peak ${mem.nativePeakMb}M)",
            )
            if (readerStats != null) {
                appendLine(
                    String.format(
                        Locale.US,
                        "Render: %d fps (p95 %.1fms) | tex=%d tiles=%d",
                        readerStats.activeFps,
                        readerStats.p95FrameMs,
                        readerStats.textureCount,
                        readerStats.totalTiles,
                    ),
                )
            }
            if (!netInfo.isNullOrBlank()) {
                appendLine("Network: $netInfo")
            }
            if (!imageUrl.isNullOrBlank()) {
                appendLine("URL: $imageUrl")
            }
            if (tailEvents.isNotEmpty()) {
                appendLine("--- Recent Events (${tailEvents.size}) ---")
                for (e in tailEvents) {
                    appendLine(e)
                }
            }
        }.trimEnd()
    }

    private fun appendEventLocked(line: String) {
        if (events.size >= MAX_EVENTS) {
            events.removeFirst()
        }
        events.addLast(line)
    }

    private fun formatTime(timestampMs: Long): String {
        val sdf = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        return sdf.format(Date(timestampMs))
    }
}
