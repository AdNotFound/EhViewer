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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.TreeSet

internal enum class FetchPriority(val rank: Int) {
    VISIBLE(0),
    ADJACENT(1),
    PRELOAD(2),
    DOWNLOAD(3),
}

/**
 * Coordinates visible foreground requests, adjacent page bindings, background preloads,
 * and download-mode tasks in a single lightweight priority queue without spinning up
 * waiting coroutines or cancelling in-flight background transfers.
 */
internal class PageFetcherScheduler(
    private val scope: CoroutineScope,
    downloadThreadCount: Int,
    private val isPageFinished: (Int) -> Boolean,
    private val onPromoteToVisible: () -> Unit = {},
    private val onFailure: (index: Int, throwable: Throwable) -> Unit,
    private val doDownload: suspend (index: Int, force: Boolean, skipHath: Boolean, isVisible: () -> Boolean) -> Unit,
) {
    private val lock = Any()
    private val maxNormalPermits = downloadThreadCount.coerceAtLeast(1)
    private val maxFastLanePermits = 2
    private val maxFastLaneTotalPermits = maxFastLanePermits * 2

    private val pendingMap = hashMapOf<Int, PendingTask>()
    private val pendingTree = TreeSet<PendingTask>(
        compareBy<PendingTask>({ it.priority.rank }, { it.sequence }, { it.index }),
    )
    private val activeMap = hashMapOf<Int, ActiveTask>()
    private val pageWaiters = hashMapOf<Int, CompletableDeferred<Unit>>()

    private var activeNormalCount = 0
    private var activeFastLaneCount = 0
    private var nextSequence = 0L
    private var lastWindowPages: Set<Int> = emptySet()

    @Volatile
    var isDownloadMode = false
        private set

    fun enterDownloadMode(totalPages: Int) {
        val toStart: List<Job>
        synchronized(lock) {
            if (isDownloadMode) return
            isDownloadMode = true
            for (index in 0 until totalPages) {
                if (isPageFinished(index)) continue
                if (index !in pendingMap && index !in activeMap) {
                    insertPendingLocked(
                        PendingTask(
                            index = index,
                            priority = FetchPriority.DOWNLOAD,
                            force = false,
                            skipHath = false,
                            sequence = nextSequence++,
                        ),
                    )
                }
            }
            toStart = dispatchLocked()
        }
        toStart.forEach { it.start() }
    }

    fun exitDownloadMode() {
        val toStart: List<Job>
        synchronized(lock) {
            if (!isDownloadMode) return
            isDownloadMode = false
            lastWindowPages = emptySet()
            val downloadTasks = pendingMap.values.filter { it.priority == FetchPriority.DOWNLOAD }
            for (task in downloadTasks) {
                removePendingLocked(task.index)
            }
            toStart = dispatchLocked()
        }
        toStart.forEach { it.start() }
    }

    fun launchForeground(
        index: Int,
        priority: FetchPriority = FetchPriority.VISIBLE,
        force: Boolean = false,
    ) {
        var promotedToVisible = false
        var toStart: List<Job> = emptyList()
        synchronized(lock) {
            if (!force && isPageFinished(index)) return
            val active = activeMap[index]
            if (force) {
                active?.job?.cancel(CancellationException(FORCE_RETRY))
                val existing = pendingMap[index]
                val newPriority = existing?.let { minPriority(it.priority, priority) } ?: priority
                promotedToVisible = newPriority == FetchPriority.VISIBLE
                upsertPendingLocked(
                    index = index,
                    priority = newPriority,
                    force = true,
                    skipHath = existing?.skipHath == true || active != null,
                )
                recordForegroundWindowPageLocked(index, newPriority)
                toStart = dispatchLocked()
            } else if (active != null) {
                val updated = minPriority(active.priority, priority)
                if (updated != active.priority) {
                    active.priority = updated
                    promotedToVisible = updated == FetchPriority.VISIBLE
                    toStart = dispatchLocked()
                }
            } else {
                val existing = pendingMap[index]
                val newPriority = existing?.let { minPriority(it.priority, priority) } ?: priority
                promotedToVisible = newPriority == FetchPriority.VISIBLE
                upsertPendingLocked(
                    index = index,
                    priority = newPriority,
                    force = existing?.force == true,
                    skipHath = existing?.skipHath == true,
                )
                recordForegroundWindowPageLocked(index, newPriority)
                toStart = dispatchLocked()
            }
        }
        if (promotedToVisible) {
            onPromoteToVisible()
        }
        toStart.forEach { it.start() }
    }

    fun updateWindow(
        visiblePages: Set<Int>,
        adjacentPages: Set<Int>,
        preloadPages: List<Int>,
        keepBounds: Pair<Int, Int>,
    ) {
        var promotedToVisible = false
        val toStart: List<Job>
        synchronized(lock) {
            val preloadSet = preloadPages.toHashSet()
            val fallbackPriority = if (isDownloadMode) FetchPriority.DOWNLOAD else FetchPriority.PRELOAD

            for (active in activeMap.values) {
                val target = classifyWindowPriority(active.index, visiblePages, adjacentPages, preloadSet, fallbackPriority)
                if (target != active.priority) {
                    active.priority = target
                    if (target == FetchPriority.VISIBLE) {
                        promotedToVisible = true
                    }
                }
            }

            val existingPending = if (isDownloadMode) {
                (lastWindowPages + visiblePages + adjacentPages + preloadSet).mapNotNull { pendingMap[it] }
            } else {
                pendingMap.values.toList()
            }
            for (task in existingPending) {
                val idx = task.index
                val target = classifyWindowPriority(idx, visiblePages, adjacentPages, preloadSet, fallbackPriority)
                if (!isDownloadMode && target == fallbackPriority && (idx < keepBounds.first || idx > keepBounds.second)) {
                    removePendingLocked(idx)
                    continue
                }
                if (task.priority != target) {
                    updatePendingPriorityLocked(task, target)
                    if (target == FetchPriority.VISIBLE) {
                        promotedToVisible = true
                    }
                }
            }

            for (idx in preloadPages) {
                if (isPageFinished(idx) || idx in activeMap || idx in pendingMap) continue
                val target = classifyWindowPriority(idx, visiblePages, adjacentPages, preloadSet, FetchPriority.PRELOAD)
                if (target == FetchPriority.VISIBLE) promotedToVisible = true
                insertPendingLocked(
                    PendingTask(
                        index = idx,
                        priority = target,
                        force = false,
                        skipHath = false,
                        sequence = nextSequence++,
                    ),
                )
            }

            lastWindowPages = visiblePages + adjacentPages + preloadSet
            toStart = dispatchLocked()
        }
        if (promotedToVisible) {
            onPromoteToVisible()
        }
        toStart.forEach { it.start() }
    }

    fun cancelSilently(index: Int) {
        synchronized(lock) {
            removePendingLocked(index)
        }
    }

    suspend fun awaitPage(index: Int) {
        val waiter = synchronized(lock) {
            if (index !in pendingMap && index !in activeMap) return
            pageWaiters.getOrPut(index) { CompletableDeferred() }
        }
        waiter.await()
    }

    fun clearRAList() {
        val toCancel: List<Job>
        val toComplete: List<CompletableDeferred<Unit>>
        synchronized(lock) {
            toCancel = activeMap.values.map { it.job }
            pendingMap.clear()
            pendingTree.clear()
            lastWindowPages = emptySet()
            toComplete = pageWaiters.values.toList()
            pageWaiters.clear()
        }
        toCancel.forEach { it.cancel() }
        toComplete.forEach { it.complete(Unit) }
    }

    fun activeJob(index: Int): Job? = synchronized(lock) { activeMap[index]?.job }

    private fun minPriority(a: FetchPriority, b: FetchPriority): FetchPriority = if (a.rank <= b.rank) a else b

    private fun insertPendingLocked(task: PendingTask) {
        pendingMap[task.index] = task
        pendingTree.add(task)
    }

    private fun removePendingLocked(index: Int) {
        val removed = pendingMap.remove(index) ?: return
        pendingTree.remove(removed)
        if (index !in activeMap) {
            pageWaiters.remove(index)?.complete(Unit)
        }
    }

    private fun updatePendingPriorityLocked(task: PendingTask, newPriority: FetchPriority) {
        if (task.priority == newPriority) return
        pendingTree.remove(task)
        task.priority = newPriority
        pendingTree.add(task)
    }

    private fun upsertPendingLocked(
        index: Int,
        priority: FetchPriority,
        force: Boolean,
        skipHath: Boolean,
    ) {
        val existing = pendingMap[index]
        if (existing != null) {
            val priorityChanged = existing.priority != priority
            if (priorityChanged) {
                pendingTree.remove(existing)
                existing.priority = priority
                pendingTree.add(existing)
            }
            existing.force = force
            existing.skipHath = skipHath
        } else {
            insertPendingLocked(
                PendingTask(
                    index = index,
                    priority = priority,
                    force = force,
                    skipHath = skipHath,
                    sequence = nextSequence++,
                ),
            )
        }
    }

    private fun recordForegroundWindowPageLocked(index: Int, priority: FetchPriority) {
        if (isDownloadMode && priority != FetchPriority.DOWNLOAD) {
            lastWindowPages = lastWindowPages + index
        }
    }

    private fun classifyWindowPriority(
        index: Int,
        visiblePages: Set<Int>,
        adjacentPages: Set<Int>,
        preloadSet: Set<Int>,
        fallbackPriority: FetchPriority,
    ): FetchPriority = when (index) {
        in visiblePages -> FetchPriority.VISIBLE
        in adjacentPages -> FetchPriority.ADJACENT
        in preloadSet -> FetchPriority.PRELOAD
        else -> fallbackPriority
    }

    private fun hasPendingVisibleLocked(): Boolean {
        val first = pendingTree.firstOrNull() ?: return false
        return first.priority == FetchPriority.VISIBLE
    }

    private fun activeVisibleFastLaneCountLocked(): Int = activeMap.values.count { it.onFastLane && it.priority == FetchPriority.VISIBLE }

    private fun rebalanceFastLaneLocked() {
        while (activeNormalCount < maxNormalPermits && activeFastLaneCount > 0) {
            val candidate = activeMap.values.firstOrNull {
                it.onFastLane && it.priority != FetchPriority.VISIBLE
            } ?: activeMap.values.firstOrNull { it.onFastLane } ?: break
            candidate.onFastLane = false
            activeFastLaneCount--
            activeNormalCount++
        }
    }

    private fun dispatchLocked(): List<Job> {
        if (!scope.isActive) return emptyList()
        rebalanceFastLaneLocked()
        val started = mutableListOf<Job>()
        while (true) {
            val candidate = pendingTree.firstOrNull { it.index !in activeMap } ?: break
            if (!candidate.force && isPageFinished(candidate.index)) {
                removePendingLocked(candidate.index)
                continue
            }
            if (candidate.priority == FetchPriority.VISIBLE) {
                val useFastLane = when {
                    activeNormalCount < maxNormalPermits -> false

                    activeVisibleFastLaneCountLocked() < maxFastLanePermits &&
                        activeFastLaneCount < maxFastLaneTotalPermits -> true

                    else -> break
                }
                started += createActiveJobLocked(candidate, useFastLane)
            } else {
                // Pause dispatching non-visible tasks while any visible task is queued or actively visible on fast-lane.
                if (activeVisibleFastLaneCountLocked() > 0 || hasPendingVisibleLocked()) {
                    break
                }
                if (activeNormalCount >= maxNormalPermits) {
                    break
                }
                started += createActiveJobLocked(candidate, useFastLane = false)
            }
        }
        return started
    }

    private fun createActiveJobLocked(task: PendingTask, useFastLane: Boolean): Job {
        pendingMap.remove(task.index)
        pendingTree.remove(task)
        if (useFastLane) activeFastLaneCount++ else activeNormalCount++

        lateinit var activeTask: ActiveTask
        val job = scope.launch(start = CoroutineStart.LAZY) {
            runCatching {
                doDownload(task.index, task.force, task.skipHath) {
                    activeTask.priority == FetchPriority.VISIBLE
                }
            }.onFailure {
                onFailure(task.index, it)
                if (it is CancellationException) throw it
            }
        }
        activeTask = ActiveTask(task.index, job, task.priority, onFastLane = useFastLane)
        activeMap[task.index] = activeTask
        // Register completion handler outside the coroutine body so even LAZY jobs
        // cancelled before start() always release permits and clean up activeMap.
        job.invokeOnCompletion {
            val nextJobs: List<Job>
            synchronized(lock) {
                if (activeTask.onFastLane) activeFastLaneCount-- else activeNormalCount--
                if (activeMap[task.index] === activeTask) {
                    activeMap.remove(task.index)
                }
                if (task.index !in pendingMap && task.index !in activeMap) {
                    pageWaiters.remove(task.index)?.complete(Unit)
                }
                nextJobs = dispatchLocked()
            }
            nextJobs.forEach { it.start() }
        }
        return job
    }

    private class PendingTask(
        val index: Int,
        var priority: FetchPriority,
        var force: Boolean,
        var skipHath: Boolean,
        val sequence: Long,
    )

    private class ActiveTask(
        val index: Int,
        val job: Job,
        @Volatile var priority: FetchPriority,
        var onFastLane: Boolean,
    )

    companion object {
        const val FORCE_RETRY = "Force retry"
    }
}
