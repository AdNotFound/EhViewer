package com.hippo.ehviewer.spider

import com.hippo.ehviewer.client.data.GalleryPreview
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbnailAdScannerTest {
    @Test
    fun testCancellingOneCallerDoesNotCancelSharedScan() = runBlocking {
        withTimeout(5000) {
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            var completed = false
            var duplicateExecuted = false
            val gid = 98766L
            val first = ThumbnailAdScanner.launchScan(gid) {
                started.complete(Unit)
                finish.await()
                completed = true
            }
            started.await()
            val second = ThumbnailAdScanner.launchScan(gid) { duplicateExecuted = true }
            try {
                // A temporary reader can be released while the detail scene still needs the scan.
                first.cancelAndJoin()
                assertFalse("Cancelling one caller must not cancel another caller's scan", second.isCancelled)
                finish.complete(Unit)
                second.join()
                assertTrue(completed)
                assertFalse(duplicateExecuted)
            } finally {
                finish.complete(Unit)
                first.cancelAndJoin()
                second.cancelAndJoin()
            }
        }
    }

    @Test
    fun testCancelledScanDoesNotRemoveReplacement() = runBlocking {
        withTimeout(5000) {
            val started = CompletableDeferred<Job>()
            val cancelling = CompletableDeferred<Unit>()
            val finishCleanup = CompletableDeferred<Unit>()
            val replacementStarted = CompletableDeferred<Unit>()
            val finishReplacement = CompletableDeferred<Unit>()
            val gid = 98765L
            var duplicateExecuted = false
            var replacement: Job? = null
            var duplicate: Job? = null
            val first = ThumbnailAdScanner.launchScan(gid) {
                try {
                    started.complete(currentCoroutineContext().job)
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        cancelling.complete(Unit)
                        finishCleanup.await()
                    }
                }
            }
            try {
                // Cancel the worker itself, rather than one caller's wait.
                started.await().cancel()
                cancelling.await()
                replacement = ThumbnailAdScanner.launchScan(gid) {
                    replacementStarted.complete(Unit)
                    finishReplacement.await()
                }
                replacementStarted.await()
                finishCleanup.complete(Unit)
                first.join()
                duplicate = ThumbnailAdScanner.launchScan(gid) { duplicateExecuted = true }
                finishReplacement.complete(Unit)
                replacement.join()
                duplicate.join()
                assertFalse(duplicateExecuted)
            } finally {
                finishCleanup.complete(Unit)
                finishReplacement.complete(Unit)
                started.await().cancelAndJoin()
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
            listOf(1, 2),
            ThumbnailAdScanner.tailScanIndices(
                totalPages = 3,
                blockedPages = emptySet(),
                bypassedPages = emptySet(),
            ),
        )
    }

    @Test
    fun testTailPagesToBlockFromRequiresConsecutiveHitsToCascade() {
        // Isolated single hit in tail window only blocks itself.
        assertEquals(
            listOf(96),
            ThumbnailAdScanner.tailPagesToBlockFrom(
                startAdIndex = 96,
                totalPages = 100,
                bypassedPages = setOf(98),
            ),
        )
        // Consecutive hit with previous blocked page in tail window cascades and respects bypass.
        assertEquals(
            listOf(95, 96, 97, 99),
            ThumbnailAdScanner.tailPagesToBlockFrom(
                startAdIndex = 96,
                totalPages = 100,
                bypassedPages = setOf(98),
                existingBlocked = setOf(95),
            ),
        )
        // Consecutive hit with next blocked page in tail window cascades and respects bypass.
        assertEquals(
            listOf(96, 97, 99),
            ThumbnailAdScanner.tailPagesToBlockFrom(
                startAdIndex = 96,
                totalPages = 100,
                bypassedPages = setOf(98),
                existingBlocked = setOf(97),
            ),
        )
        // Adjacent page before tail window (89 + 90) does not trigger tail cascade.
        assertEquals(
            listOf(90),
            ThumbnailAdScanner.tailPagesToBlockFrom(
                startAdIndex = 90,
                totalPages = 100,
                bypassedPages = emptySet(),
                existingBlocked = setOf(89),
            ),
        )
        // Bypassed adjacent page does not form a consecutive pair.
        assertEquals(
            listOf(96),
            ThumbnailAdScanner.tailPagesToBlockFrom(
                startAdIndex = 96,
                totalPages = 100,
                bypassedPages = setOf(95),
                existingBlocked = setOf(95),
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
    fun testResolveTailPagesToBlockHandlesNonConsecutiveAndConsecutiveHits() {
        // Non-consecutive hits in tail window only block the hit pages themselves.
        assertEquals(
            listOf(92, 95),
            ThumbnailAdScanner.resolveTailPagesToBlock(
                hitIndices = setOf(92, 95),
                existingBlocked = emptySet(),
                totalPages = 100,
                bypassedPages = emptySet(),
            ),
        )
        // Earlier isolated hit plus later consecutive pair keeps the isolated hit and cascades from the pair.
        assertEquals(
            listOf(92, 95, 96, 97, 99),
            ThumbnailAdScanner.resolveTailPagesToBlock(
                hitIndices = setOf(92, 95, 96),
                existingBlocked = emptySet(),
                totalPages = 100,
                bypassedPages = setOf(98),
            ),
        )
        // Unrelated existing consecutive pair does not cascade when new hit is isolated.
        assertEquals(
            listOf(95),
            ThumbnailAdScanner.resolveTailPagesToBlock(
                hitIndices = setOf(95),
                existingBlocked = setOf(90, 91),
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

    @Test
    fun testInferInitialPreviewPerPageRespectsCachedFirstPageCount() {
        val emptyMap = emptyMap<Int, GalleryPreview>()
        assertEquals(40, ThumbnailAdScanner.inferInitialPreviewPerPage(0, emptyMap))
        assertEquals(20, ThumbnailAdScanner.inferInitialPreviewPerPage(20, emptyMap))

        val cached20 = (0 until 20).associateWith { GalleryPreview(position = it) }
        assertEquals(20, ThumbnailAdScanner.inferInitialPreviewPerPage(40, cached20))

        val cached40 = (0 until 40).associateWith { GalleryPreview(position = it) }
        assertEquals(40, ThumbnailAdScanner.inferInitialPreviewPerPage(40, cached40))
    }

    @Test
    fun testShouldUpdatePreviewPerPageIgnoresPartialLastPage() {
        // Non-last page with size 20 updates assumed ppp=40 to 20.
        assertTrue(
            ThumbnailAdScanner.shouldUpdatePreviewPerPage(
                previewPage = 0,
                totalPreviewPages = 3,
                actualSize = 20,
                currentPpp = 40,
            ),
        )

        // Partial last page (e.g. 5 items out of 45) must NOT corrupt ppp=40 to 5.
        assertFalse(
            ThumbnailAdScanner.shouldUpdatePreviewPerPage(
                previewPage = 1,
                totalPreviewPages = 2,
                actualSize = 5,
                currentPpp = 40,
            ),
        )

        // Matching size or empty page does not trigger an update.
        assertFalse(
            ThumbnailAdScanner.shouldUpdatePreviewPerPage(
                previewPage = 0,
                totalPreviewPages = 3,
                actualSize = 40,
                currentPpp = 40,
            ),
        )
        assertFalse(
            ThumbnailAdScanner.shouldUpdatePreviewPerPage(
                previewPage = 0,
                totalPreviewPages = 3,
                actualSize = 0,
                currentPpp = 40,
            ),
        )
    }
}
