// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// JnaMusePluginAdapter — JNA → Plugin SPI 桥接(Sprint 27.3)
//
// 桥接策略:
//   - 现有 sdkshared 已导出 70 个 C-ABI export(HongyuanSDK_*)
//   - 本类不依赖 Go 侧实装 PluginEntry(等 Sprint 27.7+)
//   - 复用现有 :core:hongyuan JNA 接口,包装为 Capability 实例
//
// 后续 Sprint 27.7:
//   - 增加 HongyuanSDK_GetPluginEntry C-ABI export
//   - 本类改为优先调用 GetPluginEntry,降级到 Capability 包装

package com.muse.plugin.loader.jna

import android.util.Log
import com.muse.plugin.Capability
import com.muse.plugin.DecideCapability
import com.muse.plugin.HostAPI
import com.muse.plugin.InferenceCapability
import com.muse.plugin.InferenceStreamCapability
import com.muse.plugin.KappaCapability
import com.muse.plugin.MemoryCapability
import com.muse.plugin.MusePlugin
import com.muse.plugin.PluginManifest
import com.muse.plugin.RSIv1Capability

/**
 * JnaMusePluginAdapter — 把现有 JNA 桥接适配为 Plugin SPI 接口
 *
 * 构造时:
 *   - 接收 PluginManifest(描述能力声明)
 *   - 接收 JnaSdkBridge(对现有 70 C-ABI export 的 JNA 包装)
 *   - 按 Manifest.capabilities 列表构造对应的 Capability 实例
 *
 * 这种"包装层"模式让 Plugin SPI 完全兼容现有实现,
 * 不需要修改任何鸿元基座代码。
 */
class JnaMusePluginAdapter(
    private val manifest: PluginManifest,
    private val bridge: JnaSdkBridge,
    private val hostApi: HostAPI?
) : MusePlugin {
    /**
     * Sprint 40+:暴露 bridge 给 PluginManager.buildDispatcher()
     * (router 通过 plugin.capability() 拿到 typed Capability,但 host_schedule 需要
     *  通用字符串分发 — callCapability。typed 接口 + 通用入口并存。)
     */
    fun bridge(): JnaSdkBridge = bridge

    private val capabilities: Map<String, Capability> = buildMap {
        manifest.capabilities.forEach { name ->
            val cap = createCapability(name)
            if (cap != null) {
                put(name, cap)
            } else {
                Log.w(TAG, "manifest declared capability '$name' but no adapter available")
            }
        }
    }

    override fun manifest(): PluginManifest = manifest

    override fun init(host: HostAPI): Boolean {
        return try {
            bridge.initialize(host)
            true
        } catch (e: Throwable) {
            Log.e(TAG, "init failed", e)
            false
        }
    }

    override fun shutdown() {
        try {
            bridge.shutdown()
        } catch (e: Throwable) {
            Log.w(TAG, "shutdown error", e)
        }
    }

    override fun <T : Capability> capability(cls: Class<T>): T? {
        // 按 Class → manifest key 映射查找
        val manifestKey = when (cls.simpleName) {
            "InferenceCapability" -> "infer"
            "InferenceStreamCapability" -> "infer_stream"
            "MemoryCapability" -> "memory_store"  // 任意 memory_* 都路由到同一实例
            "DecideCapability" -> "decide"
            "KappaCapability" -> "kappa_compute"
            "RSIv1Capability" -> "rsil1_iterate"
            "CancelCapability" -> "cancel"
            else -> return null
        }
        @Suppress("UNCHECKED_CAST")
        return capabilities[manifestKey] as? T
    }

    /**
     * 按 capability 名构造对应适配器
     *
     * 命名约定:
     *   "infer"           → InferenceCapability
     *   "infer_stream"    → InferenceStreamCapability
     *   "memory_*"        → MemoryCapability
     *   "decide"          → DecideCapability
     *   "kappa_compute"   → KappaCapability
     *   "rsil1_iterate"   → RSIv1Capability
     */
    private fun createCapability(name: String): Capability? = when (name) {
        "infer" -> JnaInferenceCapability(bridge)
        "infer_stream" -> JnaInferenceStreamCapability(bridge)
        "memory_store", "memory_retrieve", "memory_evolve" -> JnaMemoryCapability(bridge)
        "decide" -> JnaDecideCapability(bridge)
        "kappa_compute" -> JnaKappaCapability(bridge)
        "rsil1_iterate" -> JnaRSIv1Capability(bridge)
        else -> null
    }

    companion object {
        private const val TAG = "JnaMusePluginAdapter"
    }
}
