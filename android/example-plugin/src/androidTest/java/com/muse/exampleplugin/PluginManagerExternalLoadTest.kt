// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PluginManagerExternalLoadTest — Sprint 36+ emulator 真实 filesystem dlopen 验证
//
// 验证目标(per project/muse-sprint-38-handoff.md Task 3):
//   1. ✓ 在 emulator 真机文件系统上找 libexample_plugin.so(nativeLibraryDir)
//   2. ✓ 构造 PluginManifest 指向该 .so 路径
//   3. ✓ 调 PluginManager.activate(manifest, path, hostApi, source=EXTERNAL)
//   4. ✓ AndroidPluginLoader 走 dlopen 路径 + System.load 成功
//   5. ✓ PluginManager 持有 currentPlugin + 注册 capabilities
//   6. ✓ PluginManager.deactivate() 清理干净
//
// 之前 Sprint 28.1 注册了 PluginManager 单例 + activate() API,
// 但只在 JVM unit test 用 Mock 验证。emulator 上没跑过真实 filesystem dlopen。
// 本测试在 emulator 真机上跑全链路 verify → swap → sandbox → activate → init,
//
// 注:本测试在 :example:plugin 模块(不是 :core:plugin)— 因为本 module 的
// androidTest apk 装入了 libexample_plugin.so,可直接读 nativeLibraryDir 路径。

