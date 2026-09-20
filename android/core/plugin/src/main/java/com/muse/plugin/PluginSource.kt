// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PluginSource — 标记 Plugin 加载来源(Sprint 28.2)
//
// 区别:
//   - BUILTIN : SDK 内嵌 entry(Muse 仓基座作为默认入口,fallback 永不丢)
//   - EXTERNAL: 运行时下载 / 用户导入的 plugin artifact(经 dlopen + 入口符号解析)
//
// 镜像 GrandSource Sprint 28.1 envelope `type: builtin|external` 字段:
//   当 PluginManager 接收 envelope 时,根据 type 字段决定走 BUILTIN 还是 EXTERNAL
//   路径 — 这是 Plugin SPI 跨平台 Loader 的关键分发点。

package com.muse.plugin

/**
 * Plugin 加载来源
 *
 * - BUILTIN  : 内嵌 SDK(SDK 自身 entry,fallback 永不丢)
 * - EXTERNAL : 外部 artifact(运行时下载 / 用户导入,经 verify → swap → sandbox → activate)
 *
 * Sprint 28.2+ 默认 Sprint 28.1 PluginManager 单例的 fallback 语义:
 *   external 加载失败 → 立即 fallback 到 builtin,PluginEntry C-ABI 不退化。
 */
enum class PluginSource(val tag: String) {
    /** 内嵌 SDK entry(默认) */
    BUILTIN("builtin"),

    /** 外部 artifact(运行时加载) */
    EXTERNAL("external");

    companion object {
        /** 按 envelope type 字符串解析,大小写不敏感,未知值默认 BUILTIN(安全 fallback) */
        fun fromTag(tag: String?): PluginSource {
            if (tag == null) return BUILTIN
            return entries.firstOrNull { it.tag.equals(tag, ignoreCase = true) } ?: BUILTIN
        }
    }
}