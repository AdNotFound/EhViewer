package com.hippo.ehviewer.spider

import com.hippo.ehviewer.client.data.GalleryPreview
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbnailAdScannerTest {
    @Test
    fun testCancelledScanDoesNotRemoveReplacement() = runBlocking {
        withTimeout(5000) {
            val started = CompletableDeferred<Unit>()
            val cancelling = CompletableDeferred<Unit>()
            val finishCleanup = CompletableDeferred<Unit>()
            val replacementStarted = CompletableDeferred<Unit>()
            val gid = 98765L
            var replacement: Job? = null
            var duplicate: Job? = null
            val first = ThumbnailAdScanner.launchScan(gid) {
                try {
                    started.complete(Unit)
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        cancelling.complete(Unit)
                        finishCleanup.await()
                    }
                }
            }
            try {
                started.await()
                first.cancel()
                cancelling.await()
                replacement = ThumbnailAdScanner.launchScan(gid) {
                    replacementStarted.complete(Unit)
                    awaitCancellation()
                }
                replacementStarted.await()
                finishCleanup.complete(Unit)
                first.join()
                duplicate = ThumbnailAdScanner.launchScan(gid) { awaitCancellation() }
                assertSame(replacement, duplicate)
            } finally {
                finishCleanup.complete(Unit)
                first.cancelAndJoin()
                replacement?.cancelAndJoin()
                duplicate?.cancelAndJoin()
            }
        }
    }

    @Test
    fun testTailScanIndicesAreAscendingAndSkipBlockedAndBypassed() {
        assertEquals(
            listOf(90, 91, 93, 94, 96, 97, 98, 99),
            ThumbnailAdScanner.tailScanIndices(
                totalPages = 100,
                blockedPages = setOf(92),
                bypassedPages = setOf(95),
            ),
        )
        assertEquals(
            listOf(0, 1, 2),
            ThumbnailAdScanner.tailScanIndices(
                totalPages = 3,
                blockedPages = emptySet(),
                bypassedPages = emptySet(),
            ),
        )
    }

    @Test
    fun testTailPagesToBlockFromMarksSubsequentTailPagesAndRespectsBypass() {
        assertEquals(
            listOf(96, 97, 99),
            ThumbnailAdScanner.tailPagesToBlockFrom(
                startAdIndex = 96,
                totalPages = 100,
                bypassedPages = setOf(98),
            ),
        )
        // Candidate before tail window only blocks itself.
        assertEquals(
            listOf(89),
            ThumbnailAdScanner.tailPagesToBlockFrom(
                startAdIndex = 89,
                totalPages = 100,
                bypassedPages = emptySet(),
            ),
        )
        assertEquals(
            emptyList<Int>(),
            ThumbnailAdScanner.tailPagesToBlockFrom(
                startAdIndex = 100,
                totalPages = 100,
                bypassedPages = emptySet(),
            ),
        )
    }

    @Test
    fun testClipBoundsValidation() {
        val normalPreview = GalleryPreview(
            position = 9,
            imageUrl = "https://ehgt.org/t/sprite.jpg",
            offsetX = 100,
            offsetY = 0,
            clipWidth = 100,
            clipHeight = 140,
        )
        assertTrue(normalPreview.hasClipAspect())
        assertEquals(100, normalPreview.clipWidth)
        assertEquals(140, normalPreview.clipHeight)

        val largePreview = GalleryPreview(
            position = 9,
            imageUrl = "https://ehgt.org/t/large.jpg",
            previewWidth = 250,
            previewHeight = 350,
        )
        assertFalse(largePreview.hasClipAspect())
        assertTrue(largePreview.hasPreviewAspect())
    }

    @Test
    fun testCanClipValidation() {
        val validPreview = GalleryPreview(
            imageUrl = "https://ehgt.org/t/sprite.jpg",
            offsetX = 100,
            offsetY = 50,
            clipWidth = 100,
            clipHeight = 140,
        )
        assertTrue(ThumbnailAdScanner.canClip(validPreview, 300, 300))

        // Negative offset X
        val negXPreview = GalleryPreview(
            imageUrl = "https://ehgt.org/t/sprite.jpg",
            offsetX = -1,
            offsetY = 0,
            clipWidth = 100,
            clipHeight = 140,
        )
        assertFalse(ThumbnailAdScanner.canClip(negXPreview, 300, 300))

        // Negative offset Y
        val negYPreview = GalleryPreview(
            imageUrl = "https://ehgt.org/t/sprite.jpg",
            offsetX = 0,
            offsetY = -1,
            clipWidth = 100,
            clipHeight = 140,
        )
        assertFalse(ThumbnailAdScanner.canClip(negYPreview, 300, 300))

        // Out of bounds width
        val outOfBoundsWidthPreview = GalleryPreview(
            imageUrl = "https://ehgt.org/t/sprite.jpg",
            offsetX = 250,
            offsetY = 0,
            clipWidth = 100,
            clipHeight = 140,
        )
        assertFalse(ThumbnailAdScanner.canClip(outOfBoundsWidthPreview, 300, 300))

        // Out of bounds height
        val outOfBoundsHeightPreview = GalleryPreview(
            imageUrl = "https://ehgt.org/t/sprite.jpg",
            offsetX = 0,
            offsetY = 200,
            clipWidth = 100,
            clipHeight = 140,
        )
        assertFalse(ThumbnailAdScanner.canClip(outOfBoundsHeightPreview, 300, 300))

        // Exact edge boundary (touching right and bottom edges)
        val edgePreview = GalleryPreview(
            imageUrl = "https://ehgt.org/t/sprite.jpg",
            offsetX = 200,
            offsetY = 160,
            clipWidth = 100,
            clipHeight = 140,
        )
        assertTrue(ThumbnailAdScanner.canClip(edgePreview, 300, 300))

        val overflowXPreview = GalleryPreview(
            imageUrl = "https://ehgt.org/t/sprite.jpg",
            offsetX = Int.MAX_VALUE - 5,
            offsetY = 0,
            clipWidth = 10,
            clipHeight = 140,
        )
        assertFalse(ThumbnailAdScanner.canClip(overflowXPreview, 300, 300))

        val overflowYPreview = GalleryPreview(
            imageUrl = "https://ehgt.org/t/sprite.jpg",
            offsetX = 0,
            offsetY = Int.MAX_VALUE - 5,
            clipWidth = 100,
            clipHeight = 10,
        )
        assertFalse(ThumbnailAdScanner.canClip(overflowYPreview, 300, 300))

        // Non-positive clip width or height
        val zeroWidthPreview = GalleryPreview(
            imageUrl = "https://ehgt.org/t/sprite.jpg",
            offsetX = 0,
            offsetY = 0,
            clipWidth = 0,
            clipHeight = 140,
        )
        assertFalse(ThumbnailAdScanner.canClip(zeroWidthPreview, 300, 300))

        val negHeightPreview = GalleryPreview(
            imageUrl = "https://ehgt.org/t/sprite.jpg",
            offsetX = 0,
            offsetY = 0,
            clipWidth = 100,
            clipHeight = -10,
        )
        assertFalse(ThumbnailAdScanner.canClip(negHeightPreview, 300, 300))

        // Large preview without clip aspect
        val largePreview = GalleryPreview(
            imageUrl = "https://ehgt.org/t/large.jpg",
            previewWidth = 250,
            previewHeight = 350,
        )
        assertFalse(ThumbnailAdScanner.canClip(largePreview, 250, 350))
    }

    @Test
    fun testRealSpriteSheetSlicesValidation() {
        val spriteWidth = 800
        val spriteHeight = 300
        val sliceWidth = 200
        val sliceHeight = 300

        for (i in 0 until 4) {
            val preview = GalleryPreview(
                position = i,
                imageUrl = "https://praogxqcch.hath.network/c2/eaynqvk7kp1xud19i9/4261608-1.webp",
                offsetX = i * sliceWidth,
                offsetY = 0,
                clipWidth = sliceWidth,
                clipHeight = sliceHeight,
            )
            assertTrue(preview.hasClipAspect())
            assertTrue("Slice $i should be valid to clip from sprite", ThumbnailAdScanner.canClip(preview, spriteWidth, spriteHeight))
        }

        // 5th slice (out of bounds)
        val outOfBoundsPreview = GalleryPreview(
            position = 4,
            imageUrl = "https://praogxqcch.hath.network/c2/eaynqvk7kp1xud19i9/4261608-1.webp",
            offsetX = 4 * sliceWidth,
            offsetY = 0,
            clipWidth = sliceWidth,
            clipHeight = sliceHeight,
        )
        assertFalse(ThumbnailAdScanner.canClip(outOfBoundsPreview, spriteWidth, spriteHeight))
    }
}
