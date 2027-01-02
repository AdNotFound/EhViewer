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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeOrderRebalancerTest {
    private data class Entry(val id: String, var time: Long)

    @Test
    fun descendingMoveReordersEqualTimestampsStrictly() {
        val list = mutableListOf(
            Entry("A", 100L),
            Entry("B", 100L),
            Entry("C", 100L),
        )
        val changed = TimeOrderRebalancer.moveAndRebalance(
            list = list,
            fromPosition = 2,
            toPosition = 0,
            descending = true,
            getTime = Entry::time,
            setTime = { item, time -> item.time = time },
        )
        assertEquals(listOf("C", "A", "B"), list.map { it.id })
        assertTrue(list[0].time > list[1].time && list[1].time > list[2].time)
        assertTrue(changed.isNotEmpty())
    }

    @Test
    fun ascendingMoveReordersEqualTimestampsStrictly() {
        val list = mutableListOf(
            Entry("A", 100L),
            Entry("B", 100L),
            Entry("C", 100L),
        )
        val changed = TimeOrderRebalancer.moveAndRebalance(
            list = list,
            fromPosition = 2,
            toPosition = 0,
            descending = false,
            getTime = Entry::time,
            setTime = { item, time -> item.time = time },
        )
        assertEquals(listOf("C", "A", "B"), list.map { it.id })
        assertTrue(list[0].time < list[1].time && list[1].time < list[2].time)
        assertTrue(changed.isNotEmpty())
    }

    @Test
    fun descendingRipplePropagatesBeyondMovedRange() {
        val list = mutableListOf(
            Entry("A", 10L),
            Entry("B", 9L),
            Entry("C", 9L),
            Entry("D", 8L),
        )
        TimeOrderRebalancer.moveAndRebalance(
            list = list,
            fromPosition = 1,
            toPosition = 0,
            descending = true,
            getTime = Entry::time,
            setTime = { item, time -> item.time = time },
        )
        assertEquals(listOf("B", "A", "C", "D"), list.map { it.id })
        assertEquals(listOf(10L, 9L, 8L, 7L), list.map { it.time })
    }

    @Test
    fun ascendingRipplePropagatesBeyondMovedRange() {
        val list = mutableListOf(
            Entry("A", 10L),
            Entry("B", 11L),
            Entry("C", 11L),
            Entry("D", 12L),
        )
        TimeOrderRebalancer.moveAndRebalance(
            list = list,
            fromPosition = 1,
            toPosition = 0,
            descending = false,
            getTime = Entry::time,
            setTime = { item, time -> item.time = time },
        )
        assertEquals(listOf("B", "A", "C", "D"), list.map { it.id })
        assertEquals(listOf(10L, 11L, 12L, 13L), list.map { it.time })
    }

    @Test
    fun extremeTimestampsDoNotOverflow() {
        val descList = mutableListOf(
            Entry("A", Long.MIN_VALUE + 1),
            Entry("B", Long.MIN_VALUE),
            Entry("C", Long.MIN_VALUE),
        )
        TimeOrderRebalancer.moveAndRebalance(
            list = descList,
            fromPosition = 0,
            toPosition = 1,
            descending = true,
            getTime = Entry::time,
            setTime = { item, time -> item.time = time },
        )
        assertEquals(listOf("B", "A", "C"), descList.map { it.id })
        assertTrue(descList.all { it.time <= Long.MIN_VALUE + 1 })

        val ascList = mutableListOf(
            Entry("A", Long.MAX_VALUE - 1),
            Entry("B", Long.MAX_VALUE),
            Entry("C", Long.MAX_VALUE),
        )
        TimeOrderRebalancer.moveAndRebalance(
            list = ascList,
            fromPosition = 0,
            toPosition = 1,
            descending = false,
            getTime = Entry::time,
            setTime = { item, time -> item.time = time },
        )
        assertEquals(listOf("B", "A", "C"), ascList.map { it.id })
        assertTrue(ascList.all { it.time >= Long.MAX_VALUE - 1 })
    }

    @Test
    fun noOpAndInvalidIndicesReturnEmpty() {
        val list = mutableListOf(Entry("A", 1L), Entry("B", 2L))
        assertTrue(
            TimeOrderRebalancer.moveAndRebalance(list, 0, 0, false, Entry::time) { e, t -> e.time = t }.isEmpty(),
        )
        assertTrue(
            TimeOrderRebalancer.moveAndRebalance(list, -1, 1, false, Entry::time) { e, t -> e.time = t }.isEmpty(),
        )
        assertTrue(
            TimeOrderRebalancer.moveAndRebalance(list, 0, 5, false, Entry::time) { e, t -> e.time = t }.isEmpty(),
        )
        assertEquals(listOf("A", "B"), list.map { it.id })
    }
}
