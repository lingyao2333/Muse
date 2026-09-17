// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Hongyuan Team / Muse (灵犀) Project
//
// JnaHongyuanPluginEntryClient — Sprint 27 Plugin SPI 入口占位
//
// 鸿元端 HongyuanSDK_GetPluginEntry 当前未实装(commit bddc756 只声明了 PluginEntry
// interface + muse_plugin_entry c-shared 符号入口,JNA 桥接的 GetPluginEntry C-ABI
// 排期在 Sprint 27.7,见 grand-redesign-v3.md §12.3 第 1 项)。
//
// 本 wrapper 提供:
//   - getPluginEntry():调鸿元 C-ABI(目前会返 "error: not_implemented" 或 segfault,
//     由鸿元端 RunFn stub 决定)
//   - PluginEntryNotImplementedException:catch 后降级到 Muse :core:plugin 内置
//     Capability wrapper 模式(任务 5.2 后续统一处理)
//
// 安全策略:
//   - 不在初始化时调 getPluginEntry(),避免 emulator 启动 crash
//   - 调用方必须 try/catch,失败时降级

package com.hongyuan.sdk.v45

import com.sun.jna.Pointer

/**
 * PluginEntry 客户端 facade(占位)
 */
class JnaHongyuanPluginEntryClient internal constructor(
    private val native: HongyuanV45Native,
    private val handle: Long,
) {

    /**
     * 获取 Plugin SPI 入口 JSON 描述
     *
     * @return JSON string `{entry_symbol, plugin_version, capabilities[]}`
     *         或 "error: not_implemented"(鸿元 Sprint 27.7 实装前)
     * @throws PluginEntryNotImplementedException 鸿元端未实装时(由调用方 catch 后降级)
     */
    fun getPluginEntry(): String? {
        val raw = try {
            readOwnedCString(native.HongyuanSDK_GetPluginEntry(handle))
        } catch (e: UnsatisfiedLinkError) {
            // JNA 在 .so 找不到符号时抛 UnsatisfiedLinkError(鸿元端 GetPluginEntry 当前未实装,
            // 真实 .so 没有这个符号 — 等 Sprint 27.7 实装后这个 catch 会失效,直接走 OK 路径)
            null
        }
        if (raw == null || raw.startsWith("error: not_implemented")) {
            throw PluginEntryNotImplementedException(
                "HongyuanSDK_GetPluginEntry 鸿元端未实装(Sprint 27.7 排期)," +
                    "当前应降级到 :core:plugin wrapper 模式"
            )
        }
        return raw
    }

    private fun readOwnedCString(p: Pointer?): String? {
        if (p == null) return null
        val s = p.getString(0, "UTF-8")
        if (native.HongyuanSDK_CStringIsOwned(p) != 0) {
            native.HongyuanSDK_FreeCString(p)
        }
        return s
    }
}

/**
 * PluginEntry 鸿元端未实装异常(用于 caller catch 后降级)
 */
class PluginEntryNotImplementedException(message: String) : RuntimeException(message)