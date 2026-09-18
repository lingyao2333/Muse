// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ContactModule — 好友档案 Hilt 模块
//
// 注入:
// - MuseContactDatabase (Room) — 纯本地
// - ContactProfileDao
// - 4 个 ContactAnalyzerProvider (manual/doubao/wenxin/openai)
// - ContactProfileRepository
// - AgeGuard
// - ContactAnalyzer(编排)

package com.muse.feature.contact.di

import android.content.Context
import androidx.room.Room
import com.muse.feature.contact.ContactProfileDao
import com.muse.feature.contact.MuseContactDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object ContactModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): MuseContactDatabase =
        Room.databaseBuilder(
            context,
            MuseContactDatabase::class.java,
            "muse_contact.db",
        )
            // Phase 2 接入 SQLCipher(短期明文 Room 调试,生产用 SQLCipher)
            .fallbackToDestructiveMigration()
            .build()

    @Provides
    fun provideContactProfileDao(db: MuseContactDatabase): ContactProfileDao = db.contactProfileDao()
}
