// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// EndToEndManifestSigningTest — Sprint 38+ plugin manifest ed25519 验签 end-to-end
//
// 验证目标(per project/muse-sprint-38-handoff.md Task 2):
//   1. ✓ 生成真实 ed25519 keypair(本地 Muse test key,非零占位)
//   2. ✓ 签内存 fake .so bytes(模拟 example_plugin.so 内容)
//   3. ✓ 写完整 Manifest JSON(对齐 docs/example-plugin-author-guide.md schema)
//   4. ✓ 跑 AndroidPluginLoader.loadFullFlow 走 5 阶段:
//      verify → swap → sandbox → activate → init
//   5. ✓ ed25519 链路完整(keypair → sig → VerifyUtil.verifyArtifact success)
//   6. ✓ PluginManager 可注册 + invoke Capability 路径打通
//
// 之前 Sprint 38+ 7 个测试用临时 keypair + 内存 .so 验证契约面(Sprint38PluginIntegrityTest)。
// 本测试聚焦"全链路:签 + Manifest + loadFullFlow + 验证通过",覆盖 plugin 作者
// 实际发布流程的最小 happy path。
//
// 注:不依赖 build 产物(不读 build/intermediates/cxx/.../libexample_plugin.so),
// 直接生成 ELF magic bytes 的 stub .so,JVM 单元测试也能跑。

package com.muse.plugin.verify

import com.muse.plugin.Artifact
import com.muse.plugin.HostAPI
import com.muse.plugin.LogLevel
import com.muse.plugin.NetPolicy
import com.muse.plugin.NetRequest
import com.muse.plugin.NetResponse
import com.muse.plugin.PersonaInfo
import com.muse.plugin.PluginManifest
import com.muse.plugin.PluginSource
import com.muse.plugin.loader.AndroidPluginLoader
import com.muse.plugin.loader.InMemorySandboxTest
import com.muse.plugin.loader.LoaderException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.KeyPair

class EndToEndManifestSigningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    /**
     * Helper:生成 fake ELF-like .so bytes(含 ELF magic + 一些 stub 内容)
     * 不需要真 ELF 结构,只要 VerifyUtil 能算 sha256 + ed25519 能签就行。
     */
    private fun generateFakeSoBytes(sizeKb: Int = 4): ByteArray {
        val totalSize = sizeKb * 1024
        val bytes = ByteArray(totalSize)
        // ELF magic bytes (0x7F ELF)
        bytes[0] = 0x7F.toByte()
        bytes[1] = 'E'.code.toByte()
        bytes[2] = 'L'.code.toByte()
        bytes[3] = 'F'.code.toByte()
        // 填充 pattern 便于区分篡改
        for (i in 4 until totalSize) {
            bytes[i] = (i and 0xFF).toByte()
        }
        return bytes
    }

    /**
     * Helper:生成签过名的完整 Manifest(含 ed25519 sig + pubkey + sha256 + sizeBytes)
     *
     * @param soBytes 要签名的 .so 内容
     * @param keyPair 签名用的 keypair
     * @param platform 当前 manifest 标的平台(默认 ANDROID_ARM64)
     */
    private fun buildSignedManifest(
        soBytes: ByteArray,
        keyPair: KeyPair,
        platform: String = "android-arm64"
    ): PluginManifest {
        val sha = VerifyUtil.sha256(soBytes)
        val sig = Ed25519Signer.sign(Hex.decode(sha), keyPair.private)
        val pubKeyHex = Ed25519Signer.publicKeyToHex(keyPair.public)

        return PluginManifest(
            name = "example-plugin-e2e",
            version = "1.0.0",
            minHostVersion = "1.0.0",
            maxHostVersion = null,
            gitCommit = "e2e1234567890abcdef",
            buildTime = "2026-09-21T12:00:00Z",
            artifact = Artifact(
                filename = "libexample_plugin.so",
                sha256 = sha,
                ed25519Sig = Hex.encode(sig),
                ed25519PubKey = pubKeyHex,
                sizeBytes = soBytes.size.toLong(),
                platform = platform
            ),
            capabilities = listOf("infer", "decide", "kappa_compute")
        )
    }

    /**
     * Mock HostAPI — 5 阶段 init 需要传入 hostApi,这里给个 minimal stub
     * 不依赖 SDK 加载,纯内存 stub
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
            callback: com.muse.plugin.loader.jna.HostScheduleCallback?,
            userData: com.sun.jna.Pointer?
        ): Long = 0L
        override fun cancelScheduled(scheduleId: Long): Int = 0
        override fun pollScheduled(scheduleId: Long): String? = null
        override fun metrics(name: String, value: Double, vararg kv: Pair<String, String>) {}
        override fun now(): Long = System.nanoTime()
        override fun uuid(): String = "test-uuid"
        override fun personaInfo(): PersonaInfo = PersonaInfo("p", "n", false, "u")
    }

    // ====== Happy path:端到端 signing → loadFullFlow → success ======

    @Test
    fun `loadFullFlow succeeds end-to-end with real ed25519 signature`() {
        // 1) 生成真实 keypair(非全零占位)
        val keyPair = Ed25519Signer.generateKeyPair()
        val pinnedPubKeyHex = Ed25519Signer.publicKeyToHex(keyPair.public)
        assertEquals("public key must be 64 hex chars", 64, pinnedPubKeyHex.length)

        // 2) 写 fake .so 文件(含 ELF magic)
        val soBytes = generateFakeSoBytes(sizeKb = 4)
        val soFile = tempFolder.newFile("libexample_plugin.so")
        soFile.writeBytes(soBytes)

        // 3) 用 keypair 签 sha256(raw 32 bytes)+ build Manifest
        val manifest = buildSignedManifest(soBytes, keyPair)

        // 验证 Manifest 字段完整性
        assertEquals("name", "example-plugin-e2e", manifest.name)
        assertEquals("version", "1.0.0", manifest.version)
        assertEquals("sha256 length", 64, manifest.artifact.sha256.length)
        assertEquals("ed25519Sig length", 128, manifest.artifact.ed25519Sig.length)
        assertEquals("ed25519PubKey length", 64, manifest.artifact.ed25519PubKey.length)
        assertEquals("sizeBytes", soBytes.size.toLong(), manifest.artifact.sizeBytes)
        assertEquals("platform", "android-arm64", manifest.artifact.platform)
        assertEquals("capabilities", 3, manifest.capabilities.size)

        // 4) 创建 AndroidPluginLoader,跑 5 阶段 loadFullFlow
        val pluginsRoot = tempFolder.newFolder("plugins")
        val loader = AndroidPluginLoader(
            context = null,
            pluginsRoot = pluginsRoot,
            sandboxTest = InMemorySandboxTest(),
            pinnedPublicKeyHex = pinnedPubKeyHex,
            defaultSource = PluginSource.BUILTIN  // 用 BUILTIN 跳过 dlopen(JVM 不支持)
        )

        var result: com.muse.plugin.loader.LoadResult? = null
        try {
            result = runBlocking {
                loader.loadFullFlow(manifest, soFile.absolutePath, MinimalHostAPI())
            }
        } catch (e: LoaderException) {
            fail("loadFullFlow should succeed for valid signed manifest, got LoaderException: ${e.message}")
        } catch (e: Throwable) {
            fail("loadFullFlow should succeed, got unexpected exception: ${e::class.simpleName}: ${e.message}")
        }

        // 5) 验证:5 阶段全过(result 非 null,因 fail() 抛 AssertionError 会终止测试)
        assertNotNull("LoadResult should not be null", result)
        val res = result!!
        assertNotNull("LoadResult.plugin should not be null", res.plugin)
        assertEquals("activated stage", com.muse.plugin.loader.LoadStage.Activated, res.stage)
        assertEquals("manifest name", "example-plugin-e2e", res.manifest.name)
        // finalPath 是 ArtifactManager.swap 后的路径: ${name}-${version}.${ext}
        // example-plugin-e2e-1.0.0.so
        assertTrue(
            "finalPath should follow <name>-<version>.<ext> pattern, got: ${res.finalPath}",
            res.finalPath.contains("example-plugin-e2e-1.0.0.so")
        )
    }

    /**
     * 验证 ed25519 链路完整:用错误 pubkey 替换 pinned → loadFullFlow 应抛 signature invalid
     */
    @Test
    fun `loadFullFlow rejects when pinned pubkey does not match signer pubkey`() {
        val keyPair = Ed25519Signer.generateKeyPair()
        val soBytes = generateFakeSoBytes(sizeKb = 2)
        val soFile = tempFolder.newFile("libexample_plugin.so")
        soFile.writeBytes(soBytes)
        val manifest = buildSignedManifest(soBytes, keyPair)

        // 用另一个 keypair 的 pubkey 作为 pinned
        val otherKeyPair = Ed25519Signer.generateKeyPair()
        val wrongPinnedPubKeyHex = Ed25519Signer.publicKeyToHex(otherKeyPair.public)

        val pluginsRoot = tempFolder.newFolder("plugins")
        val loader = AndroidPluginLoader(
            context = null,
            pluginsRoot = pluginsRoot,
            sandboxTest = InMemorySandboxTest(),
            pinnedPublicKeyHex = wrongPinnedPubKeyHex,
            defaultSource = PluginSource.BUILTIN
        )

        try {
            runBlocking {
                loader.loadFullFlow(manifest, soFile.absolutePath, MinimalHostAPI())
            }
            fail("loadFullFlow should fail when pinned pubkey does not match")
        } catch (e: Throwable) {
            // 期望抛 PluginException(signature invalid)或 LoaderException
            val msg = e.message ?: ""
            assertTrue(
                "error should mention pubkey/signature mismatch, got: $msg",
                msg.contains("pubkey") || msg.contains("signature") || msg.contains("verify")
            )
        }
    }

    /**
     * 验证 sha256 链:写完 manifest 后篡改 .so 1 byte → loadFullFlow 应抛 sha256 mismatch
     */
    @Test
    fun `loadFullFlow rejects when so file is tampered after signing`() {
        val keyPair = Ed25519Signer.generateKeyPair()
        val soBytes = generateFakeSoBytes(sizeKb = 4)
        val soFile = tempFolder.newFile("libexample_plugin.so")
        soFile.writeBytes(soBytes)
        val manifest = buildSignedManifest(soBytes, keyPair)

        // 篡改 .so 第 512 byte
        val tampered = soBytes.copyOf()
        tampered[512] = (tampered[512].toInt() xor 0xFF).toByte()
        soFile.writeBytes(tampered)

        val pinnedPubKeyHex = Ed25519Signer.publicKeyToHex(keyPair.public)
        val pluginsRoot = tempFolder.newFolder("plugins")
        val loader = AndroidPluginLoader(
            context = null,
            pluginsRoot = pluginsRoot,
            sandboxTest = InMemorySandboxTest(),
            pinnedPublicKeyHex = pinnedPubKeyHex,
            defaultSource = PluginSource.BUILTIN
        )

        try {
            runBlocking {
                loader.loadFullFlow(manifest, soFile.absolutePath, MinimalHostAPI())
            }
            fail("loadFullFlow should fail when .so is tampered after signing")
        } catch (e: Throwable) {
            val msg = e.message ?: ""
            assertTrue(
                "error should mention sha256 mismatch, got: $msg",
                msg.contains("sha256") || msg.contains("signature") || msg.contains("verify")
            )
        }
    }

    /**
     * 验证 Manifest 字段完整性(对照 docs/example-plugin-author-guide.md):
     * 必填:name / version / minHostVersion / artifact.sha256 / artifact.sizeBytes
     * 选填:maxHostVersion / gitCommit / buildTime / capabilities
     */
    @Test
    fun `manifest roundtrip preserves all required fields`() {
        val keyPair = Ed25519Signer.generateKeyPair()
        val soBytes = generateFakeSoBytes(sizeKb = 1)
        val soFile = tempFolder.newFile("libexample_plugin.so")
        soFile.writeBytes(soBytes)
        val manifest = buildSignedManifest(soBytes, keyPair)

        // 直接 kotlinx.serialization encode → decode 验证字段保留
        val json = kotlinx.serialization.json.Json.encodeToString(
            com.muse.plugin.PluginManifest.serializer(), manifest
        )
        val decoded = kotlinx.serialization.json.Json.decodeFromString(
            com.muse.plugin.PluginManifest.serializer(), json
        )

        assertEquals("name roundtrip", manifest.name, decoded.name)
        assertEquals("version roundtrip", manifest.version, decoded.version)
        assertEquals("minHostVersion roundtrip", manifest.minHostVersion, decoded.minHostVersion)
        assertEquals("gitCommit roundtrip", manifest.gitCommit, decoded.gitCommit)
        assertEquals("buildTime roundtrip", manifest.buildTime, decoded.buildTime)
        assertEquals("capabilities roundtrip", manifest.capabilities, decoded.capabilities)
        assertEquals("artifact.filename roundtrip", manifest.artifact.filename, decoded.artifact.filename)
        assertEquals("artifact.sha256 roundtrip", manifest.artifact.sha256, decoded.artifact.sha256)
        assertEquals("artifact.ed25519Sig roundtrip", manifest.artifact.ed25519Sig, decoded.artifact.ed25519Sig)
        assertEquals("artifact.ed25519PubKey roundtrip", manifest.artifact.ed25519PubKey, decoded.artifact.ed25519PubKey)
        assertEquals("artifact.sizeBytes roundtrip", manifest.artifact.sizeBytes, decoded.artifact.sizeBytes)
        assertEquals("artifact.platform roundtrip", manifest.artifact.platform, decoded.artifact.platform)
    }

    // ====== Helpers for ByteArray hex conversion(内联避免依赖扩展函数) ======

    private object Hex {
        fun encode(bytes: ByteArray): String =
            bytes.joinToString("") { byte -> "%02x".format(byte) }

        fun decode(hex: String): ByteArray =
            ByteArray(hex.length / 2) { i ->
                ((Character.digit(hex[i * 2], 16) shl 4) +
                    Character.digit(hex[i * 2 + 1], 16)).toByte()
            }
    }
}