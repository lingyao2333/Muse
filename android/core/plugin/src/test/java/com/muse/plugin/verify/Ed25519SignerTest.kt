// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Ed25519 sign/verify 单元测试
// Sprint 27.2:验证 Kotlin 端签名/验证正确性 + 与 Go 侧对称

package com.muse.plugin.verify

import com.muse.plugin.PluginManifest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class Ed25519SignerTest {

    @Test
    fun `generate keypair produces 32 byte public key`() {
        val kp = Ed25519Signer.generateKeyPair()
        assertNotNull(kp.public)
        assertNotNull(kp.private)

        val pubHex = Ed25519Signer.publicKeyToHex(kp.public)
        assertEquals("public key hex should be 64 chars", 64, pubHex.length)

        val privHex = Ed25519Signer.privateKeyToHex(kp.private)
        // 私钥 hex = 32 bytes seed(从 JDK PKCS#8 encoded 提取最后 32 bytes)
        assertEquals("private key hex should be 64 chars", 64, privHex.length)
    }

    @Test
    fun `sign and verify roundtrip works`() {
        val kp = Ed25519Signer.generateKeyPair()
        val data = "hello world".toByteArray()
        val sig = Ed25519Signer.sign(data, kp.private)
        assertEquals("Ed25519 signature is 64 bytes", 64, sig.size)

        val valid = Ed25519Signer.verify(data, sig, kp.public)
        assertTrue("signature should verify", valid)
    }

    @Test
    fun `verify fails on tampered data`() {
        val kp = Ed25519Signer.generateKeyPair()
        val data = "original".toByteArray()
        val sig = Ed25519Signer.sign(data, kp.private)

        val tampered = "tampered".toByteArray()
        val valid = Ed25519Signer.verify(tampered, sig, kp.public)
        assertFalse("tampered data should not verify", valid)
    }

    @Test
    fun `verify fails on wrong public key`() {
        val kp1 = Ed25519Signer.generateKeyPair()
        val kp2 = Ed25519Signer.generateKeyPair()
        val data = "hello".toByteArray()
        val sig = Ed25519Signer.sign(data, kp1.private)

        val valid = Ed25519Signer.verify(data, sig, kp2.public)
        assertFalse("wrong pubkey should not verify", valid)
    }

    @Test
    fun `public key hex roundtrip`() {
        val kp = Ed25519Signer.generateKeyPair()
        val hex = Ed25519Signer.publicKeyToHex(kp.public)
        val restored = Ed25519Signer.publicKeyFromHex(hex)
        // 验签应通过(同一公钥)
        val data = "test".toByteArray()
        val sig = Ed25519Signer.sign(data, kp.private)
        assertTrue(Ed25519Signer.verify(data, sig, restored))
    }

    @Test
    fun `private key hex roundtrip`() {
        val kp = Ed25519Signer.generateKeyPair()
        val hex = Ed25519Signer.privateKeyToHex(kp.private)
        val restored = Ed25519Signer.privateKeyFromHex(hex)
        val data = "test".toByteArray()
        val sig = Ed25519Signer.sign(data, restored)
        // 用原公钥验签(因为私钥 roundtrip 后公钥不变)
        assertTrue(Ed25519Signer.verify(data, sig, kp.public))
    }

    @Test
    fun `sha256 produces 64 char hex`() {
        val data = "hello".toByteArray()
        val hash = VerifyUtil.sha256(data)
        assertEquals("sha256 hex should be 64 chars", 64, hash.length)
        // known vector
        assertEquals(
            "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
            hash
        )
    }

    @Test
    fun `base64 roundtrip works`() {
        val data = "hello".toByteArray()
        val encoded = Ed25519Signer.encodeBase64(data)
        val decoded = Ed25519Signer.decodeBase64(encoded)
        assertArrayEquals(data, decoded)
    }
}

class VerifyUtilTest {

    private fun makeValidManifest(pubKeyHex: String): PluginManifest {
        val validArtifact = com.muse.plugin.Artifact(
            filename = "test.so",
            sha256 = VerifyUtil.sha256("test content".toByteArray()),
            ed25519Sig = "0".repeat(128),  // 占位,真实测试用 sign 生成
            ed25519PubKey = pubKeyHex,
            sizeBytes = 12L,
            platform = com.muse.plugin.Platform.ANDROID_ARM64.string
        )
        return PluginManifest(
            name = "test-plugin",
            version = "1.0.0",
            minHostVersion = "1.0.0",
            gitCommit = "abc1234",
            buildTime = "2026-09-15T10:00:00Z",
            artifact = validArtifact,
            capabilities = listOf("infer")
        )
    }

    @Test
    fun `verifyArtifact succeeds on valid manifest`() {
        val kp = Ed25519Signer.generateKeyPair()
        val pubHex = Ed25519Signer.publicKeyToHex(kp.public)
        val content = "test content".toByteArray()
        val sha256 = VerifyUtil.sha256(content)
        val sig = Ed25519Signer.sign(sha256.fromHex(), kp.private)

        // 写临时文件
        val tmpFile = java.io.File.createTempFile("test_artifact", ".so")
        tmpFile.writeBytes(content)
        tmpFile.deleteOnExit()

        val manifest = PluginManifest(
            name = "test-plugin",
            version = "1.0.0",
            minHostVersion = "1.0.0",
            gitCommit = "abc1234",
            buildTime = "2026-09-15T10:00:00Z",
            artifact = com.muse.plugin.Artifact(
                filename = tmpFile.name,
                sha256 = sha256,
                ed25519Sig = sig.toHex(),
                ed25519PubKey = pubHex,
                sizeBytes = content.size.toLong(),
                platform = com.muse.plugin.Platform.ANDROID_ARM64.string
            ),
            capabilities = listOf("infer")
        )

        // 不应抛异常
        VerifyUtil.verifyArtifact(
            manifest,
            tmpFile.absolutePath,
            VerifyOptions(
                pinnedPublicKeyHex = pubHex,
                currentPlatform = com.muse.plugin.Platform.ANDROID_ARM64
            )
        )
    }

