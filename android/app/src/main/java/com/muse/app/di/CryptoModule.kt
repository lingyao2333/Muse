// SPDX-License-Identifier: Apache-2.0
//
// CryptoModule — M4.5-B Hilt module: provide MuseCloud base URL for LoginService
//
// core:crypto 的 LoginService 需要 baseUrl,但 Hilt 没法注入 String;
// 通过 @Named("museCloudBaseUrl") 限定符 + @Provides 暴露。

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
