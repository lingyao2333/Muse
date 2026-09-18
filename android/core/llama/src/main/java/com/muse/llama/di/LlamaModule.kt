// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// LlamaModule — Hilt 模块,提供 MuseLlamaRuntime 单例
// Phase F 实装:让 MuseLocalProvider 注入 llama 运行时

package com.muse.llama.di

import android.content.Context
import com.muse.llama.MuseLlamaRuntime
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object LlamaModule {

    @Provides
    @Singleton
    fun provideMuseLlamaRuntime(
        @ApplicationContext context: Context,
    ): MuseLlamaRuntime = MuseLlamaRuntime()
}
