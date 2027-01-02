/*
 * Copyright 2024 Moedog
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

import androidx.collection.LruCache
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.request.SuccessResult
import com.hippo.ehviewer.EhApplication.Companion.thumbCache
import com.hippo.ehviewer.Settings.downloadLocation
import com.hippo.ehviewer.spider.DownloadInfoMagics.decodeMagicRequestOrUrl
import com.hippo.ehviewer.spider.LocalGalleryPreviews
import com.hippo.ehviewer.spider.SpiderDen
import com.hippo.unifile.UniFile
import com.hippo.util.sendTo
import com.hippo.util.withIOContext
import java.util.Locale

object DownloadThumbInterceptor : Interceptor {
    const val THUMB_FILE = ".thumb"
    private const val FIRST_IMAGE_CACHE_SIZE = 256
    private val firstImageCache = LruCache<String, String>(FIRST_IMAGE_CACHE_SIZE)

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val magicOrUrl = chain.request.data as? String
        if (magicOrUrl != null) {
            val (url, location) = decodeMagicRequestOrUrl(magicOrUrl)
            if (location != null) {
                return withIOContext {
                    val dir = downloadLocation?.subFile(location)
                    val thumb = dir?.subFile(THUMB_FILE)
                    if (thumb?.isFile == true) {
                        val new = chain.request.newBuilder().data(thumb.uri).build()
                        val result = chain.withRequest(new).proceed()
                        if (result is SuccessResult) return@withIOContext result
                    }
                    var remoteResult: ImageResult? = null
                    if (url.isNotBlank()) {
                        val new = chain.request.newBuilder().data(url).build()
                        val result = chain.withRequest(new).proceed()
                        if (result is SuccessResult) {
                            if (thumb?.parentFile?.isDirectory == true) {
                                // Accessing the recreated file immediately after deleting it throws
                                // FileNotFoundException, so we just overwrite the existing file.
                                chain.request.memoryCacheKey?.let {
                                    if (!thumb.exists()) thumb.ensureFile()
                                    thumbCache.read(it) {
                                        UniFile.fromFile(data.toFile())!! sendTo thumb
                                    }
                                }
                            }
                            return@withIOContext result
                        }
                        remoteResult = result
                    }
                    val firstPage = dir?.let(::findFirstImageFile)
                    if (firstPage != null) {
                        val new = chain.request.newBuilder().data(firstPage.uri).build()
                        val result = chain.withRequest(new).proceed()
                        if (result is SuccessResult) return@withIOContext result
                    }
                    remoteResult ?: ErrorResult(
                        image = null,
                        request = chain.request,
                        throwable = IllegalStateException("No thumbnail available for download dir: $location"),
                    )
                }
            }
        }
        return chain.proceed()
    }

    private fun findFirstImageFile(dir: UniFile): UniFile? {
        SpiderDen.findImageFile(dir, 0)?.let { return it }
        val dirKey = dir.uri.toString()
        val cachedName = firstImageCache[dirKey]
        if (cachedName != null) {
            dir.findFile(cachedName)?.takeIf { it.isFile }?.let { return it }
            firstImageCache.remove(dirKey)
        }
        val files = dir.listFiles() ?: return null
        var best: UniFile? = null
        var bestName: String? = null
        for (file in files) {
            val name = file.name ?: continue
            if (!file.isFile || name.startsWith(".")) continue
            val dot = name.lastIndexOf('.')
            if (dot < 0) continue
            val ext = name.substring(dot).lowercase(Locale.US)
            if (ext !in SpiderDen.COMPAT_IMAGE_EXTENSIONS) continue
            if (bestName == null || LocalGalleryPreviews.naturalCompare(name, bestName) < 0) {
                best = file
                bestName = name
            }
        }
        if (bestName != null) {
            firstImageCache.put(dirKey, bestName)
        }
        return best
    }
}
