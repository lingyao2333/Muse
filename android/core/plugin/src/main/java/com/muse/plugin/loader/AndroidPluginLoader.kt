// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// AndroidPluginLoader — Android 平台 PluginLoader 实装(Sprint 27.3)
//
// 5 阶段流程:
//   1. verify   — sha256 + ed25519 + pinned pubkey
//   2. swap     — atomic rename 到 active 目录
//   3. sandbox  — 子进程跑 smoke test
//   4. activate — System.loadLibrary + 构造 MusePlugin
//   5. (running) — Plugin 可用

package com.muse.plugin.loader

import android.content.Context
import android.util.Log
import com.muse.plugin.HostAPI
import com.muse.plugin.MusePlugin
import com.muse.plugin.PluginManifest
import com.muse.plugin.loader.jna.JnaMusePluginAdapter
import com.muse.plugin.loader.jna.JnaSdkBridge
import com.muse.plugin.loader.jna.MockJnaSdkBridge
import com.muse.plugin.verify.VerifyOptions
import com.muse.plugin.verify.VerifyUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * AndroidPluginLoader — Android 平台 PluginLoader 实装
 *
 * 用法:
 * ```
 * val loader = AndroidPluginLoader(
 *     context = appContext,
 *     pluginsRoot = File(appContext.filesDir, "plugins"),
 *     sandboxTest = InMemorySandboxTest(), // 或 AndroidProcessSandboxTest
 *     pinnedPublicKeyHex = ...
 * )
 *
 * val result = loader.loadFullFlow(manifest, artifactPath)
 * ```
 */
class AndroidPluginLoader(
    private val context: Context,
    private val pluginsRoot: File,
    private val sandboxTest: SandboxTest,
    private val pinnedPublicKeyHex: String,
    private val bridgeFactory: () -> JnaSdkBridge = { MockJnaSdkBridge() }
) : PluginLoader {

    private val artifactManager = ArtifactManager(pluginsRoot)

    // Track currently loaded .so paths(防止重复 System.loadLibrary)
    private val loadedPaths = mutableSetOf<String>()

    // Currently active Plugin
    private var currentPlugin: MusePlugin? = null

    /**
     * 完整 5 阶段加载流程(便捷方法)
     */
    suspend fun loadFullFlow(
        manifest: PluginManifest,
        artifactPath: String,
        hostApi: HostAPI? = null
    ): LoadResult {
        // 1) Verify
        verify(
            manifest,
            artifactPath,
            VerifyOptions(
                pinnedPublicKeyHex = pinnedPublicKeyHex,
                currentPlatform = com.muse.plugin.Platform.ANDROID_ARM64
            )
        )

        // 2) Swap
        val finalPath = swap(manifest, artifactPath)

        // 3) Sandbox test
        val passed = sandboxTest(manifest, finalPath)
        if (!passed) {
            // 清理已 swap 的版本
            artifactManager.uninstall(manifest)
            throw LoaderException("sandbox test failed for ${manifest.name} v${manifest.version}")
        }

        // 4) Activate
        val plugin = activate(manifest, finalPath)

        // 5) Init(host)
        if (hostApi != null) {
            plugin.init(hostApi)
        }

        return LoadResult(
            plugin = plugin,
            manifest = manifest,
            finalPath = finalPath,
            stage = LoadStage.Activated
        )
    }

    override fun verify(manifest: PluginManifest, artifactPath: String, opts: VerifyOptions) {
        VerifyUtil.verifyArtifact(manifest, artifactPath, opts)
        Log.i(TAG, "verified: ${manifest.name} v${manifest.version}")
    }

    override fun swap(manifest: PluginManifest, artifactPath: String): String {
        val finalPath = artifactManager.swap(manifest, artifactPath)
        Log.i(TAG, "swapped: $finalPath")
        return finalPath
    }

    override suspend fun sandboxTest(manifest: PluginManifest, finalPath: String): Boolean {
        val result = sandboxTest.execute(manifest, finalPath)
        Log.i(TAG, "sandbox test: ${result.passed}, exit=${result.exitCode}, duration=${result.durationMs}ms")
        if (!result.passed) {
            Log.w(TAG, "sandbox test output:\n${result.output}")
        }
        return result.passed
    }

    override suspend fun activate(manifest: PluginManifest, finalPath: String): MusePlugin =
        withContext(Dispatchers.IO) {
            // Android System.loadLibrary 不能 dlclose,需进程退出才释放
            // 但 dlopen 同一 .so 多次是幂等的
            if (finalPath !in loadedPaths) {
                try {
                    System.load(finalPath)
                    loadedPaths.add(finalPath)
                    Log.i(TAG, "loaded: $finalPath")
                } catch (e: UnsatisfiedLinkError) {
                    throw LoaderException("System.loadLibrary failed for $finalPath: ${e.message}", e)
                }
            }

            // 构造 MusePlugin(通过 JNA 桥接现有 SDK)
            val bridge = bridgeFactory()
            val plugin = JnaMusePluginAdapter(manifest, bridge, null)

            // 替换当前 plugin(若有)
            currentPlugin?.shutdown()
            currentPlugin = plugin

            Log.i(TAG, "activated: ${manifest.name} v${manifest.version}")
            plugin
        }

    override fun deactivate(plugin: MusePlugin) {
        try {
            plugin.shutdown()
            if (plugin === currentPlugin) {
                currentPlugin = null
            }
            Log.i(TAG, "deactivated plugin")
        } catch (e: Throwable) {
            Log.w(TAG, "deactivate error", e)
        }
    }

    override fun uninstall(manifest: PluginManifest): Boolean {
        val result = artifactManager.uninstall(manifest)
        // 不卸载 .so(Android 限制)
        return result
    }

    /**
     * 获取当前激活的 Plugin
     */
    fun currentPlugin(): MusePlugin? = currentPlugin

    /**
     * 列出已安装的所有 Plugin 版本
     */
    fun listInstalled(): List<ActiveConfig> = artifactManager.listActive()

    /**
     * 列出 rollback 历史
     */
    fun listRollback(): List<File> = artifactManager.listRollback()

    /**
     * 读取当前激活配置
     */
    fun readActive(): ActiveConfig? = artifactManager.readActiveConfig()

    companion object {
        private const val TAG = "AndroidPluginLoader"
    }
}
