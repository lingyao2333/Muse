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
import com.muse.plugin.PluginSource
import com.muse.plugin.loader.jna.JnaMusePluginAdapter
import com.muse.plugin.loader.jna.JnaSdkBridge
import com.muse.plugin.loader.jna.RealJnaSdkBridgeFactory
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
 *     pinnedPublicKeyHex = ...,
 *     defaultSource = PluginSource.BUILTIN  // 或 EXTERNAL(运行时下载/用户导入)
 * )
 *
 * val result = loader.loadFullFlow(manifest, artifactPath)
 * ```
 *
 * Sprint 28.2 升级:
 *   - 移除 `bridgeFactory` 自定义 lambda(Sprint 27.3 旧机制)
 *   - 新增 `defaultSource: PluginSource` 控制 dlopen 路径(BUILTIN 用 mock,
 *     EXTERNAL 走 RealJnaSdkBridge + dlopen + muse_plugin_entry 解析)
 *   - RealJnaSdkBridgeFactory 在 dlopen 失败时 fallback 到 MockJnaSdkBridge,
 *     保证 Plugin SPI 流程不中断(PluginManager Sprint 28.1 fallback 语义)
 */
class AndroidPluginLoader(
    @Suppress("unused") private val context: Context? = null,
    private val pluginsRoot: File,
    private val sandboxTest: SandboxTest,
    private val pinnedPublicKeyHex: String,
    private val defaultSource: PluginSource = PluginSource.BUILTIN,
    /**
     * Sprint 36+:emulator 测试容错 — 跳过 ed25519 验签
     * (某些 Android emulator 无 java.security.Ed25519 KeyFactory)。
     * 生产路径用 default false。
     */
    private val skipEd25519Verify: Boolean = false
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
                currentPlatform = com.muse.plugin.Platform.ANDROID_ARM64,
                skipEd25519Verify = skipEd25519Verify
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
            // Sprint 28.2:dlopen 路径 + 入口符号解析走 RealJnaSdkBridgeFactory
            //
            // 1) BUILTIN 路径(SDK 内嵌)→ MockJnaSdkBridge(Sprint 28.3 work 替换为
            //    inline SDK bridge,即直接走 :core:hongyuan JNA 接口)
            // 2) EXTERNAL 路径(运行时下载/用户导入)→ RealJnaSdkBridge:
            //    - System.load(finalPath) Android dlopen
            //    - 解析 muse_plugin_entry 符号(回退 HongyuanSDK_GetPluginEntry)
            //    - invoke 拿 opaque handle
            //    - capability dispatch 仍 Sprint 28.3 work(RealJnaSdkBridge
            //      方法暂时抛 PluginException(INTERNAL_ERROR, "Sprint 28.3 work"))
            //
            // 注:Android System.loadLibrary 不能 dlclose,需进程退出才释放;
            // 但 dlopen 同一 .so 多次是幂等的

            // 步骤 1:dlopen(EXTERNAL 时必须)— Sprint 28.2 容错:dlopen 失败不抛异常,
            // 让 RealJnaSdkBridgeFactory 走 fallback 路径。Android dlopen 限制:
            // .so 已 dlopen 后进程退出才释放;但同一 .so 多次 dlopen 幂等
            if (defaultSource == PluginSource.EXTERNAL && finalPath !in loadedPaths) {
                try {
                    System.load(finalPath)
                    loadedPaths.add(finalPath)
                    Log.i(TAG, "dlopen'd external plugin: $finalPath")
                } catch (e: UnsatisfiedLinkError) {
                    // 容错:log warning 后继续,让 RealJnaSdkBridgeFactory 处理 fallback
                    // (factory 内部仍会尝试 dlopen,失败后 fallback MockJnaSdkBridge)
                    Log.w(TAG, "pre-dlopen failed for $finalPath: ${e.message} — " +
                        "factory will attempt fallback")
                }
            }

            // 步骤 2:构造 JnaSdkBridge(source-driven factory)
            val bridge: JnaSdkBridge = RealJnaSdkBridgeFactory.createOrFallback(
                source = defaultSource,
                finalPath = if (defaultSource == PluginSource.EXTERNAL) finalPath else null
            )
            Log.i(TAG, "bridge constructed: source=$defaultSource, " +
                "type=${bridge::class.java.simpleName}, " +
                "finalPath=${if (defaultSource == PluginSource.EXTERNAL) finalPath else "(BUILTIN, no dlopen)"}")

            // 步骤 3:构造 MusePlugin(通过 JNA 桥接)
            val plugin = JnaMusePluginAdapter(manifest, bridge, null)

            // 步骤 4:替换当前 plugin(若有)
            currentPlugin?.shutdown()
            currentPlugin = plugin

            Log.i(TAG, "activated: ${manifest.name} v${manifest.version} " +
                "via $defaultSource source")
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
     * 获取 defaultSource 配置(Sprint 28.2 PluginManager 用于校验调用对齐)
     */
    fun getDefaultSource(): PluginSource = defaultSource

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
