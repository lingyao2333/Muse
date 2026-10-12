// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemoryModule — Hilt 模块
// 提供 Room + SQLCipher 数据库 + DAO

package com.muse.memory.di

import android.content.Context
import androidx.room.Room
import com.muse.memory.crypto.DatabaseKeyProvider
import com.muse.memory.db.MIGRATION_1_2
import com.muse.memory.db.MIGRATION_2_3
import com.muse.memory.db.MIGRATION_3_4
import com.muse.memory.db.MIGRATION_4_5
import com.muse.memory.db.MuseDatabase
import com.muse.memory.db.dao.MemoryDao
import com.muse.memory.db.dao.MessageDao
import com.muse.memory.db.dao.PersonaDao
import com.muse.memory.db.dao.SessionDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object MemoryModule {

    // DatabaseKeyProvider 走 Hilt @Inject 自动注入(@Singleton + @Inject constructor)
    // 不需要手动 @Provides

    /**
     * 提供 SQLCipher 加密的 Room 数据库
     *
     * 关键:
     *   - SupportOpenHelperFactory 是 SQLCipher 4.6.x 的官方集成方式
     *     (注:旧文档的 `SupportFactory` 是 4.5.x 名称,4.6.x 改名为 SupportOpenHelperFactory)
     *   - passphrase 必须用 char[](Java 习惯)而非 ByteArray
     *   - M2-B.5 替换:用 MIGRATION_1_2 替代 fallbackToDestructiveMigration
     *   - M3 加密:DatabaseKeyProvider 走 Keystore + SecureRandom,删 hard-coded
     */
    @Provides
    @Singleton
    fun provideDatabase(
        @ApplicationContext context: Context,
        keyProvider: DatabaseKeyProvider,
    ): MuseDatabase {
        val factory = SupportOpenHelperFactory(keyProvider.getPassphrase())

        return Room.databaseBuilder(
            context,
            MuseDatabase::class.java,
            MuseDatabase.DATABASE_NAME,
        )
            .openHelperFactory(factory)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5) // M2-B.5 + GAP-7 + Sprint 58 + Sprint 61
            .build()
    }

    @Provides
    fun providePersonaDao(db: MuseDatabase): PersonaDao = db.personaDao()

    @Provides
    fun provideSessionDao(db: MuseDatabase): SessionDao = db.sessionDao()

    @Provides
    fun provideMessageDao(db: MuseDatabase): MessageDao = db.messageDao()

    @Provides
    fun provideMemoryDao(db: MuseDatabase): MemoryDao = db.memoryDao()
}
