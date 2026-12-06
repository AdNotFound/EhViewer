package com.hippo.ehviewer.util

import com.hippo.glgallery.GalleryView

internal object ReaderLayoutUtils {
    /**
     * Resolves the reader layout mode: explicit session override takes precedence,
     * otherwise webtoon-tagged galleries default to vertical scrolling.
     */
    fun resolveLayoutMode(
        isWebtoon: Boolean,
        defaultReadingDirection: Int,
        userLayoutMode: Int? = null,
    ): Int = GalleryView.sanitizeLayoutMode(
        userLayoutMode ?: if (isWebtoon) GalleryView.LAYOUT_TOP_TO_BOTTOM else defaultReadingDirection,
    )
}
