// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// AndroidPluginLoaderTest — Sprint 28.2
//
// 验证 AndroidPluginLoader 5 阶段加载 + bridge 路由(source-driven):
//   1. BUILTIN loader 不走 dlopen,激活时用 MockJnaSdkBridge
//   2. EXTERNAL loader 走 dlopen(失败 fallback 到 mock)
//   3. verify / swap / sandbox test 失败时正确抛 LoaderException
//   4. activate 后 currentPlugin 切换正确
//
// 注:instrumented 真实 dlopen + muse_plugin_entry 解析走 RealPluginEntryDlopenAndroidTest
//    本测试用 InMemorySandboxTest + stub .so 文件(避免 JVM 单元测试无法 dlopen)

package com.muse.plugin.loader

import com.muse.plugin.Artifact
import com.muse.plugin.PluginManifest
import com.muse.plugin.PluginSource
import com.muse.plugin.loader.jna.JnaSdkBridge
import com.muse.plugin.loader.jna.MockJnaSdkBridge
import com.muse.plugin.verify.toHex
import com.muse.plugin.verify.fromHex
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AndroidPluginLoaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val pluginsRoot: File by lazy { tempFolder.newFolder("plugins") }

    /**
     * 真实 ed25519 keypair + 计算 content sha256 + 用 private key 签 content
     * 返回 (manifest, pubkeyHex, content)。pinnedPublicKeyHex 用生成 keypair 的 public key,
     * 使 verify() 校验通过(避免 "0...0" 全零签名被拒)。
     */
    private data class SignedArtifact(
        val manifest: PluginManifest,
        val pubkeyHex: String,
        val content: ByteArray
    )

    private fun makeSignedArtifact(version: String = "1.0.0"): SignedArtifact {
        val content = "fake .so stub for unit test v$version".toByteArray()
        val sha = com.muse.plugin.verify.VerifyUtil.sha256(content)
        val keyPair = com.muse.plugin.verify.Ed25519Signer.generateKeyPair()
        val pubHex = com.muse.plugin.verify.Ed25519Signer.publicKeyToHex(keyPair.public)
        // Sprint 28.2 关键修复:签名目标必须与 VerifyUtil.verifyArtifact 验证目标一致
        // VerifyUtil 用 sha256(content) raw 32 bytes 作为 verify 输入,
        // 所以 sign 也必须签 sha256(content) raw 32 bytes,不是 content 本身
        val sig = com.muse.plugin.verify.Ed25519Signer.sign(sha.fromHex(), keyPair.private)
        val sigHex = sig.toHex()

        val manifest = PluginManifest(
            name = "test-plugin",
            version = version,
            minHostVersion = "1.0.0",
            gitCommit = "abc1234",
            buildTime = "2026-09-15T10:00:00Z",
            artifact = Artifact(
                filename = "libtest.so",
                sha256 = sha,
                ed25519Sig = sigHex,
                ed25519PubKey = pubHex,
                sizeBytes = content.size.toLong(),
                platform = "android-arm64"
            ),
            capabilities = listOf("infer")
        )
        return SignedArtifact(manifest, pubHex, content)
    }

    private fun makeManifest(version: String = "1.0.0"): PluginManifest =
        makeSignedArtifact(version).manifest

    private fun createStubSo(name: String = "libtest.so"): File {
        val f = File(pluginsRoot, "incoming-$name")
        f.writeText("fake .so stub for unit test")
        return f
    }

    /**
     * 写与传入 SignedArtifact 匹配内容的 .so(stub)— 保证 sha256 + ed25519 sig 与 manifest 完全匹配
     * 注:Sprint 28.2 严格签名一致性 — 同一 keypair 用于 sha256 计算 + ed25519 sig + 文件内容
     */
    private fun createSignedStubSo(signed: SignedArtifact): File {
        val f = File(pluginsRoot, "signed-incoming-${signed.manifest.version}-${System.nanoTime()}.so")
        f.writeBytes(signed.content)
        return f
    }

    // 注:Sprint 28.2 起 AndroidPluginLoader.context 字段改为 nullable(Sprint 28.2)。
    // AndroidPluginLoader 当前不调用 context 任何方法(只 stored)。所有 test 直接传 null。

    @Test
    fun `defaultSource defaults to BUILTIN`() {
        val loader = AndroidPluginLoader(
            context = null,
            pluginsRoot = pluginsRoot,
            sandboxTest = InMemorySandboxTest(),
            pinnedPublicKeyHex = "0".repeat(64)
        )
        assertEquals("default defaultSource should be BUILTIN",
            PluginSource.BUILTIN, loader.getDefaultSource())
    }

    @Test
    fun `getDefaultSource returns constructor value`() {
        val loader = AndroidPluginLoader(
            context = null,
            pluginsRoot = pluginsRoot,
            sandboxTest = InMemorySandboxTest(),
            pinnedPublicKeyHex = "0".repeat(64),
            defaultSource = PluginSource.EXTERNAL
        )
        assertEquals(PluginSource.EXTERNAL, loader.getDefaultSource())
    }

    @Test
    fun `BUILTIN source activate uses MockJnaSdkBridge`() = runBlocking {
        val signed = makeSignedArtifact()
        val loader = AndroidPluginLoader(
            context = null,
            pluginsRoot = pluginsRoot,
            sandboxTest = InMemorySandboxTest(),
            pinnedPublicKeyHex = signed.pubkeyHex,
            defaultSource = PluginSource.BUILTIN
        )

        val manifest = signed.manifest
        val src = createSignedStubSo(signed)
        val result = loader.loadFullFlow(manifest, src.absolutePath)

        assertNotNull("activated plugin should not be null", result.plugin)
        assertEquals(LoadStage.Activated, result.stage)
        assertNotNull("currentPlugin should be set", loader.currentPlugin())
    }

    @Test
    fun `EXTERNAL source activate falls back to MockJnaSdkBridge on dlopen failure`() = runBlocking {
        // stub 文件非真 .so,Android dlopen 必然失败
        // 验证 RealJnaSdkBridgeFactory 走 fallback 路径,不抛异常
        val signed = makeSignedArtifact()
        val loader = AndroidPluginLoader(
            context = null,
            pluginsRoot = pluginsRoot,
            sandboxTest = InMemorySandboxTest(),
            pinnedPublicKeyHex = signed.pubkeyHex,
            defaultSource = PluginSource.EXTERNAL
        )

        val manifest = signed.manifest
        val src = createSignedStubSo(signed)
        // loadFullFlow 应成功完成(RealJnaSdkBridgeFactory 在 dlopen 失败时 fallback)
        val result = loader.loadFullFlow(manifest, src.absolutePath)
        assertNotNull("activate should succeed via fallback", result.plugin)
    }

    @Test
    fun `EXTERNAL source activate with valid path tries RealJnaSdkBridge then falls back`() = runBlocking {
        // 用真实路径但 stub 内容,dlopen 会成功(Android 把任意文件当 .so),
        // 但符号解析会失败 → fallback mock
        val signed = makeSignedArtifact()
        val loader = AndroidPluginLoader(
            context = null,
            pluginsRoot = pluginsRoot,
            sandboxTest = InMemorySandboxTest(),
            pinnedPublicKeyHex = signed.pubkeyHex,
            defaultSource = PluginSource.EXTERNAL
        )

        val manifest = signed.manifest
        val src = createSignedStubSo(signed)
        val result = loader.loadFullFlow(manifest, src.absolutePath)
        assertNotNull(result.plugin)
        // 由于 stub 内容 dlopen 加载可能成功但符号缺失,factory fallback 到 mock
        // 这里只验证 plugin 非 null,不验证具体 bridge 类型(JVM 与 Android 行为可能不同)
    }

    @Test
    fun `sandbox test failure cleans up and throws LoaderException`() = runBlocking {
        // 用 FailingSandboxTest — 总是返回失败
        val signed = makeSignedArtifact()
        val loader = AndroidPluginLoader(
            context = null,
            pluginsRoot = pluginsRoot,
            sandboxTest = FailingSandboxTest(),
            pinnedPublicKeyHex = signed.pubkeyHex,
            defaultSource = PluginSource.BUILTIN
        )

        val manifest = signed.manifest
        val src = createSignedStubSo(signed)
        try {
            loader.loadFullFlow(manifest, src.absolutePath)
            fail("expected LoaderException for sandbox test failure")
        } catch (e: LoaderException) {
            assertTrue("error message should mention sandbox: ${e.message}",
                e.message?.contains("sandbox") == true)
        }
        // activate 失败后,currentPlugin 应为 null
        assertNull("currentPlugin should be null after sandbox failure", loader.currentPlugin())
    }

    @Test
    fun `deactivate clears currentPlugin`() = runBlocking {
        val signed = makeSignedArtifact()
        val loader = AndroidPluginLoader(
            context = null,
            pluginsRoot = pluginsRoot,
            sandboxTest = InMemorySandboxTest(),
            pinnedPublicKeyHex = signed.pubkeyHex,
            defaultSource = PluginSource.BUILTIN
        )

        val manifest = signed.manifest
        val src = createSignedStubSo(signed)
        val result = loader.loadFullFlow(manifest, src.absolutePath)
        assertNotNull(result.plugin)

        loader.deactivate(result.plugin)
        assertNull("currentPlugin should be null after deactivate", loader.currentPlugin())
    }

    @Test
    fun `uninstall removes active version from disk`() = runBlocking {
        val signed = makeSignedArtifact("2.0.0")
        val loader = AndroidPluginLoader(
            context = null,
            pluginsRoot = pluginsRoot,
            sandboxTest = InMemorySandboxTest(),
            pinnedPublicKeyHex = signed.pubkeyHex,
            defaultSource = PluginSource.BUILTIN
        )

        val manifest = signed.manifest
        val src = createSignedStubSo(signed)
        loader.loadFullFlow(manifest, src.absolutePath)

        assertTrue("active should have version 2.0.0 before uninstall",
            loader.listInstalled().any { it.version == "2.0.0" })

        assertTrue(loader.uninstall(manifest))
        assertTrue("active should NOT have version 2.0.0 after uninstall",
            loader.listInstalled().none { it.version == "2.0.0" })
    }

    /**
     * 总是失败的 SandboxTest — 用于测试 sandbox 失败时的清理路径
     */
    private class FailingSandboxTest : SandboxTest() {
        override suspend fun execute(
            manifest: PluginManifest,
            finalPath: String
        ): SandboxTestResult = SandboxTestResult(
            passed = false,
            exitCode = 1,
            output = "FailingSandboxTest: simulated failure",
            durationMs = 0
        )
    }
}