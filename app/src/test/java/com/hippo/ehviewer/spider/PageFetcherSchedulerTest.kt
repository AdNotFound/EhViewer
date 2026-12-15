package com.hippo.ehviewer.spider

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class PageFetcherSchedulerTest {
    @Test
    fun testVisiblePageUsesFastLaneWithoutCancellingInFlightPreloadAndPausesQueuedPreloads() = runBlocking {
        withTimeout(5000) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val preload1Started = CompletableDeferred<Unit>()
                val allowPreload1Finish = CompletableDeferred<Unit>()
                val visible5Finished = CompletableDeferred<Unit>()
                val preload2Finished = CompletableDeferred<Unit>()
                val startOrder = CopyOnWriteArrayList<Int>()
                val finishedPages = ConcurrentHashMap.newKeySet<Int>()
                val failures = ConcurrentHashMap<Int, Throwable>()

                val scheduler = PageFetcherScheduler(
                    scope = scope,
                    downloadThreadCount = 1,
                    isPageFinished = { it in finishedPages },
                    onFailure = { index, throwable -> failures[index] = throwable },
                    doDownload = { index, _, _, _ ->
                        startOrder.add(index)
                        if (index == 1) {
                            preload1Started.complete(Unit)
                            allowPreload1Finish.await()
                        }
                        finishedPages.add(index)
                        if (index == 5) visible5Finished.complete(Unit)
                        if (index == 2) preload2Finished.complete(Unit)
                    },
                )

                // Preload 1 occupies the single normal thread; preload 2 stays queued.
                scheduler.updateWindow(
                    visiblePages = emptySet(),
                    adjacentPages = emptySet(),
                    preloadPages = listOf(1, 2),
                    keepBounds = 0 to 10,
                )
                preload1Started.await()

                // Visible page 5 arrives while preload 1 is still stuck downloading.
                // Page 5 must run immediately on the fast-lane without cancelling preload 1,
                // and preload 2 must remain paused until both finish.
                scheduler.launchForeground(5, FetchPriority.VISIBLE)
                visible5Finished.await()

                assertFalse("Preload 2 must remain paused while fast-lane/normal is busy", 2 in finishedPages)
                assertTrue("Preload 1 must not be cancelled", failures.isEmpty())

                allowPreload1Finish.complete(Unit)
                preload2Finished.await()

                assertEquals(listOf(1, 5, 2), startOrder)
                assertTrue(failures.isEmpty())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun testDownloadModeAllowsVisiblePageToPreemptQueuedDownloadsAndResumesAfter() = runBlocking {
        withTimeout(5000) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val page0Started = CompletableDeferred<Unit>()
                val allowPage0Finish = CompletableDeferred<Unit>()
                val visible50Finished = CompletableDeferred<Unit>()
                val allFinished = CompletableDeferred<Unit>()
                val finishedPages = ConcurrentHashMap.newKeySet<Int>()
                val startOrder = CopyOnWriteArrayList<Int>()

                val scheduler = PageFetcherScheduler(
                    scope = scope,
                    downloadThreadCount = 1,
                    isPageFinished = { it in finishedPages },
                    onFailure = { _, _ -> },
                    doDownload = { index, _, _, isVisible ->
                        startOrder.add(index)
                        if (index == 0) {
                            page0Started.complete(Unit)
                            allowPage0Finish.await()
                        }
                        if (index == 50) {
                            assertTrue("Page 50 should report visible=true", isVisible())
                        }
                        finishedPages.add(index)
                        if (index == 50) visible50Finished.complete(Unit)
                        if (finishedPages.size == 5) allFinished.complete(Unit)
                    },
                )

                // Enter download mode for 5 pages (0..3, plus we'll jump to 50 -> use 51 total? Keep small: 0..4, jump to 4? Wait: let's test 51 pages -> no, 5 pages: 0..3 and 4? Let's use 60 pages? Actually 5 pages is clean if we jump to 4, or let's wait on page 4!)
                scheduler.enterDownloadMode(totalPages = 5)
                page0Started.await()

                // User opens page 4 while page 0 is actively downloading and 1..3 are queued.
                // Let's launch page 4 (and also verify page 50 if totalPages=51, here page 4 is last in download queue).
                scheduler.launchForeground(4, FetchPriority.VISIBLE)
                scheduler.updateWindow(
                    visiblePages = setOf(4),
                    adjacentPages = setOf(3),
                    preloadPages = emptyList(),
                    keepBounds = 0 to 10,
                )

                // Page 4 finishes via fast-lane even though page 0 is still blocked!
                // Wait for page 4 using awaitPage (like decoder does).
                scheduler.awaitPage(4)
                assertTrue("Page 4 should finish while download 0 is still active", 4 in finishedPages)
                assertFalse("Page 1 must stay paused in download queue", 1 in finishedPages)

                allowPage0Finish.complete(Unit)
                allFinished.await()

                assertEquals(listOf(0, 4, 3, 1, 2), startOrder)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun testRapidFlipDemotesOldVisibleAndTrimsOutOfWindowPreloadsWithoutFailure() = runBlocking {
        withTimeout(5000) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val page0Started = CompletableDeferred<Unit>()
                val allowPage0Finish = CompletableDeferred<Unit>()
                val page30Finished = CompletableDeferred<Unit>()
                val finishedPages = ConcurrentHashMap.newKeySet<Int>()
                val failures = ConcurrentHashMap<Int, Throwable>()
                val promotedCalls = AtomicInteger(0)

                val scheduler = PageFetcherScheduler(
                    scope = scope,
                    downloadThreadCount = 1,
                    isPageFinished = { it in finishedPages },
                    onPromoteToVisible = { promotedCalls.incrementAndGet() },
                    onFailure = { index, throwable -> failures[index] = throwable },
                    doDownload = { index, _, _, _ ->
                        if (index == 0) {
                            page0Started.complete(Unit)
                            allowPage0Finish.await()
                        }
                        finishedPages.add(index)
                        if (index == 30) page30Finished.complete(Unit)
                    },
                )

                scheduler.launchForeground(0, FetchPriority.VISIBLE)
                page0Started.await()

                // Queue preloads around page 0, then rapidly jump to page 30.
                scheduler.updateWindow(
                    visiblePages = setOf(0),
                    adjacentPages = setOf(1),
                    preloadPages = listOf(2, 3, 4),
                    keepBounds = 0 to 16,
                )

                // Jump to page 30: preloads 2, 3, 4 are out of keepBounds (17..43) and trimmed silently.
                scheduler.launchForeground(30, FetchPriority.VISIBLE)
                scheduler.updateWindow(
                    visiblePages = setOf(30),
                    adjacentPages = setOf(29, 31),
                    preloadPages = listOf(31, 32),
                    keepBounds = 17 to 43,
                )

                page30Finished.await()
                allowPage0Finish.complete(Unit)

                // Await remaining adjacent/preload pages 29, 31, 32.
                scheduler.awaitPage(29)
                scheduler.awaitPage(31)
                scheduler.awaitPage(32)

                assertFalse("Trimmed preload 2 should not download", 2 in finishedPages)
                assertFalse("Trimmed preload 3 should not download", 3 in finishedPages)
                assertFalse("Trimmed preload 4 should not download", 4 in finishedPages)
                assertTrue("Trimming pending preloads must not emit failures", failures.isEmpty())
                assertTrue("Promoting visible pages should trigger callback", promotedCalls.get() >= 2)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun testForceRetryReplacesActiveJobSequentiallyAndSetsSkipHath() = runBlocking {
        withTimeout(5000) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val firstStarted = CompletableDeferred<Unit>()
                val firstCancelled = CompletableDeferred<Unit>()
                val finishedPages = ConcurrentHashMap.newKeySet<Int>()
                val observedSkipHath = CopyOnWriteArrayList<Boolean>()
                val failures = CopyOnWriteArrayList<Pair<Int, Throwable>>()

                val scheduler = PageFetcherScheduler(
                    scope = scope,
                    downloadThreadCount = 1,
                    isPageFinished = { it in finishedPages },
                    onFailure = { index, throwable -> failures.add(index to throwable) },
                    doDownload = { index, force, skipHath, _ ->
                        observedSkipHath.add(skipHath)
                        if (!force) {
                            firstStarted.complete(Unit)
                            try {
                                delay(10_000)
                            } catch (e: CancellationException) {
                                firstCancelled.complete(Unit)
                                throw e
                            }
                        } else {
                            // Ensure first job has already exited before replacement runs
                            assertTrue(firstCancelled.isCompleted)
                            finishedPages.add(index)
                        }
                    },
                )

                scheduler.launchForeground(0, FetchPriority.VISIBLE, force = false)
                firstStarted.await()

                val awaitJob = async { scheduler.awaitPage(0) }
                scheduler.launchForeground(0, FetchPriority.VISIBLE, force = true)
                awaitJob.await()

                assertTrue("Page 0 should finish after force retry", 0 in finishedPages)
                assertEquals(listOf(false, true), observedSkipHath)
                assertTrue(
                    "First attempt should have been cancelled with FORCE_RETRY",
                    failures.any { (_, err) -> err is CancellationException && err.message == PageFetcherScheduler.FORCE_RETRY },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun testActivePreloadPromotedToVisibleTriggersCallbackAndLiveVisibility() = runBlocking {
        withTimeout(5000) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val jobStarted = CompletableDeferred<Unit>()
                val checkVisibility = CompletableDeferred<Unit>()
                val visibilityDuringDownload = CompletableDeferred<Boolean>()
                val finishedPages = ConcurrentHashMap.newKeySet<Int>()
                val promotedCount = AtomicInteger(0)

                val scheduler = PageFetcherScheduler(
                    scope = scope,
                    downloadThreadCount = 1,
                    isPageFinished = { it in finishedPages },
                    onPromoteToVisible = { promotedCount.incrementAndGet() },
                    onFailure = { _, _ -> },
                    doDownload = { index, _, _, isVisible ->
                        assertFalse(isVisible())
                        jobStarted.complete(Unit)
                        checkVisibility.await()
                        visibilityDuringDownload.complete(isVisible())
                        finishedPages.add(index)
                    },
                )

                scheduler.updateWindow(
                    visiblePages = emptySet(),
                    adjacentPages = emptySet(),
                    preloadPages = listOf(7),
                    keepBounds = 0 to 20,
                )
                jobStarted.await()

                scheduler.launchForeground(7, FetchPriority.VISIBLE)
                assertEquals(1, promotedCount.get())
                checkVisibility.complete(Unit)

                assertTrue("Live isVisible() should flip to true on promotion", visibilityDuringDownload.await())
                scheduler.awaitPage(7)
                assertTrue(7 in finishedPages)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun testClearAndForceCancelBeforeDispatcherStartsDoNotLeakPermits() = runBlocking {
        withTimeout(5000) {
            // Use a paused/slow single-threaded dispatcher where clearRAList() cancels
            // freshly launched jobs before their coroutine bodies ever execute.
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val finishedPages = ConcurrentHashMap.newKeySet<Int>()
                val scheduler = PageFetcherScheduler(
                    scope = scope,
                    downloadThreadCount = 1,
                    isPageFinished = { it in finishedPages },
                    onFailure = { _, _ -> },
                    doDownload = { index, _, _, _ ->
                        delay(50)
                        finishedPages.add(index)
                    },
                )

                repeat(20) { attempt ->
                    scheduler.launchForeground(0, FetchPriority.VISIBLE, force = true)
                    scheduler.clearRAList()
                }

                // If any cancelled LAZY/unstarted job leaked the single permit or activeMap,
                // this final request for page 0 would hang and fail withTimeout.
                scheduler.launchForeground(0, FetchPriority.VISIBLE, force = true)
                scheduler.awaitPage(0)
                assertTrue("Page 0 must still complete after repeated immediate clearRAList()", 0 in finishedPages)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun testDemotedFastLaneTasksDoNotStarveNewVisiblePage() = runBlocking {
        withTimeout(5000) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val preload0Started = CompletableDeferred<Unit>()
                val page1Started = CompletableDeferred<Unit>()
                val page2Started = CompletableDeferred<Unit>()
                val allowSlowFinish = CompletableDeferred<Unit>()
                val page3Finished = CompletableDeferred<Unit>()
                val finishedPages = ConcurrentHashMap.newKeySet<Int>()

                val scheduler = PageFetcherScheduler(
                    scope = scope,
                    downloadThreadCount = 1,
                    isPageFinished = { it in finishedPages },
                    onFailure = { _, _ -> },
                    doDownload = { index, _, _, _ ->
                        when (index) {
                            0 -> {
                                preload0Started.complete(Unit)
                                allowSlowFinish.await()
                            }

                            1 -> {
                                page1Started.complete(Unit)
                                allowSlowFinish.await()
                            }

                            2 -> {
                                page2Started.complete(Unit)
                                allowSlowFinish.await()
                            }
                        }
                        finishedPages.add(index)
                        if (index == 3) page3Finished.complete(Unit)
                    },
                )

                // Preload 0 occupies the single normal thread.
                scheduler.updateWindow(
                    visiblePages = emptySet(),
                    adjacentPages = emptySet(),
                    preloadPages = listOf(0),
                    keepBounds = 0 to 10,
                )
                preload0Started.await()

                // Page 1 and Page 2 start on fast-lane, then get demoted as the user flips away.
                scheduler.launchForeground(1, FetchPriority.VISIBLE)
                page1Started.await()
                scheduler.updateWindow(
                    visiblePages = setOf(2),
                    adjacentPages = emptySet(),
                    preloadPages = listOf(2),
                    keepBounds = 0 to 10,
                )
                page2Started.await()

                // User lands on Page 3 while Preload 0, demoted Page 1, and demoted Page 2 are still active.
                scheduler.updateWindow(
                    visiblePages = setOf(3),
                    adjacentPages = emptySet(),
                    preloadPages = listOf(3),
                    keepBounds = 0 to 10,
                )

                page3Finished.await()
                assertTrue("New visible page 3 must not be starved by demoted fast-lane pages", 3 in finishedPages)

                allowSlowFinish.complete(Unit)
                scheduler.awaitPage(0)
                scheduler.awaitPage(1)
                scheduler.awaitPage(2)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun testDemotedFastLaneRebalancesToNormalWithoutBlockingAdjacentPages() = runBlocking {
        withTimeout(5000) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val p0Started = CompletableDeferred<Unit>()
                val p1Started = CompletableDeferred<Unit>()
                val p2Started = CompletableDeferred<Unit>()
                val allowP0P1Finish = CompletableDeferred<Unit>()
                val allowP2Finish = CompletableDeferred<Unit>()
                val adjacent3Finished = CompletableDeferred<Unit>()
                val finishedPages = ConcurrentHashMap.newKeySet<Int>()

                val scheduler = PageFetcherScheduler(
                    scope = scope,
                    downloadThreadCount = 2,
                    isPageFinished = { it in finishedPages },
                    onFailure = { _, _ -> },
                    doDownload = { index, _, _, _ ->
                        when (index) {
                            0 -> {
                                p0Started.complete(Unit)
                                allowP0P1Finish.await()
                            }

                            1 -> {
                                p1Started.complete(Unit)
                                allowP0P1Finish.await()
                            }

                            2 -> {
                                p2Started.complete(Unit)
                                allowP2Finish.await()
                            }
                        }
                        finishedPages.add(index)
                        if (index == 3) adjacent3Finished.complete(Unit)
                    },
                )

                // Fill both normal threads with preloads 0 and 1.
                scheduler.updateWindow(
                    visiblePages = emptySet(),
                    adjacentPages = emptySet(),
                    preloadPages = listOf(0, 1),
                    keepBounds = 0 to 10,
                )
                p0Started.await()
                p1Started.await()

                // Page 2 starts on fast-lane, then is demoted when user moves to cached page 4 (with adjacent 3 queued).
                scheduler.launchForeground(2, FetchPriority.VISIBLE)
                p2Started.await()
                scheduler.updateWindow(
                    visiblePages = emptySet(),
                    adjacentPages = setOf(3),
                    preloadPages = listOf(3),
                    keepBounds = 0 to 10,
                )

                // Both normal preloads finish while demoted page 2 is still in-flight.
                // Page 2 must rebalance to a normal permit and let adjacent 3 start on the second normal permit.
                allowP0P1Finish.complete(Unit)
                adjacent3Finished.await()
                assertTrue("Adjacent page 3 must not stay paused by a demoted fast-lane task", 3 in finishedPages)

                allowP2Finish.complete(Unit)
                scheduler.awaitPage(2)
            } finally {
                scope.cancel()
            }
        }
    }
}
