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
package com.hippo.glview.image

import com.hippo.ehviewer.memory.PressureLevel

enum class TileSizeClass(val gpuBytes: Long) {
    SMALL(256L * 256L * 4L),
    LARGE(512L * 512L * 4L),
}

interface TilePoolAdapter<T> {
    fun create(sizeClass: TileSizeClass): T
    fun resetForIdle(tile: T)
    fun recycle(tile: T)
    fun discardOnContextLost(tile: T)
}

data class PoolStats(
    val budgetBytes: Long,
    val smallBudgetBytes: Long,
    val smallIdleCount: Int,
    val largeIdleCount: Int,
    val idleBytes: Long,
    val contextEpoch: Long,
)

/**
 * Bounded, LIFO-reusing GPU tile pool with dynamic byte budgets and EGL context-loss handling.
 *
 * Concurrency invariants:
 * - [poolLock] is a strict leaf lock: no [TilePoolAdapter] callback is ever invoked while holding
 *   [poolLock], eliminating AB-BA deadlocks with texture or GLCanvas locks.
 * - Reuse is LIFO (hot GPU texture locality); eviction is FIFO (coldest idle tile first),
 *   capping the SMALL sub-pool at 25% of total budget and prioritizing 1 MiB LARGE tiles when
 *   shrinking to a smaller total budget.
 */
