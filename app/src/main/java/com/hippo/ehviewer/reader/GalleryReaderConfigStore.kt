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

package com.hippo.ehviewer.reader

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import org.json.JSONException
import org.json.JSONObject

/**
 * Sparse per-gallery layout layoutOverride persisted as JSON keyed by positive gid.
 * Null means "inherit from webtoon rule or global Settings default".
 */
data class GalleryLayoutOverride(
    val screenRotation: Int? = null,
    val readingDirection: Int? = null,
    val pageScaling: Int? = null,
    val startPosition: Int? = null,
    val doublePageMode: Boolean? = null,
    val doublePageModeLandscape: Boolean? = null,
    val doublePageOffset: Boolean? = null,
    val doublePageGapDp: Int? = null,
) {
    val isEmpty: Boolean
        get() = screenRotation == null &&
            readingDirection == null &&
            pageScaling == null &&
            startPosition == null &&
            doublePageMode == null &&
            doublePageModeLandscape == null &&
            doublePageOffset == null &&
            doublePageGapDp == null

    fun toJsonString(): String = JSONObject().apply {
        screenRotation?.let { put(KEY_SCREEN_ROTATION, it) }
        readingDirection?.let { put(KEY_READING_DIRECTION, it) }
        pageScaling?.let { put(KEY_PAGE_SCALING, it) }
        startPosition?.let { put(KEY_START_POSITION, it) }
        doublePageMode?.let { put(KEY_DOUBLE_PAGE_MODE, it) }
        doublePageModeLandscape?.let { put(KEY_DOUBLE_PAGE_MODE_LANDSCAPE, it) }
        doublePageOffset?.let { put(KEY_DOUBLE_PAGE_OFFSET, it) }
        doublePageGapDp?.let { put(KEY_DOUBLE_PAGE_GAP_DP, it.coerceAtLeast(0)) }
    }.toString()

    internal sealed interface ParseResult {
        data class Valid(val layoutOverride: GalleryLayoutOverride) : ParseResult
        data object Empty : ParseResult
        data object Malformed : ParseResult
    }

    companion object {
        private const val KEY_SCREEN_ROTATION = "sr"
        private const val KEY_READING_DIRECTION = "rd"
        private const val KEY_PAGE_SCALING = "ps"
        private const val KEY_START_POSITION = "sp"
        private const val KEY_DOUBLE_PAGE_MODE = "dp"
        private const val KEY_DOUBLE_PAGE_MODE_LANDSCAPE = "dpl"
        private const val KEY_DOUBLE_PAGE_OFFSET = "dpo"
        private const val KEY_DOUBLE_PAGE_GAP_DP = "dpg"

        internal fun parseJsonString(raw: String): ParseResult = try {
            val obj = JSONObject(raw)
            val parsed = GalleryLayoutOverride(
                screenRotation = obj.optIntOrNull(KEY_SCREEN_ROTATION),
                readingDirection = obj.optIntOrNull(KEY_READING_DIRECTION),
                pageScaling = obj.optIntOrNull(KEY_PAGE_SCALING),
                startPosition = obj.optIntOrNull(KEY_START_POSITION),
                doublePageMode = obj.optBooleanOrNull(KEY_DOUBLE_PAGE_MODE),
                doublePageModeLandscape = obj.optBooleanOrNull(KEY_DOUBLE_PAGE_MODE_LANDSCAPE),
                doublePageOffset = obj.optBooleanOrNull(KEY_DOUBLE_PAGE_OFFSET),
                doublePageGapDp = obj.optIntOrNull(KEY_DOUBLE_PAGE_GAP_DP)?.coerceAtLeast(0),
            )
            if (parsed.isEmpty) ParseResult.Empty else ParseResult.Valid(parsed)
        } catch (_: JSONException) {
            ParseResult.Malformed
        }

        fun fromJsonString(raw: String): GalleryLayoutOverride? =
            (parseJsonString(raw) as? ParseResult.Valid)?.layoutOverride

        private fun JSONObject.optIntOrNull(key: String): Int? =
            when (val value = opt(key)) {
                is Number -> value.toInt()
                else -> null
            }

        private fun JSONObject.optBooleanOrNull(key: String): Boolean? =
            opt(key) as? Boolean
    }
}

/** Narrow key-value seam with two real adapters: SharedPreferences (prod) and Map (JVM test). */
interface ReaderKvStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

class SharedPrefsReaderKvStore(private val prefs: SharedPreferences) : ReaderKvStore {
    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit { putString(key, value) }
    }

    override fun remove(key: String) {
        prefs.edit { remove(key) }
    }
}

/**
 * Standalone per-gallery reader config store backed by a dedicated SharedPreferences file.
 * Keeps Room eh.db strictly at v4 so exports remain 100% compatible with upstream.
 */
class GalleryReaderConfigStore(
    private val kvStore: ReaderKvStore,
    private val logger: (String) -> Unit = { Log.w(TAG, it) },
) {
    fun load(gid: Long): GalleryLayoutOverride? {
        if (gid <= 0L) return null
        val raw = kvStore.getString(gid.toString()) ?: return null
        return when (val result = GalleryLayoutOverride.parseJsonString(raw)) {
            is GalleryLayoutOverride.ParseResult.Valid -> result.layoutOverride
            GalleryLayoutOverride.ParseResult.Empty -> null
            GalleryLayoutOverride.ParseResult.Malformed -> {
                logger("Ignoring malformed reader config entry for gid=$gid")
                null
            }
        }
    }

    fun save(gid: Long, layoutOverride: GalleryLayoutOverride): Boolean {
        if (gid <= 0L) return false
        if (layoutOverride.isEmpty) {
            kvStore.remove(gid.toString())
        } else {
            kvStore.putString(gid.toString(), layoutOverride.toJsonString())
        }
        return true
    }

    fun clear(gid: Long) {
        if (gid <= 0L) return
        kvStore.remove(gid.toString())
    }

    companion object {
        private const val TAG = "GalleryReaderConfig"
        private const val PREFS_NAME = "gallery_reader_config"

        fun create(context: Context): GalleryReaderConfigStore {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return GalleryReaderConfigStore(SharedPrefsReaderKvStore(prefs))
        }
    }
}
