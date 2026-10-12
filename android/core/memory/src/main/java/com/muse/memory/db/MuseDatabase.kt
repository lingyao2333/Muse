// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseDatabase — Room 数据库 + SQLCipher 整库加密

package com.muse.memory.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.muse.memory.db.converter.EnumConverters
import com.muse.memory.db.converter.StringListConverter
import com.muse.memory.db.dao.MemoryDao
import com.muse.memory.db.dao.MessageDao
import com.muse.memory.db.dao.PersonaDao
import com.muse.memory.db.dao.SessionDao
import com.muse.memory.db.entity.MemoryItemEntity
import com.muse.memory.db.entity.MessageEntity
import com.muse.memory.db.entity.PersonaEntity
import com.muse.memory.db.entity.SessionEntity

@Database(
    entities = [
        PersonaEntity::class,
        SessionEntity::class,
        MessageEntity::class,
        MemoryItemEntity::class,
    ],
    version = 5,  // GAP-7:M2→M3 加 8 字段;Sprint 58:messages 加 source;Sprint 61:messages 加 attachment_uri(详见 Migration.kt)
    exportSchema = true,
)
@TypeConverters(
    StringListConverter::class,
    EnumConverters::class,
)
abstract class MuseDatabase : RoomDatabase() {
    abstract fun personaDao(): PersonaDao
    abstract fun sessionDao(): SessionDao
    abstract fun messageDao(): MessageDao
    abstract fun memoryDao(): MemoryDao

    companion object {
        const val DATABASE_NAME = "muse.db"
    }
}
