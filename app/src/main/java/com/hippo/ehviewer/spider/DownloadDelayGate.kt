/*
 * Copyright 2027 AdNotFound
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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay

/**
 * Enforces a global minimum interval between page requests across galleries while letting
 * visible pages jump ahead of queued background preloads for the next delay slot.
 */
internal class DownloadDelayGate(
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val sleepMs: suspend (Long) -> Unit = { delay(it) },
) {
    private enum class Outcome {
        GRANTED,
        BECOME_LEADER,
    }

    private class Waiter(
        val isPriority: () -> Boolean,
        val signal: CompletableDeferred<Outcome>,
    ) {
        var leadershipTaken: Boolean = false
        var leadershipConfirmed: Boolean = false
        var cancelled: Boolean = false
    }

    private val lock = Any()
    private val waiters = ArrayDeque<Waiter>()
    private var lastGrantMs = Long.MIN_VALUE
    private var leaderActive = false

    suspend fun acquire(delayMs: Long, isPriority: () -> Boolean) {
        if (delayMs <= 0L) return

        val fastGranted = synchronized(lock) {
            val now = nowMs()
            if (!leaderActive && (lastGrantMs == Long.MIN_VALUE || now - lastGrantMs >= delayMs)) {
                lastGrantMs = now
                true
            } else {
                false
            }
        }
        if (fastGranted) return

        val self = Waiter(
            isPriority = isPriority,
            signal = CompletableDeferred(parent = currentCoroutineContext()[Job]),
        )
        var isLeader = false
        synchronized(lock) {
            val now = nowMs()
            if (!leaderActive && (lastGrantMs == Long.MIN_VALUE || now - lastGrantMs >= delayMs)) {
                lastGrantMs = now
                self.signal.cancel()
                return
            }
            waiters.addLast(self)
            if (!leaderActive) {
                leaderActive = true
                isLeader = true
            }
        }

        try {
            if (!isLeader) {
                when (self.signal.await()) {
                    Outcome.GRANTED -> return
                    Outcome.BECOME_LEADER -> {
                        synchronized(lock) {
                            self.leadershipTaken = true
                            self.leadershipConfirmed = true
                        }
                        isLeader = true
                    }
                }
            }

            while (isLeader) {
                val remaining = synchronized(lock) {
                    val elapsed = if (lastGrantMs == Long.MIN_VALUE) delayMs else nowMs() - lastGrantMs
                    (delayMs - elapsed).coerceAtLeast(0L)
                }
                if (remaining > 0L) {
                    sleepMs(remaining)
                }

                while (true) {
                    var grantedSelf = false
                    val winner = synchronized(lock) {
                        val next = pollHighestPriorityLocked()
                        if (next == null) {
                            leaderActive = false
                            self.leadershipConfirmed = false
                            isLeader = false
                            null
                        } else if (next === self) {
                            lastGrantMs = nowMs()
                            self.leadershipConfirmed = false
                            isLeader = false
                            grantedSelf = true
                            next
                        } else {
                            next
                        }
                    }

                    if (winner == null) {
                        return
                    }
                    if (grantedSelf) {
                        handoffLeadership()
                        return
                    }
                    if (winner.signal.complete(Outcome.GRANTED)) {
                        synchronized(lock) {
                            lastGrantMs = nowMs()
                        }
                        break
                    }
                    // Winner was cancelled right before grant; pick another live waiter without wasting a slot.
                }
            }
        } finally {
            self.signal.cancel()
            val mustHandoff = synchronized(lock) {
                self.cancelled = true
                waiters.remove(self)
                isLeader || self.leadershipConfirmed
            }
            if (mustHandoff) {
                handoffLeadership()
            }
        }
    }

    private fun pollHighestPriorityLocked(): Waiter? {
        if (waiters.isEmpty()) return null
        val priorityIndex = waiters.indexOfFirst { it.isPriority() }
        val index = if (priorityIndex >= 0) priorityIndex else 0
        return waiters.removeAt(index)
    }

    private fun handoffLeadership() {
        while (true) {
            val candidate = synchronized(lock) {
                waiters.firstOrNull() ?: run {
                    leaderActive = false
                    return
                }
            }
            val won = candidate.signal.complete(Outcome.BECOME_LEADER)
            val done = synchronized(lock) {
                if (won) {
                    when {
                        candidate.leadershipTaken -> true
                        candidate.cancelled -> false
                        else -> {
                            candidate.leadershipConfirmed = true
                            true
                        }
                    }
                } else {
                    waiters.remove(candidate)
                    false
                }
            }
            if (done) return
        }
    }
}
