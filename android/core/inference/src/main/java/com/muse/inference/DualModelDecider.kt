// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// DualModelDecider — 推理路由决策入口（基座 DualModelDecide 封装）
//
// B5 修复(2026-12-23):InferenceRouter.decide() 从硬编码 3 规则改为
// 调用鸿元基座 HongyuanSDK_DualModelDecide（经 InferenceRouterDualModelAdapter）。
// 基座不可用时由 InferenceRouter 回落到本地启发式规则。

package com.muse.inference

import com.hongyuan.sdk.v45.BackendImpl
import com.hongyuan.sdk.v45.V45Config
import com.hongyuan.sdk.v45.createDualModelClient
import com.muse.protocol.hongyuan.DualModelDecision
import com.muse.protocol.hongyuan.DualModelQuery
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** 推理决策抽象（便于测试注入 fake 实现） */
fun interface DualModelDecider {
    suspend fun decide(query: DualModelQuery): DualModelDecision
}

@Module
@InstallIn(SingletonComponent::class)
object DualModelModule {

    @Provides
    @Singleton
    fun provideDualModelDecider(): DualModelDecider = try {
        val client = createDualModelClient(V45Config(impl = BackendImpl.JNA))
        val adapter = InferenceRouterDualModelAdapter(client)
        DualModelDecider { query -> adapter.decide(query) }
    } catch (t: Throwable) {
        // 基座 SDK 不可用:抛给 InferenceRouter,由本地规则兜底
        DualModelDecider { throw t }
    }
}
