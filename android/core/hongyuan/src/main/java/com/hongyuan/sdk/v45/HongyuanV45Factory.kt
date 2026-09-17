// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// HongyuanV45Factory — 鸿元 v45.3+ C-ABI 实现的工厂入口
//
// 目的:让 Muse 端业务代码可插拔选择:
// - 鸿元 v45.3+ JNA 真实现(等 PR-B 落地后启用)
// - 内存 mock 实现(开发 / UI 测试 / 当前 Muse 主线)
//
// 短期(2026-09-11 ~ v45.3 release 前):
//   createMemoryBackend / createDualModelClient 默认走 mock
// 长期(v45.3 release 后):
//   默认走 JNA 真实现,加 fallback 到 mock(鸿元加载失败时)

package com.hongyuan.sdk.v45

import com.hongyuan.sdk.HongyuanSDK
import com.muse.protocol.hongyuan.HongyuanDualModelClient
import com.muse.protocol.hongyuan.HongyuanMemoryBackend
import com.muse.protocol.hongyuan.mock.InMemoryMockMemoryBackend
import com.muse.protocol.hongyuan.mock.RuleBasedMockDualModelClient

/**
 * 鸿元 v45.3+ 实现选择
 *
 * - MOCK — 走 :core:protocol mock 子包,纯 JVM,不依赖 AAR
 * - JNA  — 走 :core:hongyuan JNA 直连,需要鸿元 SDK 加载成功
 */
enum class BackendImpl {
    /** 内存 mock,默认(短期 Muse 主线) */
    MOCK,

    /** JNA 直连鸿元 v45.3+ C-ABI,需要 HongyuanSDK 加载成功 */
    JNA,
}

/**
 * 工厂配置
 *
 * - impl:MOCK / JNA
 * - libPath:JNA 库路径(AAR 场景传 "hongyuan-sdk",桌面传 .so 绝对路径)
 * - handle:鸿元 SDK instance handle(由 HongyuanSDK.newInstance 返回)
 * - privacyEstimator:隐私等级计算委托(Muse 端业务策略,可注入)。
 *   类型保持 `(DualModelQuery) -> Int` lambda(向后兼容 `RuleBasedMockDualModelClient`
 *   旧签名)。JNA 路径会自动 adapter 到 `PrivacyLevelEstimator` interface。
 */
data class V45Config(
    val impl: BackendImpl = BackendImpl.MOCK,
    val libPath: String = "hongyuan-sdk",
    val handle: Long = 0L,
    val privacyEstimator: (com.muse.protocol.hongyuan.DualModelQuery) -> Int = { 1 },
)

/**
 * 工厂:创建 HongyuanMemoryBackend
 *
 * @param config 工厂配置
 * @return HongyuanMemoryBackend 实现
 *
 * 用法(Muse 端):
 * ```
 * val backend = HongyuanV45Factory.createMemoryBackend(V45Config(impl = BackendImpl.JNA, ...))
 * ```
 */
fun createMemoryBackend(config: V45Config = V45Config()): HongyuanMemoryBackend {
    return when (config.impl) {
        BackendImpl.MOCK -> InMemoryMockMemoryBackend()
        BackendImpl.JNA -> {
            val native = com.sun.jna.Native.load(
                config.libPath,
                HongyuanV45Native::class.java,
            )
            JnaHongyuanMemoryBackend(native, config.handle)
        }
    }
}

/**
 * 工厂:创建 HongyuanDualModelClient
 *
 * @param config 工厂配置
 * @return HongyuanDualModelClient 实现
 *
 * v45.29 Sprint 26:JNA 路径把 `(DualModelQuery) -> Int` lambda 包成
 * `PrivacyLevelEstimator` interface(JnaHongyuanDualModelClient 用)。
 */
fun createDualModelClient(config: V45Config = V45Config()): HongyuanDualModelClient {
    return when (config.impl) {
        BackendImpl.MOCK -> RuleBasedMockDualModelClient(config.privacyEstimator)
        BackendImpl.JNA -> {
            val native = com.sun.jna.Native.load(
                config.libPath,
                HongyuanV45Native::class.java,
            )
            val estimator = PrivacyLevelEstimator { query, _ ->
                config.privacyEstimator(query)
            }
            JnaHongyuanDualModelClient(native, config.handle, estimator)
        }
    }
}