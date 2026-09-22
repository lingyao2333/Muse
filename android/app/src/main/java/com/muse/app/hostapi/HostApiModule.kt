// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// HostApiModule — Sprint 39 Plugin HostAPI Hilt 装配
//
// 绑定关系:
//   HostAPI ← MuseHostApi(生产实现)
//   SecureKVStore ← EncryptedPrefsSecureKVStore
//   PersonaInfoProvider ← PersonaEngine(当前活跃人格)+ AuthSession(userId)
//   OkHttpClient(@Named("pluginHostOkHttp"))← 裸客户端
//
// ⚠️ 安全:plugin 网络流量必须使用**不带 AuthInterceptor** 的独立 OkHttpClient,
//    防止 plugin 经 host_net 窃取用户 access_token(feature/sync 的客户端带鉴权)。

package com.muse.app.hostapi

import android.content.Context
import com.muse.feature.sync.api.AuthSession
import com.muse.persona.PersonaEngine
import com.muse.persona.PersonaState
import com.muse.plugin.HostAPI
import com.muse.plugin.PersonaInfo
import com.muse.plugin.PluginDelegateSink
import com.muse.plugin.PluginManager
import com.muse.plugin.loader.AndroidPluginLoader
import com.muse.protocol.PersonaType
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Named
import javax.inject.Singleton
import okhttp3.OkHttpClient

@Module
@InstallIn(SingletonComponent::class)
object HostApiModule {

    @Provides
    @Singleton
    fun provideSecureKVStore(@ApplicationContext context: Context): SecureKVStore =
        EncryptedPrefsSecureKVStore(context)

    /**
     * plugin host_net 专用 OkHttpClient — 裸客户端,零 interceptor
     * (与 feature/sync SyncModule 的鉴权客户端物理隔离)
     */
    @Provides
    @Singleton
    @Named("pluginHostOkHttp")
    fun providePluginHostOkHttp(): OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

    @Provides
    @Singleton
    fun providePersonaInfoProvider(
        personaEngine: PersonaEngine,
        authSession: AuthSession,
    ): PersonaInfoProvider = PersonaInfoProvider {
        val persona = (personaEngine.observe().value as? PersonaState.Active)?.persona
        PersonaInfo(
            personaId = persona?.id ?: "",
            personaName = persona?.name ?: "Muse",
            isPrivate = persona?.type == PersonaType.PRIVATE,
            userId = authSession.state.value.userId,
        )
    }

    @Provides
    @Singleton
    fun provideHostAPI(impl: MuseHostApi): HostAPI = impl

    /**
     * Sprint 40+:暴露 sink,让 MuseApp 在装配 PluginManager 时调 setDelegateSink(sink)
     * (PluginManager 当前无 Hilt 装配 — 由 MuseApp 手动构造并注入;
     *  这个 provider 只确保 sink 是 @Singleton,全 app 单一)
     */
    @Provides
    @Singleton
    fun providePluginDelegateSink(impl: PluginTaskDispatcherSink): PluginDelegateSink = impl

    /**
     * Sprint 40+:PluginManager 生产装配点
     *
     * - AndroidPluginLoader:pluginsRoot = filesDir/plugins,EXTERNAL 路径
     *   (dlopen + RealJnaSdkBridge;dlopen 失败时 factory fallback MockJnaSdkBridge)
     * - InMemorySandboxTest:进程内烟测(AndroidProcessSandboxTest 需 smoke_test
     *   可执行文件,留后续 sprint 升级)
     * - pinnedPublicKeyHex:占位(全零)— 任何 manifest 验签必然失败 = fail-closed,
     *   owner 发布正式 plugin 时替换为真实 ed25519 公钥 hex
     * - delegateSink = PluginTaskDispatcherSink:host_schedule → plugin
     *   Capability_Invoke 路由在装配时即接线(无需运行时手动 set)
     *
     * MuseApp @Inject 本字段 → 应用启动即完成 sink 接线。
     */
    @Provides
    @Singleton
    fun providePluginManager(
        @ApplicationContext context: Context,
        sink: PluginDelegateSink,
    ): PluginManager {
        val loader = AndroidPluginLoader(
            context = context,
            pluginsRoot = java.io.File(context.filesDir, "plugins"),
            sandboxTest = com.muse.plugin.loader.InMemorySandboxTest(),
            pinnedPublicKeyHex = PLUGIN_PINNED_PUBKEY_HEX_PLACEHOLDER,
            defaultSource = com.muse.plugin.PluginSource.EXTERNAL,
        )
        return PluginManager(loader).also { it.delegateSink = sink }
    }
}

/** Sprint 40:plugin 签名公钥 pin — 占位,加载任何 plugin 都会验签失败(fail-closed) */
private const val PLUGIN_PINNED_PUBKEY_HEX_PLACEHOLDER =
    "0000000000000000000000000000000000000000000000000000000000000000"
