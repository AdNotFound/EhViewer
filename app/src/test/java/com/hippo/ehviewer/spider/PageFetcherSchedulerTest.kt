package com.hippo.ehviewer.spider

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap

class PageFetcherSchedulerTest {
    @Test
    fun testForegroundRequestAfterPreloadIsNotCancelledBySubsequentPreloadCancel() = runBlocking {
        withTimeout(5000) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val page0Started = CompletableDeferred<Unit>()
                val allowPage0Finish = CompletableDeferred<Unit>()
                val page1Finished = CompletableDeferred<Unit>()
                val finishedPages = ConcurrentHashMap.newKeySet<Int>()
                val unexpectedFailures = ConcurrentHashMap<Int, Throwable>()

                val scheduler = PageFetcherScheduler(
                    scope = scope,
                    downloadThreadCount = 1,
                    isPageFinished = { it in finishedPages },
                    onWaitDownload = {},
                    onFailure = { index, throwable ->
                        val isExpectedPreempt = throwable is CancellationException &&
                            throwable.message == PageFetcherScheduler.PREEMPTED_BY_FOREGROUND
                        if (!isExpectedPreempt) {
                            unexpectedFailures[index] = throwable
                            if (index == 1) {
                                page1Finished.completeExceptionally(throwable)
                            }
                        }
                    },
                    doDownload = { index, _, _ ->
                        if (index == 0) {
                            page0Started.complete(Unit)
                            allowPage0Finish.await()
                        }
                        finishedPages.add(index)
                        if (index == 1) {
                            page1Finished.complete(Unit)
                        }
                    },
                )

                // Page 0 holds the only download permit (simulating saturated download threads)
                scheduler.cancelAllWaitingPreloads()
                scheduler.launchForeground(0)
                page0Started.await()

                // Simulate double-page binding in onFill():
                // 1) Page 0 queues preload for page 1..3
                scheduler.updateRAList(listOf(1, 2, 3), cancelBounds = 0 to 15, preload = true)

                // 2) Immediately bind second page (index 1) in foreground
                scheduler.cancelAllWaitingPreloads()
                scheduler.launchForeground(1)

                // Give waiting preloads time to settle, then trigger another foreground request
                delay(50)
                scheduler.cancelAllWaitingPreloads()
                scheduler.launchForeground(2)

                // Release page 0; page 1 must run and finish cleanly
                allowPage0Finish.complete(Unit)
                page1Finished.await()

                assertTrue("Page 1 should finish downloading", 1 in finishedPages)
                assertTrue("Unexpected failures: $unexpectedFailures", unexpectedFailures.isEmpty())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun testWaitingPreloadPromotesToForegroundWithoutCancelAll() = runBlocking {
        withTimeout(5000) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val page0Started = CompletableDeferred<Unit>()
                val allowPage0Finish = CompletableDeferred<Unit>()
                val page1Finished = CompletableDeferred<Unit>()
                val finishedPages = ConcurrentHashMap.newKeySet<Int>()

                val scheduler = PageFetcherScheduler(
                    scope = scope,
                    downloadThreadCount = 1,
                    isPageFinished = { it in finishedPages },
                    onWaitDownload = {},
                    onFailure = { _, _ -> },
                    doDownload = { index, _, _ ->
                        if (index == 0) {
                            page0Started.complete(Unit)
                            allowPage0Finish.await()
                        }
                        finishedPages.add(index)
                        if (index == 1) {
                            page1Finished.complete(Unit)
                        }
                    },
                )

                scheduler.launchForeground(0)
                page0Started.await()

                scheduler.updateRAList(listOf(1, 2), cancelBounds = 0 to 15, preload = true)
                delay(20)
                // Foreground request without calling cancelAllWaitingPreloads first must still promote page 1
                scheduler.launchForeground(1)

                delay(20)
                scheduler.cancelAllWaitingPreloads()
                scheduler.launchForeground(2)

                allowPage0Finish.complete(Unit)
                page1Finished.await()

                assertTrue("Promoted page 1 should finish downloading", 1 in finishedPages)
            } finally {
                scope.cancel()
            }
        }
    }
}
