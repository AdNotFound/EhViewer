package com.hippo.ehviewer.spider

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore

/**
 * Coordinates foreground page requests and background preloads under a bounded
 * download concurrency semaphore without letting preload cancellations drop
 * active foreground requests.
 */
internal class PageFetcherScheduler(
    private val scope: CoroutineScope,
    downloadThreadCount: Int,
    private val isPageFinished: (Int) -> Boolean,
    private val onWaitDownload: (Int) -> Unit,
    private val onFailure: (index: Int, throwable: Throwable) -> Unit,
    private val doDownload: suspend (index: Int, force: Boolean, skipHath: Boolean) -> Unit,
) {
    private val mFetcherJobMap = hashMapOf<Int, Job>()
    private val mSemaphore = Semaphore(downloadThreadCount.coerceAtLeast(1))
    private val mPendingPreloads = mutableSetOf<Job>()

    @Volatile
    var isDownloadMode = false
        private set

    fun cancelAllWaitingPreloads() {
        val jobs = synchronized(mPendingPreloads) { mPendingPreloads.toList() }
        jobs.forEach { it.cancel(CancellationException(PREEMPTED_BY_FOREGROUND)) }
    }

    @Synchronized
    fun enterDownloadMode(totalPages: Int) {
        if (isDownloadMode) return
        updateRAList((0 until totalPages).toList())
        isDownloadMode = true
    }

    fun updateRAList(list: List<Int>, cancelBounds: Pair<Int, Int> = 0 to Int.MAX_VALUE, preload: Boolean = false) {
        if (isDownloadMode) return
        synchronized(mFetcherJobMap) {
            mFetcherJobMap.forEach { (i, job) ->
                if (i < cancelBounds.first || i > cancelBounds.second) {
                    job.cancel()
                }
            }
            list.forEach {
                if (mFetcherJobMap[it]?.isActive != true) {
                    doLaunchDownloadJob(it, false, preload)
                }
            }
        }
    }

    fun clearRAList() {
        synchronized(mFetcherJobMap) {
            mFetcherJobMap.forEach { (_, job) ->
                job.cancel()
            }
            mFetcherJobMap.clear()
        }
    }

    fun launchForeground(index: Int, force: Boolean = false) {
        if (!isDownloadMode) {
            synchronized(mFetcherJobMap) { doLaunchDownloadJob(index, force, preload = false) }
        }
    }

    fun activeJob(index: Int): Job? = synchronized(mFetcherJobMap) { mFetcherJobMap[index] }

    private fun doLaunchDownloadJob(index: Int, force: Boolean, preload: Boolean) {
        if (!force && isPageFinished(index)) return
        val currentJob = mFetcherJobMap[index]
        val isWaitingPreload = currentJob != null && synchronized(mPendingPreloads) { currentJob in mPendingPreloads }
        val skipHath = force && currentJob?.isActive == true
        if (force) {
            currentJob?.cancel(CancellationException(FORCE_RETRY))
        } else if (!preload && isWaitingPreload) {
            // Promote a waiting preload to a foreground request before it can be preempted.
            currentJob.cancel(CancellationException(PREEMPTED_BY_FOREGROUND))
        }
        if (currentJob?.isActive != true || force || (!preload && isWaitingPreload)) {
            val job = scope.launch(start = CoroutineStart.LAZY) {
                onWaitDownload(index)
                runCatching {
                    if (preload) {
                        val selfJob = coroutineContext[Job]!!
                        try {
                            while (!mSemaphore.tryAcquire()) {
                                ensureActive()
                                delay(100)
                            }
                        } finally {
                            synchronized(mPendingPreloads) { mPendingPreloads.remove(selfJob) }
                        }
                    } else {
                        mSemaphore.acquire()
                    }
                    try {
                        doDownload(index, force, skipHath)
                    } finally {
                        mSemaphore.release()
                    }
                }.onFailure {
                    onFailure(index, it)
                    if (it is CancellationException) throw it
                }
            }
            if (preload) {
                synchronized(mPendingPreloads) { mPendingPreloads.add(job) }
                job.invokeOnCompletion {
                    synchronized(mPendingPreloads) { mPendingPreloads.remove(job) }
                }
            }
            mFetcherJobMap[index] = job
            job.start()
        }
    }

    companion object {
        const val FORCE_RETRY = "Force retry"
        const val PREEMPTED_BY_FOREGROUND = "Preempted by foreground request"
    }
}
