/*
 * Copyright 2026 Moedog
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
package com.hippo.ehviewer.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface ProgressDao : BasicDao<ProgressInfo> {
    @Query("SELECT PAGE FROM PROGRESS WHERE GID = :gid")
    fun getPage(gid: Long): Int?

    @Query("SELECT * FROM PROGRESS")
    override fun list(): List<ProgressInfo>

    @Insert
    override fun insert(t: ProgressInfo): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertOrIgnore(progress: List<ProgressInfo>)

    @Upsert
    fun upsert(progress: ProgressInfo)

    @Query("DELETE FROM PROGRESS")
    fun deleteAll()
}
