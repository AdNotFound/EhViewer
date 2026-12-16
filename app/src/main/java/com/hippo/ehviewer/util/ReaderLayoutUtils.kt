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