class GLTexturePool<T> @JvmOverloads constructor(
    private val adapter: TilePoolAdapter<T>,
    initialBudgetBytes: Long = DEFAULT_BUDGET_BYTES,
) {
    private val poolLock = Any()
    private val smallIdle = ArrayDeque<T>()
    private val largeIdle = ArrayDeque<T>()

    private var budgetBytes: Long = initialBudgetBytes.coerceAtLeast(0L)
    private var smallBudgetBytes: Long = computeSmallBudget(budgetBytes)
    private var smallIdleBytes: Long = 0L
    private var totalIdleBytes: Long = 0L
    private var contextEpoch: Long = 0L

    fun acquire(sizeClass: TileSizeClass): T {
        val reused = synchronized(poolLock) {
            when (sizeClass) {
                TileSizeClass.SMALL -> smallIdle.removeLastOrNull()?.also {
                    smallIdleBytes -= TileSizeClass.SMALL.gpuBytes
                    totalIdleBytes -= TileSizeClass.SMALL.gpuBytes
                }
                TileSizeClass.LARGE -> largeIdle.removeLastOrNull()?.also {
                    totalIdleBytes -= TileSizeClass.LARGE.gpuBytes
                }
            }
        }
        return reused ?: adapter.create(sizeClass)
    }

    fun release(sizeClass: TileSizeClass, tile: T) {
        adapter.resetForIdle(tile)
        var recycleIncoming = false
        var evicted: MutableList<T>? = null
        synchronized(poolLock) {
            val fitsClass = when (sizeClass) {
                TileSizeClass.SMALL ->
                    budgetBytes >= TileSizeClass.SMALL.gpuBytes &&
                        smallBudgetBytes >= TileSizeClass.SMALL.gpuBytes
                TileSizeClass.LARGE -> budgetBytes >= TileSizeClass.LARGE.gpuBytes
            }
            if (!fitsClass) {
                recycleIncoming = true
            } else {
                when (sizeClass) {
                    TileSizeClass.SMALL -> {
                        smallIdle.addLast(tile)
                        smallIdleBytes += TileSizeClass.SMALL.gpuBytes
                        totalIdleBytes += TileSizeClass.SMALL.gpuBytes
                    }
                    TileSizeClass.LARGE -> {
                        largeIdle.addLast(tile)
                        totalIdleBytes += TileSizeClass.LARGE.gpuBytes
                    }
                }
                if (smallIdleBytes > smallBudgetBytes || totalIdleBytes > budgetBytes) {
                    evicted = ArrayList<T>().also { evictToBudgetLocked(it) }
                }
            }
        }
        if (recycleIncoming) {
            adapter.recycle(tile)
        }
        evicted?.forEach { adapter.recycle(it) }
    }

    fun updateBudget(newBudgetBytes: Long) {
        val clamped = newBudgetBytes.coerceAtLeast(0L)
        var evicted: MutableList<T>? = null
        synchronized(poolLock) {
            budgetBytes = clamped
            smallBudgetBytes = computeSmallBudget(clamped)
            if (smallIdleBytes > smallBudgetBytes || totalIdleBytes > budgetBytes) {
                evicted = ArrayList<T>().also { evictToBudgetLocked(it) }
            }
        }
        evicted?.forEach { adapter.recycle(it) }
    }

    fun drain() {
        val drained = drainLocked()
        drained.forEach { adapter.recycle(it) }
    }

    fun onContextLost() {
        val discarded = synchronized(poolLock) {
            contextEpoch++
            drainLockedInternal()
        }
        discarded.forEach { adapter.discardOnContextLost(it) }
    }

    fun stats(): PoolStats = synchronized(poolLock) {
        PoolStats(
            budgetBytes = budgetBytes,
            smallBudgetBytes = smallBudgetBytes,
            smallIdleCount = smallIdle.size,
            largeIdleCount = largeIdle.size,
            idleBytes = totalIdleBytes,
            contextEpoch = contextEpoch,
        )
    }

    private fun drainLocked(): List<T> = synchronized(poolLock) {
        drainLockedInternal()
    }

    private fun drainLockedInternal(): List<T> {
        val totalCount = smallIdle.size + largeIdle.size
        if (totalCount == 0) return emptyList()
        val result = ArrayList<T>(totalCount)
        result.addAll(largeIdle)
        result.addAll(smallIdle)
        largeIdle.clear()
        smallIdle.clear()
        smallIdleBytes = 0L
        totalIdleBytes = 0L
        return result
    }

    private fun evictToBudgetLocked(evicted: MutableList<T>) {
        while (smallIdleBytes > smallBudgetBytes && smallIdle.isNotEmpty()) {
            evicted.add(smallIdle.removeFirst())
            smallIdleBytes -= TileSizeClass.SMALL.gpuBytes
            totalIdleBytes -= TileSizeClass.SMALL.gpuBytes
        }
        while (totalIdleBytes > budgetBytes && largeIdle.isNotEmpty()) {
            evicted.add(largeIdle.removeFirst())
            totalIdleBytes -= TileSizeClass.LARGE.gpuBytes
        }
        while (totalIdleBytes > budgetBytes && smallIdle.isNotEmpty()) {
            evicted.add(smallIdle.removeFirst())
            smallIdleBytes -= TileSizeClass.SMALL.gpuBytes
            totalIdleBytes -= TileSizeClass.SMALL.gpuBytes
        }
    }

    companion object {
        private const val MIB = 1024L * 1024L
        private const val NORMAL_MIN_BUDGET_BYTES = 16L * MIB
        private const val NORMAL_MAX_BUDGET_BYTES = 32L * MIB
        private const val LOW_RAM_MIN_BUDGET_BYTES = 8L * MIB
        private const val LOW_RAM_MAX_BUDGET_BYTES = 16L * MIB
        const val DEFAULT_BUDGET_BYTES = NORMAL_MIN_BUDGET_BYTES

        private fun computeSmallBudget(totalBudgetBytes: Long): Long =
            (totalBudgetBytes / 4L).coerceAtLeast(0L)

        @JvmStatic
        fun computePoolBudgetBytes(
            pressure: PressureLevel,
            galleryImageBytes: Long,
            isLowRamDevice: Boolean,
        ): Long = when (pressure) {
            PressureLevel.NORMAL -> {
                val raw = galleryImageBytes / 16L
                if (isLowRamDevice) {
                    raw.coerceIn(LOW_RAM_MIN_BUDGET_BYTES, LOW_RAM_MAX_BUDGET_BYTES)
                } else {
                    raw.coerceIn(NORMAL_MIN_BUDGET_BYTES, NORMAL_MAX_BUDGET_BYTES)
                }
            }
            PressureLevel.UI_HIDDEN -> {
                if (isLowRamDevice) {
                    0L
                } else {
                    // MemoryGovernor halves galleryImageBytes on UI_HIDDEN; recover the normal
                    // baseline (galleryImageBytes * 2 / 16 == galleryImageBytes / 8) and keep 25%.
                    (galleryImageBytes / 8L)
                        .coerceIn(NORMAL_MIN_BUDGET_BYTES, NORMAL_MAX_BUDGET_BYTES) / 4L
                }
            }
            PressureLevel.BACKGROUND,
            PressureLevel.MODERATE,
            PressureLevel.CRITICAL,
            -> 0L
        }
    }
}
