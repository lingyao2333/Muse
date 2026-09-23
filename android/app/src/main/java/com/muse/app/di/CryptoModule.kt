// SPDX-License-Identifier: Apache-2.0
//
// CryptoModule — M4.5-B Hilt module: provide MuseCloud base URL + token source
//
// core:crypto 的 LoginService 需要 baseUrl,但 Hilt 没法注入 String;
// 通过 @Named("museCloudBaseUrl") 限定符 + @Provides 暴露。
//
// Sprint 42: MuseRemoteProvider 改调 MuseCloud /api/v1/chat/completions,需要 access_token。
// 通过 MuseCloudTokenSource 接口(在 :core:remote)提供,实现委托 AuthSession.state.value.accessToken。
// 用具体接口而非 javax.inject.Provider / dagger.Lazy 是因为 Hilt 禁止 @Provides 返回 framework types。

package com.muse.app.di

import com.muse.app.BuildConfig
import com.muse.feature.sync.api.AuthSession
import com.muse.remote.MuseCloudTokenSource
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

    /**
     * Sprint 42: 给 MuseRemoteProvider 提供 MuseCloud access_token
     *
     * 每次 MuseRemoteProvider 调 currentToken() 都重新读 AuthSession.state,
     * 所以 token 刷新(AuthInterceptor 401 → refresh)立即可见。
     */
    @Provides
    @Singleton
    fun provideMuseCloudTokenSource(session: AuthSession): MuseCloudTokenSource =
        object : MuseCloudTokenSource {
            override fun currentToken(): String? =
                session.state.value.accessToken.takeIf { it.isNotBlank() }
        }
}