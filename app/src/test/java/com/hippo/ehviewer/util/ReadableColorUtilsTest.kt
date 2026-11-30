package com.hippo.ehviewer.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class ReadableColorUtilsTest {
    @Test
    fun choosesBlackOnWhiteAndWhiteOnBlack() {
        assertEquals(0xff000000.toInt(), ReadableColorUtils.textColor(0xffffffff.toInt()))
        assertEquals(0xffffffff.toInt(), ReadableColorUtils.textColor(0xff000000.toInt()))
    }

    @Test
    fun allCategoryLabelsMeetNormalTextContrast() {
        val colors = longArrayOf(
            0xfff44336, 0xffff9800, 0xfffbc02d, 0xff4caf50, 0xff8bc34a,
            0xff2196f3, 0xff3f51b5, 0xff9c27b0, 0xff9575cd, 0xfff06292,
        )
        for (color in colors) {
            val rgb = color.toInt()
            val linear = listOf(16, 8, 0).map { shift ->
                val c = ((rgb ushr shift) and 255) / 255.0
                if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
            }
            val luminance = linear.zip(listOf(0.2126, 0.7152, 0.0722)).sumOf { (c, weight) -> c * weight }
            val contrast = if (ReadableColorUtils.textColor(rgb) == 0xff000000.toInt()) {
                (luminance + 0.05) / 0.05
            } else {
                1.05 / (luminance + 0.05)
            }
            assertTrue("Category color must meet 4.5:1", contrast >= 4.5)
        }
    }

    @Test
    fun selectsDarkTextForYellowAndLightTextForIndigo() {
        assertEquals(0xff000000.toInt(), ReadableColorUtils.textColor(0xfffbc02d.toInt()))
        assertEquals(0xffffffff.toInt(), ReadableColorUtils.textColor(0xff3f51b5.toInt()))
    }
}
