// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SecurityModule — 敏感门禁的 Hilt 装配
//
// 实现走基座真实的 HongyuanDualModelDecide(C-ABI),也就是基座 ruleEngine 的
// "隐私敏感词"规则。SDK 加载不成功时降级为"不敏感"放行 —— 门禁不可用就把
// 所有流量锁死本地,等于把云端直连功能整个废掉,代价太大;
// 而 PRIVATE persona 的硬性本地化由 HybridRequest.isPrivate 独立保证,不依赖本门禁。

package com.muse.app.di

import android.util.Log
import com.hongyuan.sdk.v45.BackendImpl
import com.hongyuan.sdk.v45.createDualModelClient
import com.hongyuan.sdk.v45.V45Config
import com.muse.protocol.SensitiveTextGate
import com.muse.protocol.SensitiveVerdict
import com.muse.protocol.hongyuan.DualModelQuery
import com.muse.protocol.hongyuan.HongyuanDualModelClient
import com.muse.protocol.hongyuan.Strategy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object SecurityModule {

    private const val TAG = "SecurityModule"

    @Provides
    @Singleton
    fun provideDualModelClient(): HongyuanDualModelClient? = try {
        // 与 dispatcher 同一条 JNA 加载路径;handle=0 + JNA impl 让 client 自己去 New。
        createDualModelClient(V45Config(impl = BackendImpl.JNA))
    } catch (t: Throwable) {
        Log.w(TAG, "基座 DualModelClient 不可用,敏感门禁将降级放行: ${t.message}")
        null
    }

    @Provides
    @Singleton
    fun provideSensitiveTextGate(client: HongyuanDualModelClient?): SensitiveTextGate =
        DualModelSensitiveGate(client)
}

/**
 * 用基座 DualModelDecide 做门禁。
 *
 * 判据:`strategy == OFFLINE_ONLY` —— 基座 ruleEngine 命中"隐私敏感词"时给出的就是
 * `should_delegate=false`,在 Kotlin 侧映射成 OFFLINE_ONLY。
 */
private class DualModelSensitiveGate(
    private val client: HongyuanDualModelClient?,
) : SensitiveTextGate {

    override suspend fun check(text: String): SensitiveVerdict {
        val c = client ?: return SensitiveVerdict.unavailable("client 未装配")
        if (text.isBlank()) return SensitiveVerdict(isSensitive = false, reason = "空文本")
        return try {
            val d = c.decide(
                DualModelQuery(
                    queryText = text,
                    personaJson = "",
                    cloudEnabled = true,
                    isOffline = false,
                )
            )
            val hit = d.strategy == Strategy.OFFLINE_ONLY
            SensitiveVerdict(isSensitive = hit, reason = d.reason)
        } catch (t: Throwable) {
            Log.w("SensitiveTextGate", "基座判定失败,放行: ${t.message}")
            SensitiveVerdict.unavailable(t.message ?: "decide 异常")
        }
    }
}