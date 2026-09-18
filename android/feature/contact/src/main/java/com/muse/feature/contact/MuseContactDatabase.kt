// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseContactDatabase — 好友档案 Room 数据库(纯本地)
//
// 隐私:所有表 + 数据只在本地,不上 MuseCloud
// 加密:Phase 2 接入 SQLCipher(复用 MuseMemoryDatabaseKeyProvider)

package com.muse.feature.contact

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [ContactProfileEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class MuseContactDatabase : RoomDatabase() {
    abstract fun contactProfileDao(): ContactProfileDao
}
