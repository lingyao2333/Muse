// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// AesGcmTest — AES-256-GCM 单元测试

package com.muse.feature.sync.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Assume.assumeNoException
import org.junit.Before
import org.junit.Test

class AesGcmTest {

    @Before
    fun setUp() {
        try {
            Sodium.instance
        } catch (e: Throwable) {
            assumeNoException(
                "libsodium .so not loaded on this JVM — run via androidTest (emulator). " +
                    "message=${e.message}",
                e,
            )
        }
    }

    @Test
    fun roundTripWithoutAad() {
        val key = ByteArray(32) { it.toByte() }
        val nonce = ByteArray(12) { (it + 1).toByte() }
        val plaintext = "Hello, envelope!".toByteArray()

        val ct = AesGcm.encrypt(key, nonce, plaintext, aad = null)
        assertEquals(plaintext.size + 16, ct.size)

        val pt2 = AesGcm.decrypt(key, nonce, ct, aad = null)
        assertArrayEquals(plaintext, pt2)
    }

    @Test
    fun aadTamperingRejected() {
        val key = AesGcm.randomKey()
        val nonce = AesGcm.randomNonce()
        val plaintext = ByteArray(64) { it.toByte() }
        val aad = "personas.WORK.notes|meeting-1".toByteArray()

        val ct = AesGcm.encrypt(key, nonce, plaintext, aad = aad)

        // 正确 aad → 解密成功
        val pt1 = AesGcm.decrypt(key, nonce, ct, aad = aad)
        assertArrayEquals(plaintext, pt1)

        // 错误 aad → 解密抛 IllegalStateException
        val badAad = "personas.WORK.notes|meeting-2".toByteArray()
        try {
            AesGcm.decrypt(key, nonce, ct, aad = badAad)
            fail("AES-GCM decrypt must fail on AAD mismatch")
        } catch (e: IllegalStateException) {
            // 期望
        }
    }

    @Test
    fun randomNonceAndKeyAreUnique() {
        val n1 = AesGcm.randomNonce()
        val n2 = AesGcm.randomNonce()
        assert(!n1.contentEquals(n2)) { "randomNonce must produce distinct output" }
        assertEquals(12, n1.size)
    }
}