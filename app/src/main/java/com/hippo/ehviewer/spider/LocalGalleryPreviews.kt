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
package com.hippo.ehviewer.spider

import com.hippo.ehviewer.client.data.GalleryPreview
import com.hippo.ehviewer.client.data.PreviewSet
import com.hippo.ehviewer.client.getLocalPreviewKey
import com.hippo.util.withIOContext
import com.hippo.widget.LoadImageView
import java.util.Locale

internal data class LocalPageFile(
    val position: Int,
    val uriString: String,
    val name: String,
)

internal interface LocalPageIndex {
    fun listSortedPages(gid: Long): List<LocalPageFile>?
    fun invalidate(gid: Long)
}

data class LocalPreviewPage(
    val gid: Long,
    val previews: List<GalleryPreview>,
    val page: Int,
    val totalPages: Int,
    val totalCount: Int,
) {
    fun toPreviewSet(): PreviewSet = LocalPreviewSet(previews)
}

private class LocalPreviewSet(
    private val items: List<GalleryPreview>,
) : PreviewSet() {
    override fun size(): Int = items.size

    override fun getPosition(index: Int): Int = items[index].position

    override fun getPageUrlAt(index: Int): String = items[index].pageUrl.orEmpty()

    override fun getSha1At(index: Int): String = ""

    override fun getGalleryPreview(gid: Long, index: Int): GalleryPreview = items[index]

    override fun load(view: LoadImageView, gid: Long, index: Int) {
        items[index].load(view)
    }
}

private object SpiderDenLocalPageIndex : LocalPageIndex {
    private const val MAX_CACHED_GALLERIES = 16
    private val cache = object : LinkedHashMap<Long, List<LocalPageFile>>(MAX_CACHED_GALLERIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, List<LocalPageFile>>?): Boolean = size > MAX_CACHED_GALLERIES
    }

    override fun listSortedPages(gid: Long): List<LocalPageFile>? {
        synchronized(cache) {
            cache[gid]?.let { return it }
        }
        val dir = SpiderDen.getGalleryDownloadDir(gid)?.takeIf { it.isDirectory } ?: return null
        val files = dir.listFiles() ?: return null
        val indexedPages = HashMap<Int, Pair<Int, LocalPageFile>>()
        val fallbackFiles = ArrayList<Pair<String, String>>()
        for (file in files) {
            val name = file.name ?: continue
            if (!file.isFile || name.startsWith(".")) continue
            val parsed = SpiderDen.parsePageIndex(name)
            if (parsed != null) {
                val (pageIndex, rank) = parsed
                val existing = indexedPages[pageIndex]
                if (existing == null || rank < existing.first) {
                    indexedPages[pageIndex] = rank to LocalPageFile(
                        position = pageIndex,
                        uriString = file.uri.toString(),
                        name = name,
                    )
                }
            } else {
                val dot = name.lastIndexOf('.')
                if (dot >= 0 && name.substring(dot).lowercase(Locale.US) in SpiderDen.COMPAT_IMAGE_EXTENSIONS) {
                    fallbackFiles.add(name to file.uri.toString())
                }
            }
        }
        val pages = if (indexedPages.isNotEmpty()) {
            indexedPages.values
                .map { it.second }
                .sortedBy { it.position }
        } else {
            fallbackFiles
                .sortedWith { (nameA, _), (nameB, _) ->
                    LocalGalleryPreviews.naturalCompare(nameA, nameB)
                }
                .mapIndexed { index, (name, uriString) ->
                    LocalPageFile(
                        position = index,
                        uriString = uriString,
                        name = name,
                    )
                }
        }
        if (pages.isEmpty()) return null
        synchronized(cache) {
            cache[gid] = pages
        }
        return pages
    }

    override fun invalidate(gid: Long) {
        synchronized(cache) {
            cache.remove(gid)
        }
    }
}

/**
 * Deep module for unified offline/local gallery preview thumbnails.
 *
 * All three preview callers (Reader sidebar, More Previews, Detail preview strip) share:
 * - [loadPage] for off-main-thread cached directory indexing & pagination
 * - [loadInto] for downsampled local Coil loads (never SizeResolver.ORIGINAL) & clip safety
 * - [invalidate] for evicting cached snapshots after download mutations
 */
object LocalGalleryPreviews {
    const val DEFAULT_PAGE_SIZE = 40
    const val MAX_THUMB_EDGE_PX = 512

    private var pageIndex: LocalPageIndex = SpiderDenLocalPageIndex

    internal fun setPageIndexForTest(index: LocalPageIndex?) {
        pageIndex = index ?: SpiderDenLocalPageIndex
    }

    suspend fun loadPage(
        gid: Long,
        page: Int = 0,
        pageSize: Int = DEFAULT_PAGE_SIZE,
    ): LocalPreviewPage? = withIOContext {
        if (page < 0 || pageSize <= 0) return@withIOContext null
        val allPages = pageIndex.listSortedPages(gid) ?: return@withIOContext null
        if (allPages.isEmpty()) return@withIOContext null
        val totalCount = allPages.size
        val totalPages = (totalCount + pageSize - 1) / pageSize
        if (page >= totalPages) return@withIOContext null
        val start = page * pageSize
        val end = (start + pageSize).coerceAtMost(totalCount)
        val previews = allPages.subList(start, end).map { entry ->
            GalleryPreview(
                imageKey = getLocalPreviewKey(gid, entry.position),
                imageUrl = entry.uriString,
                pageUrl = null,
                position = entry.position,
                isLocalSource = true,
            )
        }
        LocalPreviewPage(
            gid = gid,
            previews = previews,
            page = page,
            totalPages = totalPages,
            totalCount = totalCount,
        )
    }

    fun loadInto(
        preview: GalleryPreview,
        view: LoadImageView,
        crossfade: Boolean = false,
        hardware: Boolean = true,
    ) {
        if (preview.isLocalSource) {
            val key = preview.imageKey ?: return
            val url = preview.imageUrl ?: return
            view.resetClip()
            view.load(
                key = key,
                url = url,
                crossfade = crossfade,
                hardware = true,
                maxTargetSizePx = MAX_THUMB_EDGE_PX,
            )
        } else {
            view.setClip(preview.offsetX, preview.offsetY, preview.clipWidth, preview.clipHeight)
            view.load(
                key = preview.imageKey!!,
                url = preview.imageUrl!!,
                crossfade = crossfade,
                hardware = hardware,
            )
        }
    }

    fun invalidate(gid: Long) {
        pageIndex.invalidate(gid)
    }

    fun naturalCompare(a: String, b: String): Int {
        var ia = 0
        var ib = 0
        val na = a.length
        val nb = b.length
        while (ia < na && ib < nb) {
            val ca = a[ia]
            val cb = b[ib]
            if (ca.isDigit() && cb.isDigit()) {
                val startA = ia
                while (ia < na && a[ia].isDigit()) ia++
                val startB = ib
                while (ib < nb && b[ib].isDigit()) ib++
                val numA = a.substring(startA, ia).trimStart('0')
                val numB = b.substring(startB, ib).trimStart('0')
                if (numA.length != numB.length) return numA.length.compareTo(numB.length)
                val cmp = numA.compareTo(numB)
                if (cmp != 0) return cmp
                val rawLenCmp = (ia - startA).compareTo(ib - startB)
                if (rawLenCmp != 0) return rawLenCmp
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                ia++
                ib++
            }
        }
        return na.compareTo(nb)
    }
}