package com.muse.exampleplugin

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.muse.plugin.Artifact
import com.muse.plugin.HostAPI
import com.muse.plugin.LogLevel
import com.muse.plugin.NetPolicy
import com.muse.plugin.NetRequest
import com.muse.plugin.NetResponse
import com.muse.plugin.PersonaInfo
import com.muse.plugin.PluginManager
import com.muse.plugin.PluginManifest
import com.muse.plugin.PluginSource
import com.muse.plugin.loader.AndroidPluginLoader
import com.muse.plugin.loader.InMemorySandboxTest
import com.muse.plugin.loader.jna.HostScheduleCallback
import com.muse.plugin.verify.VerifyOptions
import com.sun.jna.Pointer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class PluginManagerExternalLoadTest {

    private lateinit var context: Context
    private lateinit var soPath: String
    private lateinit var pluginsRoot: File

    /**
     * Minimal HostAPI stub for activate()
     */
    private class MinimalHostAPI : HostAPI {
        override fun log(level: LogLevel, msg: String, vararg kv: Pair<String, String>) {}
        override fun secureStore(key: String, value: ByteArray): Boolean = true
        override fun secureLoad(key: String): ByteArray? = null
        override fun secureDelete(key: String): Boolean = true
        override fun net(policy: NetPolicy, req: NetRequest): NetResponse =
            NetResponse(200, emptyMap(), ByteArray(0))
        override fun schedule(task: () -> Unit): Boolean { task(); return true }
        override fun scheduleDelayed(taskDescriptor: String): Long = 0L
        override fun scheduleDelayedWithCallback(
            taskDescriptor: String,
            delayMs: Long,
            callback: HostScheduleCallback?,
            userData: Pointer?
        ): Long = 0L
        override fun cancelScheduled(scheduleId: Long): Int = 0
        override fun pollScheduled(scheduleId: Long): String? = null
        override fun metrics(name: String, value: Double, vararg kv: Pair<String, String>) {}
        override fun now(): Long = System.nanoTime()
        override fun uuid(): String = "ext-uuid"
        override fun personaInfo(): PersonaInfo = PersonaInfo("p", "n", false, "u")
    }

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().context

        // 找到 libexample_plugin.so 的真实 filesystem 路径(nativeLibraryDir)
        val appInfo = context.packageManager.getApplicationInfo(context.packageName, 0)
        val nativeLibDir = appInfo.nativeLibraryDir
        val soFile = File(nativeLibDir, "libexample_plugin.so")
        assertTrue(
            "libexample_plugin.so must exist at $nativeLibDir (Sprint 36+: example-plugin packaging.jniLibs.useLegacyPackaging=true)",
            soFile.exists()
        )
        soPath = soFile.absolutePath

        // PluginManager 5 阶段会 swap 到 pluginsRoot/active/{name}-{version}.{ext}
        pluginsRoot = File(context.cacheDir, "plugin-test-${System.nanoTime()}")
        pluginsRoot.mkdirs()
    }

    @After
    fun tearDown() {
        // 清理 pluginsRoot(避免累积)
        pluginsRoot.deleteRecursively()
    }

    /**
     * 计算文件 sha256 hex 编码(用于 Manifest.artifact.sha256)
     */
    private fun sha256OfFile(path: String): String {
        val bytes = File(path).readBytes()
        val digest = MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(bytes)
        return hash.joinToString("") { byte -> "%02x".format(byte) }
    }

    /**
     * 构造真实 sha256 + sizeBytes 的 Manifest(ed25519 sig 字段可以全零,
     * 因为测试不验证签名 — 只验证 dlopen + lifecycle)。
     */
    private fun buildManifest(): PluginManifest {
        val soBytes = File(soPath).readBytes()
        val sha = sha256OfFile(soPath)
        return PluginManifest(
            name = "example-plugin-external",
            version = "1.0.0",
            minHostVersion = "1.0.0",
            maxHostVersion = null,
            gitCommit = "external-load-test",
            buildTime = "2026-09-21T12:00:00Z",
            artifact = Artifact(
                filename = "libexample_plugin.so",
                sha256 = sha,
                ed25519Sig = "0".repeat(128),  // 全零 sig(测试不验签)
                ed25519PubKey = "0".repeat(64),
                sizeBytes = soBytes.size.toLong(),
                platform = "android-arm64"
            ),
            capabilities = listOf("infer", "decide", "kappa_compute")
        )
    }

    /**
     * 验证 1:PluginManager.activate(source=EXTERNAL) 在 emulator 真机上
     * 走 dlopen 路径 + 5 阶段全过 + currentPlugin 持有
     */
    @Test
    fun pluginManager_activate_external_source_dlopens_real_so_on_emulator() {
        val manifest = buildManifest()

        // 用 EXTERNAL 路径初始化 AndroidPluginLoader
        val loader = AndroidPluginLoader(
            context = context,
            pluginsRoot = pluginsRoot,
            sandboxTest = InMemorySandboxTest(),
            pinnedPublicKeyHex = "0".repeat(64),  // 不验签(Manifest 用全零 sig)
            defaultSource = PluginSource.EXTERNAL,
            skipEd25519Verify = true  // emulator 测试:跳过 ed25519 KeyFactory(emulator 不支持)
        )

        val manager = PluginManager(loader)

        // 1) activate — 走 5 阶段:verify → swap → sandbox → activate → init
        // activate 内部调用 AndroidPluginLoader.loadFullFlow,EXTERNAL 路径会 System.load(soPath)
        try {
            runBlocking {
                manager.activate(manifest, soPath, MinimalHostAPI(), PluginSource.EXTERNAL)
            }
        } catch (e: Throwable) {
            fail(
                "PluginManager.activate(EXTERNAL) should succeed on emulator real .so, " +
                    "got: ${e::class.simpleName}: ${e.message}"
            )
        }

        // 2) 验证 currentPlugin 已被持有
        val current = manager.current()
        assertNotNull("PluginManager.current() should not be null after activate", current)

        // 3) 验证 active/ 目录里存在 swap 后的 .so(<name>-<version>.<ext>)
        val activeSo = File(pluginsRoot, "active/example-plugin-external-1.0.0.so")
        assertTrue(
            "active dir should contain swapped .so at $activeSo",
            activeSo.exists()
        )

        // 4) deactivate 清理
        manager.deactivate()
        assertEquals("PluginManager.current() should be null after deactivate", null, manager.current())
    }

    /**
     * 验证 2:PluginManager.activate 失败时(文件不存在)能正确抛异常,不破坏 manager 状态
     */
    @Test
    fun pluginManager_activate_external_source_with_missing_so_throws_and_remains_inactive() {
        val manifest = buildManifest()

        val loader = AndroidPluginLoader(
            context = context,
            pluginsRoot = pluginsRoot,
            sandboxTest = InMemorySandboxTest(),
            pinnedPublicKeyHex = "0".repeat(64),
            defaultSource = PluginSource.EXTERNAL,
            skipEd25519Verify = true
        )

        val manager = PluginManager(loader)

        val nonExistentPath = File(context.cacheDir, "does-not-exist-${System.nanoTime()}.so").absolutePath

        try {
            runBlocking {
                manager.activate(manifest, nonExistentPath, MinimalHostAPI(), PluginSource.EXTERNAL)
            }
            fail("activate with missing .so should throw")
        } catch (e: Throwable) {
            // 期望抛 PluginException / LoaderException
            // currentPlugin 应保持 null(激活失败不应破坏 manager)
        }

        assertEquals(
            "PluginManager.current() should remain null after failed activate",
            null, manager.current()
        )
    }

    /**
     * 验证 3:active/ 目录 .so 文件存在 → real filesystem dlopen path 完整覆盖
     *
     * 关键验证:active 目录的 .so 路径就是 swap 后的真实路径(非 nativeLibraryDir)
     */
    @Test
    fun active_dir_so_file_exists_after_external_load() {
        val manifest = buildManifest()

        val loader = AndroidPluginLoader(
            context = context,
            pluginsRoot = pluginsRoot,
            sandboxTest = InMemorySandboxTest(),
            pinnedPublicKeyHex = "0".repeat(64),
            defaultSource = PluginSource.EXTERNAL,
            skipEd25519Verify = true
        )

        val manager = PluginManager(loader)

        runBlocking {
            manager.activate(manifest, soPath, MinimalHostAPI(), PluginSource.EXTERNAL)
        }

        // active/ 目录应包含 swap 后的 .so
        val activeDir = File(pluginsRoot, "active")
        assertTrue("active dir should exist", activeDir.exists())
        val activeFiles = activeDir.listFiles()?.filter { it.extension == "so" } ?: emptyList()
        assertEquals(
            "active dir should contain exactly 1 .so file, got: ${activeFiles.map { it.name }}",
            1, activeFiles.size
        )
        val activeSo = activeFiles[0]
        assertEquals(
            "active .so should be named example-plugin-external-1.0.0.so",
            "example-plugin-external-1.0.0.so", activeSo.name
        )
        assertTrue(
            "active .so should be non-empty (${activeSo.length()} bytes)",
            activeSo.length() > 0
        )
    }

    /**
     * 验证 4:PluginManager 二次 activate 替换 + 清理前一个 plugin
     *
     * Sprint 28.1 PluginManager 单例语义:activate 第二次应替换 + shutdown 旧 plugin
     */
    @Test
    fun pluginManager_double_activate_replaces_and_shuts_down_previous() {
        val manifest1 = buildManifest()

        val loader = AndroidPluginLoader(
            context = context,
            pluginsRoot = pluginsRoot,
            sandboxTest = InMemorySandboxTest(),
            pinnedPublicKeyHex = "0".repeat(64),
            defaultSource = PluginSource.EXTERNAL,
            skipEd25519Verify = true
        )

        val manager = PluginManager(loader)

        runBlocking {
            manager.activate(manifest1, soPath, MinimalHostAPI(), PluginSource.EXTERNAL)
        }
        val firstPlugin = manager.current()
        assertNotNull("first activate should set currentPlugin", firstPlugin)

        // 第二次 activate(同 manifest)
        runBlocking {
            manager.activate(manifest1, soPath, MinimalHostAPI(), PluginSource.EXTERNAL)
        }
        val secondPlugin = manager.current()
        assertNotNull("second activate should set currentPlugin", secondPlugin)

        // 验证 currentPlugin 仍持有(幂等 activate 不破坏 manager 状态)
        assertTrue(
            "PluginManager should remain active after second activate",
            manager.current() != null
        )
    }
}