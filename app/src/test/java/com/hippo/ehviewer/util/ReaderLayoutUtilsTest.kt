package com.hippo.ehviewer.util

import com.hippo.glgallery.GalleryView
import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderLayoutUtilsTest {
    @Test
    fun webtoonDefaultsToTopToBottomRegardlessOfReadingDirection() {
        assertEquals(
            GalleryView.LAYOUT_TOP_TO_BOTTOM,
            ReaderLayoutUtils.resolveLayoutMode(
                isWebtoon = true,
                defaultReadingDirection = GalleryView.LAYOUT_RIGHT_TO_LEFT,
            ),
        )
        assertEquals(
            GalleryView.LAYOUT_TOP_TO_BOTTOM,
            ReaderLayoutUtils.resolveLayoutMode(
                isWebtoon = true,
                defaultReadingDirection = GalleryView.LAYOUT_LEFT_TO_RIGHT,
            ),
        )
    }

    @Test
    fun nonWebtoonUsesConfiguredReadingDirection() {
        assertEquals(
            GalleryView.LAYOUT_RIGHT_TO_LEFT,
            ReaderLayoutUtils.resolveLayoutMode(
                isWebtoon = false,
                defaultReadingDirection = GalleryView.LAYOUT_RIGHT_TO_LEFT,
            ),
        )
        assertEquals(
            GalleryView.LAYOUT_LEFT_TO_RIGHT,
            ReaderLayoutUtils.resolveLayoutMode(
                isWebtoon = false,
                defaultReadingDirection = GalleryView.LAYOUT_LEFT_TO_RIGHT,
            ),
        )
    }

    @Test
    fun userLayoutOverrideTakesPrecedenceForWebtoon() {
        assertEquals(
            GalleryView.LAYOUT_LEFT_TO_RIGHT,
            ReaderLayoutUtils.resolveLayoutMode(
                isWebtoon = true,
                defaultReadingDirection = GalleryView.LAYOUT_RIGHT_TO_LEFT,
                userLayoutMode = GalleryView.LAYOUT_LEFT_TO_RIGHT,
            ),
        )
    }
}