    @Test
    fun `verifyArtifact fails on pubkey mismatch`() {
        val kp1 = Ed25519Signer.generateKeyPair()
        val kp2 = Ed25519Signer.generateKeyPair()
        val pubHex1 = Ed25519Signer.publicKeyToHex(kp1.public)
        val pubHex2 = Ed25519Signer.publicKeyToHex(kp2.public)

        val tmpFile = java.io.File.createTempFile("test_artifact", ".so")
        tmpFile.writeBytes("test".toByteArray())
        tmpFile.deleteOnExit()

        val manifest = PluginManifest(
            name = "test",
            version = "1.0.0",
            minHostVersion = "1.0.0",
            gitCommit = "abc",
            buildTime = "2026-01-01T00:00:00Z",
            artifact = com.muse.plugin.Artifact(
                filename = tmpFile.name,
                sha256 = VerifyUtil.sha256("test".toByteArray()),
                ed25519Sig = "0".repeat(128),
                ed25519PubKey = pubHex1,
                sizeBytes = 4L,
                platform = com.muse.plugin.Platform.ANDROID_ARM64.string
            ),
            capabilities = listOf("infer")
        )

        try {
            VerifyUtil.verifyArtifact(
                manifest, tmpFile.absolutePath,
                VerifyOptions(pinnedPublicKeyHex = pubHex2)  // pinned 不同
            )
            fail("should have thrown")
        } catch (e: com.muse.plugin.PluginException) {
            assertEquals(com.muse.plugin.ErrorCode.PLUGIN_SIGNATURE_INVALID, e.errorCode)
        }
    }

    @Test
    fun `verifyArtifact fails on file tampering`() {
        val kp = Ed25519Signer.generateKeyPair()
        val pubHex = Ed25519Signer.publicKeyToHex(kp.public)
        val content = "original content".toByteArray()
        val sha256 = VerifyUtil.sha256(content)
        val sig = Ed25519Signer.sign(sha256.fromHex(), kp.private)

        val tmpFile = java.io.File.createTempFile("test_artifact", ".so")
        tmpFile.writeBytes(content)
        tmpFile.deleteOnExit()

        // 篡改文件
        tmpFile.writeBytes("tampered content".toByteArray())

        val manifest = PluginManifest(
            name = "test",
            version = "1.0.0",
            minHostVersion = "1.0.0",
            gitCommit = "abc",
            buildTime = "2026-01-01T00:00:00Z",
            artifact = com.muse.plugin.Artifact(
                filename = tmpFile.name,
                sha256 = sha256,  // 原始 sha256,与篡改后文件不匹配
                ed25519Sig = sig.toHex(),
                ed25519PubKey = pubHex,
                sizeBytes = content.size.toLong(),
                platform = com.muse.plugin.Platform.ANDROID_ARM64.string
            ),
            capabilities = listOf("infer")
        )

        try {
            VerifyUtil.verifyArtifact(
                manifest, tmpFile.absolutePath,
                VerifyOptions(pinnedPublicKeyHex = pubHex)
            )
            fail("should have thrown on tampered file")
        } catch (e: com.muse.plugin.PluginException) {
            assertEquals(com.muse.plugin.ErrorCode.PLUGIN_SIGNATURE_INVALID, e.errorCode)
        }
    }

    @Test
    fun `verifyArtifact fails on platform mismatch`() {
        val kp = Ed25519Signer.generateKeyPair()
        val pubHex = Ed25519Signer.publicKeyToHex(kp.public)

        val tmpFile = java.io.File.createTempFile("test", ".so")
        tmpFile.writeBytes("test".toByteArray())
        tmpFile.deleteOnExit()

        val manifest = PluginManifest(
            name = "test",
            version = "1.0.0",
            minHostVersion = "1.0.0",
            gitCommit = "abc",
            buildTime = "2026-01-01T00:00:00Z",
            artifact = com.muse.plugin.Artifact(
                filename = tmpFile.name,
                sha256 = VerifyUtil.sha256("test".toByteArray()),
                ed25519Sig = "0".repeat(128),
                ed25519PubKey = pubHex,
                sizeBytes = 4L,
                platform = com.muse.plugin.Platform.LINUX_AMD64.string  // 故意不匹配
            ),
            capabilities = listOf("infer")
        )

        try {
            VerifyUtil.verifyArtifact(
                manifest, tmpFile.absolutePath,
                VerifyOptions(
                    pinnedPublicKeyHex = pubHex,
                    currentPlatform = com.muse.plugin.Platform.ANDROID_ARM64
                )
            )
            fail("should have thrown on platform mismatch")
        } catch (e: com.muse.plugin.PluginException) {
            assertEquals(com.muse.plugin.ErrorCode.PLUGIN_ARTIFACT_CORRUPTED, e.errorCode)
        }
    }
}
