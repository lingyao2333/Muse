// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Ed25519Signer Android instrumented test(Sprint 27.2 验证)
//
// 验证目标:
//   - JDK 15+ EdEC 在 Android API 33+ 真机可用
//   - sign → verify roundtrip 在真机 JVM 通过
//   - sha256 计算正确
//   - 文件路径读取 + sha256 正确
//
// 这些在 JVM 单元测试中已验证,Android instrumented test 确认真机环境

package com.muse.plugin.verify

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Ed25519AndroidTest {

    @Test
    fun keypair_generation_works_on_android_api_33() {
        val kp = Ed25519Signer.generateKeyPair()
        assertEquals("public key hex must be 64 chars", 64, Ed25519Signer.publicKeyToHex(kp.public).length)
        assertEquals("private key hex must be 64 chars", 64, Ed25519Signer.privateKeyToHex(kp.private).length)
    }

    @Test
    fun sign_verify_roundtrip_works_on_android_api_33() {
        val kp = Ed25519Signer.generateKeyPair()
        val data = "hello android".toByteArray()
        val sig = Ed25519Signer.sign(data, kp.private)
        assertEquals("signature must be 64 bytes", 64, sig.size)
        assertTrue("signature must verify", Ed25519Signer.verify(data, sig, kp.public))
    }

    @Test
    fun verify_fails_on_tampered_data() {
        val kp = Ed25519Signer.generateKeyPair()
        val data = "original".toByteArray()
        val sig = Ed25519Signer.sign(data, kp.private)
        val tampered = "tampered".toByteArray()
        assertTrue("tampered data must NOT verify", !Ed25519Signer.verify(tampered, sig, kp.public))
    }

    @Test
    fun sha256_produces_known_vector() {
        val data = "hello".toByteArray()
        val hash = VerifyUtil.sha256(data)
        assertEquals(
            "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
            hash
        )
    }

    @Test
    fun pubkey_roundtrip_works_on_android() {
        val kp = Ed25519Signer.generateKeyPair()
        val hex = Ed25519Signer.publicKeyToHex(kp.public)
        val restored = Ed25519Signer.publicKeyFromHex(hex)
        // verify 用原 key 通过,restore 出的 key 也能 verify
        val data = "test data".toByteArray()
        val sig = Ed25519Signer.sign(data, kp.private)
        assertTrue(Ed25519Signer.verify(data, sig, restored))
    }
}
