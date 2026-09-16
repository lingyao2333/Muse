// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PluginManifest — 与 GrandSource sdkshared.PluginManifest 一一对应
// Sprint 27.1:契约层,Major.Minor 强兼容

package com.muse.plugin

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * 平台标识(对齐 sdkshared.Platform)
 */
@Serializable
enum class Platform {
    ANDROID_ARM64,
    ANDROID_X86_64,
    IOS_ARM64,
    MACOS_UNIVERSAL,
    LINUX_AMD64,
    WINDOWS_AMD64,
    HARMONYOS_ARM64;

    val string: String
        get() = when (this) {
            ANDROID_ARM64 -> "android-arm64"
            ANDROID_X86_64 -> "android-x86_64"
            IOS_ARM64 -> "ios-arm64"
            MACOS_UNIVERSAL -> "darwin-universal"
            LINUX_AMD64 -> "linux-amd64"
            WINDOWS_AMD64 -> "windows-amd64"
            HARMONYOS_ARM64 -> "harmonyos-arm64"
        }
}

/**
 * Artifact 单个产物的元数据
 */
@Serializable
data class Artifact(
    val filename: String,
    val sha256: String,
    val ed25519Sig: String,
    val ed25519PubKey: String,
    val sizeBytes: Long,
    val platform: String
) {
    init {
        require(sha256.length == 64) { "sha256 must be 64 hex chars, got ${sha256.length}" }
        require(ed25519Sig.length == 128) { "ed25519_sig must be 128 hex chars, got ${ed25519Sig.length}" }
        require(ed25519PubKey.length == 64) { "ed25519_pubkey must be 64 hex chars, got ${ed25519PubKey.length}" }
        require(sizeBytes >= 0) { "sizeBytes must be non-negative" }
    }
}

/**
 * Plugin Manifest 元数据(JSON 序列化)
 *
 * 字段命名严格对齐 Go 侧(sdkshared/plugin_contract.go):
 *   - name
 *   - version
 *   - min_host_version (snake_case JSON key)
 *   - max_host_version (optional)
 *   - git_commit
 *   - build_time
 *   - artifact
 *   - capabilities
 *
 * @see com.hongyuan.sdk.sdkshared.PluginManifest
 */
@Serializable
data class PluginManifest(
    val name: String,
    val version: String,
    val minHostVersion: String,
    val maxHostVersion: String? = null,
    val gitCommit: String,
    val buildTime: String,
    val artifact: Artifact,
    val capabilities: List<String>
) {
    init {
        require(isPluginName(name)) { "invalid plugin name: $name" }
        require(isSemver(version)) { "invalid semver version: $version" }
        require(isSemver(minHostVersion)) { "invalid min_host_version: $minHostVersion" }
        maxHostVersion?.let { require(isSemver(it)) { "invalid max_host_version: $it" } }
        require(capabilities.isNotEmpty()) { "capabilities must not be empty" }
        require(capabilities.all { KNOWN_CAPABILITIES.contains(it) }) {
            "unknown capability: ${capabilities.filter { it !in KNOWN_CAPABILITIES }}"
        }
    }

    companion object {
        /** 已知 Capability 名清单(对齐 sdkshared/capabilities.go) */
        val KNOWN_CAPABILITIES: Set<String> = setOf(
            "infer",
            "infer_stream",
            "memory_store",
            "memory_retrieve",
            "memory_evolve",
            "decide",
            "kappa_compute",
            "rsil1_iterate",
            "cancel"
        )

        private val SEMVER_REGEX = Regex("""^\d+\.\d+\.\d+(?:-[a-zA-Z0-9.-]+)?$""")
        private val PLUGIN_NAME_REGEX = Regex("""^[a-z][a-z0-9-]{2,32}$""")

        private fun isSemver(v: String): Boolean = SEMVER_REGEX.matches(v)
        private fun isPluginName(v: String): Boolean = PLUGIN_NAME_REGEX.matches(v)
    }
}

/**
 * 反投毒辅助字段(序列化时会被 kotlinx.serialization 自动忽略)
 */
@Serializable
data class ManifestEnvelope(
    val manifest: PluginManifest,
    val signature: String,
    val signedBy: String,
    val extra: JsonElement? = null
)
