// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Sprint38PluginIntegrityTest — Sprint 38+ 端到端 plugin integrity 验证测试
//
// 验证 VerifyUtil.verifyArtifact 完整覆盖 6 个失败路径:
//   1. ✓ Success 路径:sign .so + build Manifest + verify → pass
//   2. ✗ Sha256 不匹配:.so 被改 1 byte → throw sha256 mismatch
//   3. ✗ Ed25519 signature 错:sig 改 1 byte → throw signature invalid
//   4. ✗ Pinned pubkey 不匹配:用错误 pubkey → throw signature invalid
//   5. ✗ Size 不一致:manifest.sizeBytes + 1 → throw size mismatch
//   6. ✗ Platform 不匹配:currentPlatform = x86 vs manifest = arm64 → throw platform mismatch
//   7. ✗ Manifest 字段缺失:artifact.filename 空 → throw artifact corrupted
//
// 对应 :example:plugin checkPluginIntegrity Gradle 任务(Sprint 38+):
//   - Gradle 端检查 .so sha256 与 pinned 文件一致(防止 .so 被替换)
//   - 运行时 VerifyUtil 检查 sha256 + ed25519 + size + platform(pubkey)(防篡改)
//
// 注:测试 fixture 用内存 .so 字节(不是真实 example_plugin.so),避免依赖 build 产物。

package com.muse.plugin.verify

import com.muse.plugin.Artifact
import com.muse.plugin.ErrorCode
import com.muse.plugin.Platform
import com.muse.plugin.PluginException
import com.muse.plugin.PluginManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.KeyPair

