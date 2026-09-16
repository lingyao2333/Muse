// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PluginLoader — 平台无关的 Plugin 加载抽象(Sprint 27.3)
//
// 5 平台统一接口:
//   - verify:签名 + sha256 + pinned pubkey
//   - swap:atomic rename(写到 active 目录)
//   - sandboxTest:在隔离进程跑 smoke test
//   - activate:加载 .so/.dylib/.dll + 构造 MusePlugin
//   - deactivate:释放资源 + 卸载

package com.muse.plugin.loader

import com.muse.plugin.MusePlugin
import com.muse.plugin.PluginManifest
import com.muse.plugin.verify.VerifyOptions

/**
 * 加载阶段结果
 */
sealed class LoadStage {
    object Pending : LoadStage()
    object Verified : LoadStage()
    object Swapped : LoadStage()
    object SandboxTested : LoadStage()
    object Activated : LoadStage()
    data class Failed(val error: Throwable, val stage: LoadStage) : LoadStage()
}

/**
 * 加载结果
 */
data class LoadResult(
    val plugin: MusePlugin,
    val manifest: PluginManifest,
    val finalPath: String,
    val stage: LoadStage
)

/**
 * PluginLoader 接口(平台无关抽象)
 *
 * 5 平台实现:
 *   - Android:AndroidPluginLoader(System.loadLibrary + JNA)
 *   - iOS:IOSPluginLoader(embedded framework + dlopen,Sprint 27.5)
 *   - macOS:MacOSPluginLoader(plugin.Open + sandbox-exec,Sprint 27.4)
 *   - Linux:LinuxPluginLoader(plugin.Open + bubblewrap,Sprint 27.4)
 *   - Windows:WindowsPluginLoader(LoadLibrary + Job Object,Sprint 27.4)
 */
interface PluginLoader {

    /**
     * 验证 Manifest + artifact
     *
     * @param manifest 待验证 Manifest
     * @param artifactPath artifact 文件路径
     * @param opts 验证选项(含 pinned pubkey)
     * @throws com.muse.plugin.PluginException 验证失败
     */
    fun verify(manifest: PluginManifest, artifactPath: String, opts: VerifyOptions)

    /**
     * atomic swap:把 artifact 移到 active 路径
     *
     * 规则:
     *   - 同 sha256 已存在 → 跳过
     *   - 同 version 已存在 → 备份到 rollback/
     *   - 否则 → rename 到 active/<name>-<version>.so
     *
     * @return final path
     */
    fun swap(manifest: PluginManifest, artifactPath: String): String

    /**
     * 沙箱 smoke test
     *
     * 在隔离进程(或子进程)跑 smoke_test executable,验证:
     *   - artifact 能被加载
     *   - 基础 capability 可调用
     *   - 资源占用合理
     *
     * @return true 通过
     */
    suspend fun sandboxTest(manifest: PluginManifest, finalPath: String): Boolean

    /**
     * 激活 Plugin
     *
     * 加载 .so/.dylib/.dll,构造 MusePlugin 实例
     * 调用后 Plugin 进入可用状态
     *
     * @return MusePlugin 实例
     */
    suspend fun activate(manifest: PluginManifest, finalPath: String): MusePlugin

    /**
     * 卸载 Plugin
     *
     * 释放资源,逻辑 shutdown
     * 注:dlopen 过的 .so 不能强制卸载,内存占用依赖进程退出
     */
    fun deactivate(plugin: MusePlugin)

    /**
     * 卸载 active artifact(用于回滚)
     *
     * @return true 已卸载
     */
    fun uninstall(manifest: PluginManifest): Boolean
}
