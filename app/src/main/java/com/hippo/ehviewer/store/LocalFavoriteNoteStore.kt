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

import android.content.Context
import android.content.SharedPreferences
import com.hippo.ehviewer.EhApplication.Companion.application
import java.util.concurrent.ConcurrentHashMap

object LocalFavoriteNoteStore {
    private const val PREF_NAME = "local_favorite_notes"

    private val lock = Any()
    private val cache = ConcurrentHashMap<Long, String>()

    @Volatile
    private var initialized = false

    private val prefs: SharedPreferences by lazy {
        application.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    }

    private fun ensureLoaded() {
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            for ((key, value) in prefs.all) {
                val gid = key.toLongOrNull() ?: continue
                val note = (value as? String)?.trim()
                if (!note.isNullOrEmpty()) {
                    cache[gid] = note
                }
            }
            initialized = true
        }
    }

    fun get(gid: Long): String? {
        ensureLoaded()
        return cache[gid]
    }

    fun put(gid: Long, note: String?) {
        ensureLoaded()
        val trimmed = note?.trim()
        if (trimmed.isNullOrEmpty()) {
            remove(gid)
            return
        }
        cache[gid] = trimmed
        prefs.edit().putString(gid.toString(), trimmed).apply()
    }

    fun remove(gid: Long) {
        ensureLoaded()
        if (cache.remove(gid) != null) {
            prefs.edit().remove(gid.toString()).apply()
        }
    }

    fun remove(gids: LongArray) {
        if (gids.isEmpty()) return
        ensureLoaded()
        var changed = false
        val editor = prefs.edit()
        for (gid in gids) {
            if (cache.remove(gid) != null) {
                editor.remove(gid.toString())
                changed = true
            }
        }
        if (changed) {
            editor.apply()
        }
    }
}
