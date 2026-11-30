package com.hippo.ehviewer.util

import kotlin.math.pow

/** Selects the higher-contrast opaque text color for an opaque background. */
object ReadableColorUtils {
    @JvmStatic
    fun textColor(background: Int): Int {
        fun channel(shift: Int): Double {
            val value = ((background ushr shift) and 0xff) / 255.0
            return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
        }
        val luminance = 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
        val blackContrast = (luminance + 0.05) / 0.05
        val whiteContrast = 1.05 / (luminance + 0.05)
        return if (blackContrast >= whiteContrast) 0xff000000.toInt() else 0xffffffff.toInt()
    }
}
