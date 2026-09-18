// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// EnvelopeEncryptorTest — §5.4 端到端信封加密 round-trip 测试
//
// 6 用例:
//   1. 单 recipient encrypt + self decrypt round-trip
//   2. 多 recipient(3 设备)加密,任一接收方可解
//   3. AAD mismatch → decrypt 失败
//   4. Wrong recipient(不在 envelope.encrypted_deks 中)→ 解密抛 IllegalArgumentException
//   5. 篡改 ciphertext → MAC 失败 → decrypt 抛 IllegalStateException
//   6. 同一 plaintext + 同一 envelope 两次 encrypt,每次 nonce 不同 → 密文不同

package com.muse.feature.sync.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Assume.assumeNoException
import org.junit.Before
import org.junit.Test

class EnvelopeEncryptorTest {

    private lateinit var envelope: EnvelopeEncryptor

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
        envelope = EnvelopeEncryptor()
    }

    @Test
    fun roundTripSingleRecipient() {
        val (pkA, skA) = X25519.generateKeyPair()
        val aad = "personas.WORK.notes|meeting-1"
        val plaintext = "encrypted payload bytes".toByteArray()

        val payload = envelope.encrypt(
            mySecretKey = skA,
            recipients = listOf(EnvelopeEncryptor.Recipient("device-A", pkA)),
            plaintext = plaintext,
            aad = aad,
        )

        val decoded = envelope.decrypt(
            mySecretKey = skA,
            myDeviceId = "device-A",
            senderPublicKey = pkA,  // sender = self
            payload = payload,
            expectedAad = aad,
        )
        assertArrayEquals(plaintext, decoded)
    }

    @Test
    fun multiRecipientCanBeDecryptedByEach() {
        val (pkA, skA) = X25519.generateKeyPair()
        val (pkB, skB) = X25519.generateKeyPair()
        val (pkC, skC) = X25519.generateKeyPair()
        val aad = "personas.PRIVATE.notes|note-42"
        val plaintext = "shared secret payload".toByteArray()

        val recipients = listOf(
            EnvelopeEncryptor.Recipient("dev-A", pkA),
            EnvelopeEncryptor.Recipient("dev-B", pkB),
            EnvelopeEncryptor.Recipient("dev-C", pkC),
        )
        val payload = envelope.encrypt(skA, recipients, plaintext, aad)

        // B 解密(用 A 的公钥作为 sender)
        val fromB = envelope.decrypt(skB, "dev-B", senderPublicKey = pkA, payload = payload, expectedAad = aad)
        assertArrayEquals(plaintext, fromB)

        // C 解密
        val fromC = envelope.decrypt(skC, "dev-C", senderPublicKey = pkA, payload = payload, expectedAad = aad)
        assertArrayEquals(plaintext, fromC)

        // A 自解
        val fromA = envelope.decrypt(skA, "dev-A", senderPublicKey = pkA, payload = payload, expectedAad = aad)
        assertArrayEquals(plaintext, fromA)
    }

    @Test
    fun aadMismatchRejected() {
        val (pk, sk) = X25519.generateKeyPair()
        val aad1 = "coll-1|key-1"
        val aad2 = "coll-2|key-1"  // 不同 collection
        val plaintext = "x".toByteArray()

        val payload = envelope.encrypt(sk, listOf(EnvelopeEncryptor.Recipient("d", pk)), plaintext, aad1)
        try {
            envelope.decrypt(sk, "d", pk, payload, expectedAad = aad2)
            fail("AAD mismatch must throw")
        } catch (e: IllegalArgumentException) {
            // 期望:AAD 不匹配
        } catch (e: IllegalStateException) {
            // 也接受:libsodium decrypt 失败
        }
    }

    @Test
    fun recipientNotInListRejected() {
        val (pkA, skA) = X25519.generateKeyPair()
        val (pkB, skB) = X25519.generateKeyPair()
        val aad = "c|k"
        val plaintext = "y".toByteArray()

        val payload = envelope.encrypt(
            skA,
            listOf(EnvelopeEncryptor.Recipient("dev-A", pkA)),
            plaintext,
            aad,
        )

        // B 不在 envelope.encrypted_deks 中 → 解密应失败
        try {
            envelope.decrypt(skB, "dev-B", senderPublicKey = pkA, payload = payload, expectedAad = aad)
            fail("non-recipient must fail to decrypt")
        } catch (e: IllegalArgumentException) {
            // 期望
        }
    }

    @Test
    fun tamperedCiphertextRejected() {
        val (pk, sk) = X25519.generateKeyPair()
        val aad = "c|k"
        val plaintext = "Hello!".toByteArray()

        val payload = envelope.encrypt(sk, listOf(EnvelopeEncryptor.Recipient("d", pk)), plaintext, aad)

        // 篡改 ciphertext 字节(翻转最后一位 MAC)
        val tampered = payload.copyOf()
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 0x01).toByte()

        try {
            envelope.decrypt(sk, "d", pk, tampered, expectedAad = aad)
            fail("tampered ciphertext must throw on MAC failure")
        } catch (e: IllegalStateException) {
            // 期望
        }
    }

    @Test
    fun encryptTwiceYieldsDifferentCiphertext() {
        val (pk, sk) = X25519.generateKeyPair()
        val aad = "c|k"
        val plaintext = "same plaintext".toByteArray()

        val payload1 = envelope.encrypt(sk, listOf(EnvelopeEncryptor.Recipient("d", pk)), plaintext, aad)
        val payload2 = envelope.encrypt(sk, listOf(EnvelopeEncryptor.Recipient("d", pk)), plaintext, aad)

        assertFalse("两次 envelope 必须 nonce 不同 → 密文不同", payload1.contentEquals(payload2))
    }
}