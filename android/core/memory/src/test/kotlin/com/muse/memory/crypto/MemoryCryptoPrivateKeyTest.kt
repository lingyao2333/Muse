// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemoryCryptoPrivateKeyTest — 记忆 4.2:PRIVATE 独立密钥 / v3 密文隔离

package com.muse.memory.crypto

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryCryptoPrivateKeyTest {

    private val sharedIkm = ByteArray(32) { (it + 7).toByte() }
    private val privateIkm = ByteArray(32) { (it + 70).toByte() }

    private fun newCrypto(): MemoryCrypto = MemoryCrypto().apply {
        provideIkm(sharedIkm)
        providePrivateIkm(privateIkm)
    }

    @Test
    fun `PRIVATE memory encrypts with v3 prefix and independent key`() {
        val crypto = newCrypto()
        val key = "persona:PRIVATE:user.secret"
        assertTrue(crypto.isPrivateKey(key))
        assertTrue(crypto.shouldEncrypt(key))

        val stored = crypto.encryptIfNeeded(key, "银行卡 6222")
        assertTrue("expected v3 prefix, got ${stored.take(4)}", stored.startsWith("v3."))
        assertNotEquals("银行卡 6222", stored)
        assertEquals("银行卡 6222", crypto.decryptIfNeeded(key, stored))
    }

    @Test
    fun `PRIVATE non-sensitive namespace is also encrypted`() {
        val crypto = newCrypto()
        val key = "persona:PRIVATE:general.note"
        assertTrue(crypto.shouldEncrypt(key))
        val stored = crypto.encryptIfNeeded(key, "私密笔记")
        assertTrue(stored.startsWith("v3."))
        assertEquals("私密笔记", crypto.decryptIfNeeded(key, stored))
    }

    @Test
    fun `shared key cannot decrypt PRIVATE v3 ciphertext`() {
        val writer = newCrypto()
        val stored = writer.encryptIfNeeded("persona:PRIVATE:user.secret", "secret")

        // 只有共享 IKM、没有独立 IKM → 显式失败(不回显密文原文)
        val sharedOnly = MemoryCrypto().apply { provideIkm(sharedIkm) }
        var missingKeyFailed = false
        try {
            sharedOnly.decryptIfNeeded("persona:PRIVATE:user.secret", stored)
        } catch (e: IllegalStateException) {
            missingKeyFailed = true
        }
        assertTrue("missing private key must throw, not return ciphertext", missingKeyFailed)

        // 错误的独立 IKM → GCM 校验失败
        val wrongPrivate = MemoryCrypto().apply {
            provideIkm(sharedIkm)
            providePrivateIkm(ByteArray(32) { 1 })
        }
        var failed = false
        try {
            wrongPrivate.decryptIfNeeded("persona:PRIVATE:user.secret", stored)
        } catch (t: Throwable) {
            failed = true
        }
        assertTrue("wrong private key must fail GCM auth", failed)
    }

    @Test
    fun `PRIVATE write without independent key is rejected instead of falling back to shared v2`() {
        val crypto = MemoryCrypto().apply { provideIkm(sharedIkm) }
        var failed = false
        try {
            crypto.encryptIfNeeded("persona:PRIVATE:user.secret", "secret")
        } catch (e: IllegalStateException) {
            failed = true
        }
        assertTrue("PRIVATE encrypt must require independent key", failed)
    }

    @Test
    fun `MASTER sensitive memory still uses shared v2 key`() {
        val crypto = newCrypto()
        val key = "persona:MASTER:user.name"
        assertFalse(crypto.isPrivateKey(key))
        val stored = crypto.encryptIfNeeded(key, "张三")
        assertTrue(stored.startsWith("v2."))
        assertEquals("张三", crypto.decryptIfNeeded(key, stored))
    }

    @Test
    fun `system namespace stays plaintext`() {
        val crypto = newCrypto()
        assertFalse(crypto.shouldEncrypt("system:rsi.accepted.1"))
        assertEquals("v", crypto.encryptIfNeeded("system:rsi.accepted.1", "v"))
    }

    @Test
    fun `PrivateMemoryKeyProvider persists and reloads same 32B key`() = runTest {
        val store = object : SecureFileStore {
            private val map = mutableMapOf<String, ByteArray>()
            override suspend fun writeBytes(filename: String, data: ByteArray) { map[filename] = data }
            override suspend fun readBytes(filename: String): ByteArray? = map[filename]
            override fun delete(filename: String) { map.remove(filename) }
            override fun exists(filename: String): Boolean = filename in map
        }
        val crypto = MemoryCrypto()
        val provider = PrivateMemoryKeyProvider(store, crypto)

        val first = provider.ensureProvided()
        assertEquals(32, first.size)
        val second = PrivateMemoryKeyProvider(store, MemoryCrypto()).ensureProvided()
        assertEquals(first.toList(), second.toList())

        // 写入后能被注入的 crypto 解密
        val stored = crypto.encryptIfNeeded("persona:PRIVATE:user.secret", "hello")
        assertEquals("hello", crypto.decryptIfNeeded("persona:PRIVATE:user.secret", stored))
    }
}
