// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SyncModule — Hilt module for Retrofit + OkHttp + MuseCloudSyncApi
//
// F 步(M5+):baseUrl 走 Hilt 注入(从 app/.../di/CryptoModule.provideMuseCloudBaseUrl),
//          删掉原 SyncConfig mutable singleton(消除 MuseApp.onCreate 赋值顺序隐患)。
//          baseUrl 来自 BuildConfig.MUSE_CLOUD_BASE_URL,debug = "https://115.191.42.13/"。

package com.muse.feature.sync.di

import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import com.muse.feature.sync.api.AuthInterceptor
import com.muse.feature.sync.api.AuthSession
import com.muse.feature.sync.api.MuseCloudSyncApi
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import java.util.concurrent.TimeUnit
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object SyncModule {

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    @Provides
    @Singleton
    fun provideOkHttp(
        session: AuthSession,
        // **D 步(2026-09-10)**:AuthInterceptor 需要 apiProvider 调 refresh — 用 Provider<T> 懒加载
        // (避免 OkHttp + MuseCloudSyncApi 循环依赖)
        apiProvider: dagger.Lazy<MuseCloudSyncApi>,
    ): OkHttpClient {
        val logging = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC  // 不打印 payload(信封密文)
        }
        return OkHttpClient.Builder()
            .addInterceptor(AuthInterceptor(session) { apiProvider.get() })
            .addInterceptor(logging)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    @Provides
    @Singleton
    fun provideRetrofit(
        okHttp: OkHttpClient,
        json: Json,
        /** F 步:Hilt @Named 注入(由 app/.../CryptoModule.provideMuseCloudBaseUrl 提供) */
        @Named("museCloudBaseUrl") baseUrl: String,
    ): Retrofit {
        val contentType = "application/json".toMediaType()
        return Retrofit.Builder()
            .baseUrl(baseUrl.trimEnd('/') + "/")
            .client(okHttp)
            .addConverterFactory(json.asConverterFactory(contentType))
            .build()
    }

    @Provides
    @Singleton
    fun provideMuseCloudSyncApi(retrofit: Retrofit): MuseCloudSyncApi =
        retrofit.create(MuseCloudSyncApi::class.java)
}
