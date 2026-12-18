/*
 * Copyright 2025 EhViewer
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

package com.hippo.ehviewer.coil

import coil3.Extras
import coil3.getExtra
import coil3.intercept.Interceptor
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.SuccessResult
import com.hippo.ehviewer.adblock.AdBlockManager
import com.hippo.ehviewer.debug.DevDiagnostics
import com.hippo.ehviewer.jni.getDHash
import com.hippo.ehviewer.jni.hasQrCode

private val analyzeAdFeaturesKey = Extras.Key(default = false)
private val scanQrCodeKey = Extras.Key(default = false)
private val adDiagGidKey = Extras.Key(default = -1L)
private val adDiagPageKey = Extras.Key(default = -1)
private val adDiagStageKey = Extras.Key(default = "full")

fun ImageRequest.Builder.analyzeAdFeatures(enable: Boolean) = apply {
    extras[analyzeAdFeaturesKey] = enable
}

fun ImageRequest.Builder.scanQrCode(enable: Boolean) = apply {
    extras[scanQrCodeKey] = enable
}

fun ImageRequest.Builder.adDiagnosticsContext(gid: Long, pageIndex: Int, stage: String = "full") = apply {
    extras[adDiagGidKey] = gid
    extras[adDiagPageKey] = pageIndex
    extras[adDiagStageKey] = stage
}

val ImageRequest.analyzeAdFeatures: Boolean
    get() = getExtra(analyzeAdFeaturesKey)

val ImageRequest.scanQrCode: Boolean
    get() = getExtra(scanQrCodeKey)

object AdBlockInterceptor : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val result = chain.proceed()
        val request = chain.request
        if (request.analyzeAdFeatures && result is SuccessResult) {
            val image = result.image
            if (image is BitmapImageWithExtraInfo) {
                val needQrScan = request.scanQrCode
                val needHashCheck = !AdBlockManager.isEmpty()
                // Early exit: Skip if QR scanning and hash checking are not required.
                if (!needQrScan && !needHashCheck) {
                    return result
                }
                val bitmap = image.image.bitmap
                val diagEnabled = DevDiagnostics.isEnabled()
                var hashNs = 0L
                var qrNs = 0L
                var hash = if (needHashCheck) {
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
                val blockedByHash = hash != 0L && AdBlockManager.isBlocked(hash)
                val hasQr = if (needQrScan && !blockedByHash) {
                    if (diagEnabled) {
                        val t0 = System.nanoTime()
                        val q = hasQrCode(bitmap)
                        qrNs += System.nanoTime() - t0
                        q
                    } else {
                        hasQrCode(bitmap)
                    }
                } else {
                    false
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
                        blockedByHash -> DevDiagnostics.AdOutcome.DHASH
                        hasQr -> DevDiagnostics.AdOutcome.QR
                        else -> DevDiagnostics.AdOutcome.CLEAN
                    }
                    DevDiagnostics.recordAdScan(
                        gid = request.getExtra(adDiagGidKey),
                        pageIndex = request.getExtra(adDiagPageKey),
                        stage = request.getExtra(adDiagStageKey),
                        qrMs = qrNs / 1_000_000f,
                        hashMs = hashNs / 1_000_000f,
                        dHash = hash,
                        outcome = outcome,
                        width = bitmap.width,
                        height = bitmap.height,
                    )
                }
                val new = image.copy(
                    hasQrCode = hasQr,
                    dHash = hash,
                    isBlockedByHash = blockedByHash,
                )
                return result.copy(image = new)
            }
        }
        return result
    }
}
