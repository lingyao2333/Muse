// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Hongyuan Team / Muse (灵犀) Project
//
// JnaHongyuanPluginEntryClient — Sprint 27.7+ Plugin SPI 入口(真 JNA round-trip)
//
// 鸿元端 HongyuanSDK_GetPluginEntry 自 Sprint 27.7 实装:
//   - sdkshared/default_plugin.go:DefaultPlugin 实现 Plugin interface
//   - sdkshared/mobile.go:HongyuanSDK_GetPluginEntry //export 返 JSON envelope
//     {ok, plugin: {name, version, type, status, manifest, capabilities[]}, error}
//
// 本 wrapper 提供:
//   - getPluginEntry():调鸿元 C-ABI,返 envelope JSON 字符串(null 表示 C-ABI 整体失败)
//   - parseEnvelope(raw):把 envelope JSON 反序列化为 PluginEntryEnvelope data class
//
// 设计选择(Sprint 27.7 用户决策):分层处理 — wrapper 不抛异常,而是返 envelope;
// UI / consumer 层读 ok 字段决定:
//   - ok=true → 用 plugin 字段 走 Plugin SPI
//   - ok=false → 显示 SDK error envelope.error 字段
//
// 历史兼容:
//   - PluginEntryNotImplementedException 保留(deprecated),但 wrapper 不再抛
//   - 旧 caller catch 此异常的行为变成 dead code(但仍编译通过,避免破坏 API)
//
// 安全策略:
//   - 不在初始化时调 getPluginEntry(),避免 emulator 启动 crash
//   - C-ABI 失败(UnsatisfiedLinkError / null envelope)返 null,让 caller 决策

package com.hongyuan.sdk.v45

import com.sun.jna.Pointer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * PluginEntry envelope JSON 描述(Sprint 27.7+)
 *
 * 对齐鸿元 sdkshared/default_plugin.go PluginEntryEnvelope JSON schema。
 * 任何字段变更需同步 GrandSource + Muse 两边契约。
 */
@Serializable
data class PluginEntryEnvelope(
    val ok: Boolean,
    val plugin: PluginEntryDesc? = null,
    val error: String = "",
)

/**
 * PluginEntry 描述(plugin 字段反序列化结果)
 */
@Serializable
data class PluginEntryDesc(
    val name: String,
    val version: String,
    val type: String,            // "builtin" / "external" / "remote"
    val status: String,          // "active" / "loading" / "error" / "shutdown"
    val manifest: PluginEntryManifest? = null,
    val capabilities: List<String> = emptyList(),
)

/**
 * PluginEntry 内嵌的 manifest(对齐 sdkshared.PluginManifest 子集)
 */
@Serializable
data class PluginEntryManifest(
    val name: String = "",
    val version: String = "",
    val min_host_version: String = "",
    val capabilities: List<String> = emptyList(),
)

/**
 * PluginEntry 客户端 facade(Sprint 27.7+ 真正 JNA round-trip)
 */
class JnaHongyuanPluginEntryClient internal constructor(
    private val native: HongyuanV45Native,
    private val handle: Long,
) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    /**
     * 获取 Plugin SPI 入口 JSON envelope
     *
     * @return envelope JSON 字符串,或 null(C-ABI 整体失败:UnsatisfiedLinkError / null envelope)
     */
    fun getPluginEntry(): String? {
        val raw = try {
            readOwnedCString(native.HongyuanSDK_GetPluginEntry(handle))
        } catch (e: UnsatisfiedLinkError) {
            // JNA 在 .so 找不到符号时抛 UnsatisfiedLinkError
            // Sprint 27.7 后这种情况不应再发生(symbol 已实装);
            // 保留 fallback 是防御性 — 真出现意味着 SDK build 链路出了问题
            System.err.println("[JnaHongyuanPluginEntryClient] UnsatisfiedLinkError: ${e.message}")
            null
        }
        if (raw == null) {
            return null
        }
        // 鸿元端 error envelope 也走这个 path(不抛异常)— caller 读 ok=false 自决
        return raw
    }

    /**
     * 把 envelope JSON 解析为 PluginEntryEnvelope data class
     *
     * @return 解析成功 → PluginEntryEnvelope;解析失败或 input 为 null → null
     */
    fun parseEnvelope(raw: String?): PluginEntryEnvelope? {
        if (raw.isNullOrBlank()) return null
        return try {
            json.decodeFromString(PluginEntryEnvelope.serializer(), raw)
        } catch (e: Throwable) {
            System.err.println("[JnaHongyuanPluginEntryClient] parseEnvelope failed: ${e.message}")
            null
        }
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
 * PluginEntry 鸿元端未实装异常(deprecated,Sprint 27.7+ 不再抛)
 *
 * 保留供旧 caller catch 使用(编译兼容);新代码不应 catch 此异常。
 */
@Deprecated(
    message = "Sprint 27.7+ PluginEntry 鸿元端已实装,不再抛此异常。" +
        "改用 envelope.ok 字段判断;wrapper 失败返 null 不抛异常。",
    replaceWith = ReplaceWith("client.getPluginEntry() 然后 envelope.ok"),
)
class PluginEntryNotImplementedException(message: String) : RuntimeException(message)