class Sprint38PluginIntegrityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    /**
     * 工具:生成签过名的 Manifest + 写入 temp dir + 返 artifact path
     */
    private fun signedArtifact(
        soBytes: ByteArray,
        kp: KeyPair = Ed25519Signer.generateKeyPair(),
        platform: String = Platform.ANDROID_ARM64.string
    ): Triple<File, PluginManifest, KeyPair> {
        val sha = VerifyUtil.sha256(soBytes)
        val sig = Ed25519Signer.sign(Hex.decode(sha), kp.private)
        val soFile = tempFolder.newFile("libexample_plugin.so")
        soFile.writeBytes(soBytes)

        val artifact = Artifact(
            filename = soFile.name,
            sha256 = sha,
            ed25519Sig = Hex.encode(sig),
            ed25519PubKey = Ed25519Signer.publicKeyToHex(kp.public),
            sizeBytes = soBytes.size.toLong(),
            platform = platform
        )
        val manifest = PluginManifest(
            name = "example-plugin",
            version = "1.0.0",
            minHostVersion = "1.0.0",
            maxHostVersion = null,
            gitCommit = "abcdef1234567890",
            buildTime = "2026-09-21T15:00:00Z",
            artifact = artifact,
            capabilities = listOf("infer", "decide", "kappa_compute")
        )
        return Triple(soFile, manifest, kp)
    }

    // ====== ✓ Success path ======

    @Test
    fun `verifyArtifact passes for valid signed artifact`() {
        val soBytes = ByteArray(1024) { (it and 0xFF).toByte() }
        val (soFile, manifest, kp) = signedArtifact(soBytes)

        val opts = VerifyOptions(
            pinnedPublicKeyHex = Ed25519Signer.publicKeyToHex(kp.public),
            currentPlatform = Platform.ANDROID_ARM64
        )

        // 不应抛异常
        try {
            VerifyUtil.verifyArtifact(manifest, soFile.absolutePath, opts)
        } catch (e: PluginException) {
            fail("verifyArtifact should pass for valid artifact, got: ${e.errorCode} ${e.message}")
        }
    }

    // ====== ✗ Failure paths ======

    @Test
    fun `verifyArtifact rejects when sha256 mismatches due to tampered file`() {
        val soBytes = ByteArray(1024) { (it and 0xFF).toByte() }
        val (soFile, manifest, kp) = signedArtifact(soBytes)

        // 篡改 .so:覆盖中间 1 byte
        val tamperedBytes = soBytes.copyOf()
        tamperedBytes[512] = (tamperedBytes[512].toInt() xor 0x01).toByte()
        soFile.writeBytes(tamperedBytes)

        val opts = VerifyOptions(
            pinnedPublicKeyHex = Ed25519Signer.publicKeyToHex(kp.public),
            currentPlatform = Platform.ANDROID_ARM64
        )

        try {
            VerifyUtil.verifyArtifact(manifest, soFile.absolutePath, opts)
            fail("should throw sha256 mismatch")
        } catch (e: PluginException) {
            assertEquals(ErrorCode.PLUGIN_SIGNATURE_INVALID, e.errorCode)
            assertTrue(
                "error message should mention sha256 mismatch, got: ${e.message}",
                e.message!!.contains("sha256 mismatch")
            )
        }
    }

    @Test
    fun `verifyArtifact rejects when ed25519 signature is corrupted`() {
        val soBytes = ByteArray(1024) { (it and 0xFF).toByte() }
        val (soFile, manifest, kp) = signedArtifact(soBytes)

        // 篡改 sig(改 1 byte hex)
        val corruptedSigHex = manifest.artifact.ed25519Sig.toCharArray().also {
            it[0] = if (it[0] == '0') '1' else '0'
        }.concatToString()

        val corruptedArtifact = manifest.artifact.copy(ed25519Sig = corruptedSigHex)
        val corruptedManifest = manifest.copy(artifact = corruptedArtifact)

        val opts = VerifyOptions(
            pinnedPublicKeyHex = Ed25519Signer.publicKeyToHex(kp.public),
            currentPlatform = Platform.ANDROID_ARM64
        )

        try {
            VerifyUtil.verifyArtifact(corruptedManifest, soFile.absolutePath, opts)
            fail("should throw signature invalid")
        } catch (e: PluginException) {
            assertEquals(ErrorCode.PLUGIN_SIGNATURE_INVALID, e.errorCode)
        }
    }

    @Test
    fun `verifyArtifact rejects when pinned pubkey does not match manifest pubkey`() {
        val soBytes = ByteArray(1024) { (it and 0xFF).toByte() }
        val (soFile, manifest, _) = signedArtifact(soBytes)

        // 用另一个 keypair 的 pubkey 作为 pinned
        val otherKp = Ed25519Signer.generateKeyPair()
        val opts = VerifyOptions(
            pinnedPublicKeyHex = Ed25519Signer.publicKeyToHex(otherKp.public),
            currentPlatform = Platform.ANDROID_ARM64
        )

        try {
            VerifyUtil.verifyArtifact(manifest, soFile.absolutePath, opts)
            fail("should throw pubkey mismatch")
        } catch (e: PluginException) {
            // pubkey 不匹配在 sha256 校验之前(更便宜的检查,优先抛)
            assertEquals(ErrorCode.PLUGIN_SIGNATURE_INVALID, e.errorCode)
            assertTrue(
                "error message should mention pubkey mismatch, got: ${e.message}",
                e.message!!.contains("pubkey")
            )
        }
    }

    @Test
    fun `verifyArtifact rejects when size does not match manifest`() {
        val soBytes = ByteArray(1024) { (it and 0xFF).toByte() }
        val (soFile, manifest, kp) = signedArtifact(soBytes)

        // manifest.sizeBytes + 1 → 期望 sha256 先通过(因为 .so 未变),ed25519 也通过(size 与签名无关)
        // 最后 size 检查失败
        val wrongSizeArtifact = manifest.artifact.copy(sizeBytes = (soBytes.size + 1).toLong())
        val wrongSizeManifest = manifest.copy(artifact = wrongSizeArtifact)

        val opts = VerifyOptions(
            pinnedPublicKeyHex = Ed25519Signer.publicKeyToHex(kp.public),
            currentPlatform = Platform.ANDROID_ARM64,
            strictSize = true
        )

        try {
            VerifyUtil.verifyArtifact(wrongSizeManifest, soFile.absolutePath, opts)
            fail("should throw size mismatch")
        } catch (e: PluginException) {
            assertEquals(ErrorCode.PLUGIN_ARTIFACT_CORRUPTED, e.errorCode)
            assertTrue(
                "error message should mention size mismatch, got: ${e.message}",
                e.message!!.contains("size mismatch")
            )
        }
    }

    @Test
    fun `verifyArtifact rejects when currentPlatform mismatches manifest platform`() {
        val soBytes = ByteArray(1024) { (it and 0xFF).toByte() }
        // manifest.platform = arm64,运行时 platform = x86_64
        val (soFile, manifest, kp) = signedArtifact(soBytes, platform = Platform.ANDROID_ARM64.string)

        val opts = VerifyOptions(
            pinnedPublicKeyHex = Ed25519Signer.publicKeyToHex(kp.public),
            currentPlatform = Platform.ANDROID_X86_64
        )

        try {
            VerifyUtil.verifyArtifact(manifest, soFile.absolutePath, opts)
            fail("should throw platform mismatch")
        } catch (e: PluginException) {
            assertEquals(ErrorCode.PLUGIN_ARTIFACT_CORRUPTED, e.errorCode)
            assertTrue(
                "error message should mention platform mismatch, got: ${e.message}",
                e.message!!.contains("platform mismatch")
            )
        }
    }

    @Test
    fun `verifyArtifact rejects when artifact filename is empty`() {
        val soBytes = ByteArray(1024) { (it and 0xFF).toByte() }
        val (soFile, manifest, kp) = signedArtifact(soBytes)

        val emptyArtifact = manifest.artifact.copy(filename = "")
        val emptyManifest = manifest.copy(artifact = emptyArtifact)

        val opts = VerifyOptions(
            pinnedPublicKeyHex = Ed25519Signer.publicKeyToHex(kp.public),
            currentPlatform = Platform.ANDROID_ARM64
        )

        try {
            VerifyUtil.verifyArtifact(emptyManifest, soFile.absolutePath, opts)
            fail("should throw artifact corrupted (empty filename)")
        } catch (e: PluginException) {
            assertEquals(ErrorCode.PLUGIN_ARTIFACT_CORRUPTED, e.errorCode)
        }
    }

    // ====== Helpers for ByteArray hex conversion ======

    /**
     * 简单 hex ↔ ByteArray 互转(测试内联,避免依赖 :core:plugin.extensions 路径冲突)
     */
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
