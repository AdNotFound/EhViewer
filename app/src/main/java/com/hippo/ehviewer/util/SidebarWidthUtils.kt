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
package com.hippo.ehviewer.util

import kotlin.math.roundToInt

object SidebarWidthUtils {
    const val DETAIL_MIN_PERCENT = 25
    const val DETAIL_MAX_PERCENT = 60
    const val READER_MIN_PERCENT = 3
    const val READER_MAX_PERCENT = 35

    fun migrateDetailWidth(value: Int): Int = intArrayOf(25, 31, 37, 43, 49, 55, 60)[value.coerceIn(0, 6)] - DETAIL_MIN_PERCENT

    fun paneWidth(availableWidth: Int, percent: Int, minPaneWidth: Int, minContentWidth: Int, dividerWidth: Int): Int {
        val maxWidth = (availableWidth - minContentWidth - dividerWidth).coerceAtLeast(0)
        return (availableWidth * percent / 100f).roundToInt().coerceIn(minPaneWidth.coerceAtMost(maxWidth), maxWidth)
    }

    fun draggedPercent(startWidth: Int, deltaX: Float, availableWidth: Int, direction: Int, range: IntRange): Int {
        if (availableWidth <= 0) return range.first
        return ((startWidth + deltaX * direction) * 100 / availableWidth).roundToInt().coerceIn(range)
    }
}
