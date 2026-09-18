// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// X25519Test — 单元测试(JVM 跑 Robolectric,因 Sodium 需要 .so 加载)
//
// 4 用例:
//   1. keypair generation produces 32-byte pub + 32-byte priv
//   2. ECDH 双方算同一 shared secret
//   3. publicKeyFromSecret 是确定性函数(同一 priv → 同一 pub)
//   4. 不同 priv 产生不同 pub

package com.muse.feature.sync.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assume.assumeNoException
import org.junit.Before
import org.junit.Test

class X25519Test {

    @Before
    fun setUp() {
        // Sodium INSTANCE lazy init,首次引用加载 .so
        // JVM 上无法加载 ARM/x86 .so → assume skip(报告为 SKIPPED,不 FAIL)
        try {
            Sodium.instance
        } catch (e: Throwable) {
            assumeNoException(
                "libsodium .so not loaded on this JVM — run via androidTest (emulator) " +
                    "or add .so to java.library.path. message=${e.message}",
                e,
            )
        }
    }

    @Test
    fun keypairLengths() {
        val (pk, sk) = X25519.generateKeyPair()
        assertEquals(32, pk.size)
        assertEquals(32, sk.size)
    }

    @Test
    fun sharedSecretMatches() {
        val (pkA, skA) = X25519.generateKeyPair()
        val (pkB, skB) = X25519.generateKeyPair()
        val shared1 = X25519.sharedSecret(skA, pkB)
        val shared2 = X25519.sharedSecret(skB, pkA)
        assertArrayEquals("ECDH must be symmetric", shared1, shared2)
        assertEquals(32, shared1.size)
    }

    @Test
    fun publicKeyFromSecretIsDeterministic() {
        val (_, sk) = X25519.generateKeyPair()
        val pk1 = X25519.publicKeyFromSecret(sk)
        val pk2 = X25519.publicKeyFromSecret(sk)
        assertArrayEquals(pk1, pk2)
    }

    @Test
    fun differentPrivProducesDifferentPub() {
        val (_, sk1) = X25519.generateKeyPair()
        val (_, sk2) = X25519.generateKeyPair()
        val pk1 = X25519.publicKeyFromSecret(sk1)
        val pk2 = X25519.publicKeyFromSecret(sk2)
        assertFalse(pk1.contentEquals(pk2))
        assertNotEquals(pk1.toList(), pk2.toList())
    }
}