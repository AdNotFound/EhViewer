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
package com.hippo.ehviewer.download

/**
 * Reorders an item inside a timestamp-ordered list and minimally rebalances timestamps
 * so the resulting order remains strictly monotonic without overflow.
 */
internal object TimeOrderRebalancer {
    fun <T> moveAndRebalance(
        list: MutableList<T>,
        fromPosition: Int,
        toPosition: Int,
        descending: Boolean,
        getTime: (T) -> Long,
        setTime: (T, Long) -> Unit,
    ): List<T> {
        if (fromPosition == toPosition ||
            fromPosition !in list.indices ||
            toPosition !in list.indices
        ) {
            return emptyList()
        }

        val low = minOf(fromPosition, toPosition)
        val high = maxOf(fromPosition, toPosition)
        val oldTimes = LongArray(high - low + 1) { getTime(list[low + it]) }
        val moved = list.removeAt(fromPosition)
        list.add(toPosition, moved)

        val changed = ArrayList<T>(high - low + 1)
        var hasPrev = low > 0
        var prevTime = if (hasPrev) getTime(list[low - 1]) else 0L

        for (i in low..high) {
            val slotTime = oldTimes[i - low]
            val targetTime = if (!hasPrev) {
                slotTime
            } else if (descending) {
                val maxAllowed = if (prevTime == Long.MIN_VALUE) Long.MIN_VALUE else prevTime - 1
                minOf(slotTime, maxAllowed)
            } else {
                val minAllowed = if (prevTime == Long.MAX_VALUE) Long.MAX_VALUE else prevTime + 1
                maxOf(slotTime, minAllowed)
            }
            val item = list[i]
            if (getTime(item) != targetTime) {
                setTime(item, targetTime)
                changed.add(item)
            }
            prevTime = targetTime
            hasPrev = true
        }

        var nextIndex = high + 1
        if (descending) {
            while (nextIndex < list.size && getTime(list[nextIndex]) >= prevTime) {
                if (prevTime == Long.MIN_VALUE) break
                prevTime -= 1
                val item = list[nextIndex]
                setTime(item, prevTime)
                changed.add(item)
                nextIndex++
            }
        } else {
            while (nextIndex < list.size && getTime(list[nextIndex]) <= prevTime) {
                if (prevTime == Long.MAX_VALUE) break
                prevTime += 1
                val item = list[nextIndex]
                setTime(item, prevTime)
                changed.add(item)
                nextIndex++
            }
        }

        return changed
    }
}
