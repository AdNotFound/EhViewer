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
package com.hippo.ehviewer.store

import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SerialDbWriteQueue(
    private val tag: String,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    fun enqueue(opName: String? = null, block: () -> Unit) {
        scope.launch {
            runCatching(block).onFailure { error ->
                if (opName != null) {
                    Log.e(tag, "$opName failed", error)
                } else {
                    Log.e(tag, "Queued DB operation failed", error)
                }
            }
        }
    }

    suspend fun <T> runSerialized(block: () -> T): T = withContext(dispatcher) {
        block()
    }

    fun flushBlocking(timeoutMs: Long = DEFAULT_FLUSH_TIMEOUT_MS): Boolean {
        val latch = CountDownLatch(1)
        scope.launch {
            latch.countDown()
        }
        return try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    companion object {
        const val DEFAULT_FLUSH_TIMEOUT_MS = 10_000L
    }
}
