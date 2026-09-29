// SPDX-License-Identifier: Apache-2.0
//
// CryptoModule — M4.5-B Hilt module: provide MuseCloud base URL
//
// core:crypto 的 LoginService 需要 baseUrl,但 Hilt 没法注入 String;
// 通过 @Named("museCloudBaseUrl") 限定符 + @Provides 暴露。
//
// 2026-09-29 决策:云端推理档整体退役,MuseCloud 不再绑定/转发 LLM。
// MuseCloud 仅保留账号/设备鉴权 + cifr 同步 + 推送角色,token source
// (原 MuseRemoteProvider 用)随 :core:remote 一并删除。

package com.muse.app.di

import com.muse.app.BuildConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object CryptoModule {

    @Provides
    @Singleton
    @Named("museCloudBaseUrl")
    fun provideMuseCloudBaseUrl(): String = BuildConfig.MUSE_CLOUD_BASE_URL
}
