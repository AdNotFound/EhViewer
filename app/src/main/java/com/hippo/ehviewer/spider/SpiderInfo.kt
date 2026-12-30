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

import coil3.disk.DiskCache
import com.hippo.ehviewer.EhApplication
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.coil.edit
import com.hippo.unifile.UniFile
import com.hippo.unifile.openInputStream
import com.hippo.unifile.openOutputStream
import com.hippo.util.runSuspendCatching
import com.hippo.yorozuya.NumberUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import okio.buffer
import okio.source
import java.io.InputStream

@Serializable
class SpiderInfo(
    val gid: Long,
    var token: String? = null,
    val pages: Int = 0,
    val pTokenMap: MutableMap<Int, String> = hashMapOf(),
    var startPage: Int = 0,
    var previewPages: Int = -1,
    var previewPerPage: Int = -1,
    var upgradeFrom: Long? = null,
    private val bypassedAdPages: MutableSet<Int> = hashSetOf(),
    private val blockedAdPages: MutableSet<Int> = hashSetOf(),
    var hasAds: Boolean = false,
    var isWebtoon: Boolean = false,
    var adBlockEpoch: Long = 0L,
) {
    @Transient
    private val adPageLock = Any()

    fun addBypassedAdPage(index: Int) = synchronized(adPageLock) {
        bypassedAdPages.add(index)
    }

    fun removeBypassedAdPage(index: Int) = synchronized(adPageLock) {
        bypassedAdPages.remove(index)
    }

    fun bypassedAdPagesSnapshot(): Set<Int> = synchronized(adPageLock) {
        bypassedAdPages.toSet()
    }

    fun isBypassedAdPage(index: Int): Boolean = synchronized(adPageLock) {
        index in bypassedAdPages
    }

    fun addBlockedAdPage(index: Int) = synchronized(adPageLock) {
        index !in bypassedAdPages && blockedAdPages.add(index)
    }

    fun removeBlockedAdPage(index: Int) = synchronized(adPageLock) {
        blockedAdPages.remove(index)
    }

    fun replaceBlockedAdPages(indices: Collection<Int>) = synchronized(adPageLock) {
        blockedAdPages.clear()
        blockedAdPages.addAll(indices)
    }

    fun blockedAdPagesSnapshot(): Set<Int> = synchronized(adPageLock) {
        blockedAdPages - bypassedAdPages
    }

    fun storedBlockedAdPagesSnapshot(): Set<Int> = synchronized(adPageLock) {
        blockedAdPages.toSet()
    }

    fun reconcileAdBlockEpoch(currentEpoch: Long): Boolean = synchronized(adPageLock) {
        if (adBlockEpoch == currentEpoch) {
            false
        } else {
            blockedAdPages.clear()
            hasAds = false
            adBlockEpoch = currentEpoch
            true
        }
    }

    fun syncAdBlockEpoch(currentEpoch: Long) = synchronized(adPageLock) {
        adBlockEpoch = currentEpoch
    }

    companion object {
        fun encode(info: SpiderInfo): ByteArray = synchronized(info.adPageLock) {
            cbor.encodeToByteArray(info)
        }

        fun decode(bytes: ByteArray): SpiderInfo = cbor.decodeFromByteArray(bytes)
    }
}

private val cbor = Cbor { ignoreUnknownKeys = true }

private val spiderInfoCache by lazy {
    DiskCache.Builder()
        .directory(EhApplication.cacheDir / "spider_info_v2")
        .maxSizeBytes(20 * 1024 * 1024)
        .build()
}

private fun currentAdBlockEpoch(): Long = runCatching { Settings.adBlockEpoch }.getOrDefault(0L)

fun readFromUniFile(file: UniFile): SpiderInfo? = (
    runCatching {
        file.openInputStream().use { cbor.decodeFromByteArray<SpiderInfo>(it.readBytes()) }
    }.getOrNull() ?: runCatching {
        file.openInputStream().use { readLegacySpiderInfo(it) }
    }.onFailure {
        it.printStackTrace()
    }.getOrNull()
    )?.also { it.reconcileAdBlockEpoch(currentAdBlockEpoch()) }

fun SpiderInfo.saveToUniFile(file: UniFile) = runSuspendCatching {
    syncAdBlockEpoch(currentAdBlockEpoch())
    file.openOutputStream().use {
        it.write(SpiderInfo.encode(this@saveToUniFile))
        runCatching { it.fd.sync() }
    }
}.onFailure {
    it.printStackTrace()
}

fun readFromCache(gid: Long): SpiderInfo? = runCatching {
    spiderInfoCache.openSnapshot(gid.toString())?.use {
        cbor.decodeFromByteArray<SpiderInfo>(it.data.toFile().readBytes())
    }
}.onFailure {
    it.printStackTrace()
}.getOrNull()?.also { it.reconcileAdBlockEpoch(currentAdBlockEpoch()) }

fun SpiderInfo.saveToCache() = runSuspendCatching {
    syncAdBlockEpoch(currentAdBlockEpoch())
    spiderInfoCache.edit(gid.toString()) {
        data.toFile().writeBytes(SpiderInfo.encode(this@saveToCache))
    }
}.onFailure {
    it.printStackTrace()
}

private fun readLegacySpiderInfo(inputStream: InputStream): SpiderInfo? {
    val source = inputStream.source().buffer()
    fun read(): String = source.readUtf8LineStrict()
    fun readInt(): Int = read().toInt()
    fun readLong(): Long = read().toLong()
    fun getVersion(str: String): Int = if (str.startsWith(VERSION_STR)) {
        NumberUtils.parseIntSafely(str.substring(VERSION_STR.length), -1)
    } else {
        1
    }
    val version = getVersion(read())
    var startPage = 0
    when (version) {
        VERSION -> {
            // Read next line
            startPage = read().toInt(16).coerceAtLeast(0)
        }

        1 -> {
            // pass
        }

        else -> {
            // Invalid version
            return null
        }
    }
    val gid = readLong()
    val token = read()
    read() // Deprecated, mode, skip it
    val previewPages = readInt()
    val previewPerPage = if (version == 1) 0 else readInt()
    val pages = readInt()
    if (gid == -1L || pages <= 0) return null
    val pTokenMap = hashMapOf<Int, String>()
    runCatching {
        while (true) {
            val line = read()
            val pos = line.indexOf(" ")
            if (pos > 0) {
                val index = line.substring(0, pos).toInt()
                val pToken = line.substring(pos + 1)
                if (pToken.isNotEmpty()) {
                    pTokenMap[index] = pToken
                }
            }
        }
    }
    return SpiderInfo(gid, token, pages, pTokenMap, startPage, previewPages, previewPerPage)
}

private const val VERSION_STR = "VERSION"
private const val VERSION = 2
