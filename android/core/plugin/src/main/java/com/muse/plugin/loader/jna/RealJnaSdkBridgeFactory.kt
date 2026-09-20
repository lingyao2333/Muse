// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// RealJnaSdkBridgeFactory — Sprint 28.2
//
// 构造 RealJnaSdkBridge with fallback chain:
//   1. 尝试 dlopen finalPath + 解析 muse_plugin_entry / HongyuanSDK_GetPluginEntry
//   2. 失败 → MockJnaSdkBridge(确保 Plugin SPI 流程不中断)
//   3. 失败 → PluginException(由 caller 决定 rollback 到 BUILTIN)
//
// 设计动机:
//   - Sprint 28.2 主要落地"dlopen + 符号解析"机制;真实 capability dispatch 留 Sprint 28.3
//   - Fallback 策略:不要因单个外部 plugin 加载失败而影响整个 PluginEntry C-ABI 退路
//     (这是 Sprint 28.1 PluginManager 单例 + RegisterExternal 的核心契约)

package com.muse.plugin.loader.jna

import android.util.Log
import com.muse.plugin.ErrorCode
import com.muse.plugin.PluginException
import com.muse.plugin.PluginSource

/**
 * Factory result — 成功路径 + 失败 fallback path
 */
sealed class RealJnaSdkBridgeResult {
    /**
     * 成功解析外部 plugin 入口符号 — bridge 实例可调用
     * (注:Sprint 28.3 work 才完成 capability dispatch;Sprint 28.2 仅落地 dlopen)
     */
    data class ExternalSuccess(
        val bridge: RealJnaSdkBridge,
        val entryResolved: Boolean
    ) : RealJnaSdkBridgeResult()

    /**
     * 加载失败但 fallback 到 mock bridge — Plugin SPI 流程继续
     */
    data class FallbackToMock(
        val bridge: MockJnaSdkBridge,
        val reason: String
    ) : RealJnaSdkBridgeResult()

    /**
     * 致命错误 — 应触发 PluginManager rollback 到 BUILTIN
     */
    data class Fatal(
        val error: PluginException
    ) : RealJnaSdkBridgeResult()
}

/**
 * RealJnaSdkBridgeFactory — 单例式 factory
 */
object RealJnaSdkBridgeFactory {

    private const val TAG = "RealJnaSdkBridgeFactory"

    /**
     * 按 source 类型构造合适的 JnaSdkBridge
     *
     * @param source Plugin 来源(BUILTIN / EXTERNAL)
     * @param finalPath dlopen'd artifact 路径(EXTERNAL 必须;BUILTIN 可选)
     * @return RealJnaSdkBridgeResult 包含构造结果
     */
    fun create(
        source: PluginSource,
        finalPath: String?,
        pinnedPublicKeyHex: String? = null
    ): RealJnaSdkBridgeResult {
        // BUILTIN 路径 — 直接返回 mock(Sprint 28.1 PluginManager fallback 语义)
        if (source == PluginSource.BUILTIN) {
            Log.i(TAG, "BUILTIN source — using MockJnaSdkBridge (SDK自身 entry fallback)")
            return RealJnaSdkBridgeResult.FallbackToMock(
                bridge = MockJnaSdkBridge(),
                reason = "BUILTIN source — sprint 28.3 work for inline SDK entry"
            )
        }

        // EXTERNAL 但缺 path — 致命错误
        if (finalPath == null) {
            val ex = PluginException(
                ErrorCode.PLUGIN_ARTIFACT_CORRUPTED,
                "EXTERNAL source requires finalPath"
            )
            return RealJnaSdkBridgeResult.Fatal(ex)
        }

        // EXTERNAL 路径 — 尝试 dlopen + 解析
        return try {
            val real = RealJnaSdkBridge(finalPath)
            Log.i(TAG, "RealJnaSdkBridge constructed for $finalPath, " +
                "entry resolved=${real.isEntryResolved}")
            RealJnaSdkBridgeResult.ExternalSuccess(
                bridge = real,
                entryResolved = real.isEntryResolved
            )
        } catch (e: PluginException) {
            // dlopen 失败 / 符号缺失
            Log.w(TAG, "dlopen failed for $finalPath, fallback to mock: ${e.message}")
            RealJnaSdkBridgeResult.FallbackToMock(
                bridge = MockJnaSdkBridge(),
                reason = "dlopen failed: ${e.message}"
            )
        } catch (e: Throwable) {
            // 其他异常 — 致命错误
            Log.e(TAG, "unexpected error constructing RealJnaSdkBridge", e)
            RealJnaSdkBridgeResult.Fatal(
                PluginException(
                    ErrorCode.INTERNAL_ERROR,
                    "RealJnaSdkBridge construction error: ${e.message}",
                    e
                )
            )
        }
    }

    /**
     * 便捷方法:根据 source 选择合适 bridge(简化的 JnaSdkBridge 接口返回)
     *
     * - BUILTIN → MockJnaSdkBridge(Sprint 28.3 work 替换为 inline SDK bridge)
     * - EXTERNAL + 成功 → RealJnaSdkBridge
     * - EXTERNAL + 失败 → MockJnaSdkBridge(fallback)
     *
     * 不会抛 PluginException — 失败 fallback 是有意为之
     */
    fun createOrFallback(
        source: PluginSource,
        finalPath: String?
    ): JnaSdkBridge {
        return when (val result = create(source, finalPath)) {
            is RealJnaSdkBridgeResult.ExternalSuccess -> result.bridge
            is RealJnaSdkBridgeResult.FallbackToMock -> result.bridge
            is RealJnaSdkBridgeResult.Fatal -> {
                // Fatal 仍 fallback mock(优先保证 Plugin SPI 流程继续)
                Log.w(TAG, "fatal error but fallback to mock: ${result.error.message}")
                MockJnaSdkBridge()
            }
        }
    }
}