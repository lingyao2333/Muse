// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ContactProfileDao — 好友档案 Room DAO
//
// 隐私:所有方法只访问本地 Room DB,不上 MuseCloud

package com.muse.feature.contact

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ContactProfileDao {

    @Query("SELECT * FROM contact_profiles ORDER BY uploadTimestamp DESC")
    fun observeAll(): Flow<List<ContactProfileEntity>>

    @Query("SELECT * FROM contact_profiles WHERE id = :id")
    suspend fun getById(id: String): ContactProfileEntity?

    @Query("SELECT * FROM contact_profiles WHERE id = :id")
    fun observeById(id: String): Flow<ContactProfileEntity?>

    @Query("SELECT COUNT(*) FROM contact_profiles")
    fun observeCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: ContactProfileEntity)

    @Update
    suspend fun update(profile: ContactProfileEntity)

    @Delete
    suspend fun delete(profile: ContactProfileEntity)

    @Query("DELETE FROM contact_profiles WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM contact_profiles")
    suspend fun deleteAll()
}
