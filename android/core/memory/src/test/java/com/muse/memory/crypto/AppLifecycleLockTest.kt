// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// AppLifecycleLockTest — 验证 30 秒 grace period 行为
//
// **M3.5 验收**: lock/unlock 契约 + mode StateFlow 暴露
//   - DatabaseKeyProvider.lock() 后 isUnlocked = false
//   - ensureUnlocked 后 isUnlocked = true
//   - mode StateFlow 默认 NOBIO
//
// 注:AppLifecycleObserver 实际 grace period 测试需要真实 Android runtime,
// 留到 instrumented 测试

package com.muse.memory.crypto

import android.content.Context
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap

class AppLifecycleLockTest {

    private val context = mockk<Context>(relaxed = true)
    private val wrapper = mockk<PassphraseKeyWrapper>(relaxed = false)
    private val fileStore = mockk<SecureFileStore>(relaxed = false)
    private val files = ConcurrentHashMap<String, ByteArray>()

    private fun wireMocks() {
        every { fileStore.exists(any<String>()) } answers {
            files.containsKey(it.invocation.args[0] as String)
        }
        every { fileStore.delete(any<String>()) } answers {
            files.remove(it.invocation.args[0] as String) != null
        }
        coEvery { fileStore.writeBytes(any<String>(), any<ByteArray>()) } coAnswers {
            files[it.invocation.args[0] as String] = (it.invocation.args[1] as ByteArray).copyOf()
        }
        coEvery { fileStore.readBytes(any<String>()) } coAnswers {
            files[it.invocation.args[0] as String]?.copyOf()
        }
        every { wrapper.encrypt(any<ByteArray>(), any()) } answers {
            val pt = it.invocation.args[0] as ByteArray
            ByteArray(pt.size) { i -> (pt[i].toInt() xor 0xA5).toByte() }
        }
        every { wrapper.decrypt(any<ByteArray>(), any()) } answers {
            val ct = it.invocation.args[0] as ByteArray
            ByteArray(ct.size) { i -> (ct[i].toInt() xor 0xA5).toByte() }
        }
        every { wrapper.mode } returns MutableStateFlow(PassphraseKeyWrapper.Mode.NOBIO)
        every { wrapper.deleteMasterKey() } returns Unit
        every { wrapper.setMode(any()) } returns Unit
    }

    /**
     * DatabaseKeyProvider 契约:lock 后 isUnlocked = false,ensureUnlocked 后 = true
     */
    @Test
    fun `DatabaseKeyProvider lock() flips isUnlocked to false`() = runBlocking {
        wireMocks()
        val manager = DatabaseKeyManager(context, wrapper, fileStore)
        val provider = DatabaseKeyProvider(manager)

        assertFalse("初始应未解锁", provider.isUnlocked)

        // ⚠️ pass 是 DatabaseKeyManager.unlockedPassphrase 的同一引用
        // lock() 会 fill(0) 就地清零,所以这里必须先 .copyOf() 快照
        val passSnapshot = provider.getPassphrase().copyOf()
        assertTrue("ensureUnlocked 后应解锁", provider.isUnlocked)
        assertEquals("passphrase 应为 32 字节", 32, passSnapshot.size)

        provider.lock()
        assertFalse("lock 后应回到未解锁", provider.isUnlocked)

        val pass2 = provider.getPassphrase()
        assertTrue("lock 后 ensureUnlocked 应能再次解锁", provider.isUnlocked)
        assertArrayEquals("同一 wrapped file 应返回同一明文", passSnapshot, pass2)
    }

    /**
     * mode StateFlow 默认值 NOBIO
     */
    @Test
    fun `DatabaseKeyProvider exposes mode StateFlow with NOBIO default`() {
        wireMocks()
        val manager = DatabaseKeyManager(context, wrapper, fileStore)
        val provider = DatabaseKeyProvider(manager)

        assertEquals("默认 mode 应为 NOBIO", PassphraseKeyWrapper.Mode.NOBIO, provider.mode.value)
    }

    /**
     * verify DatabaseKeyProvider.lock() 实际被调(防止实装里只是改了 isUnlocked 标志但没真清零)
     */
    @Test
    fun `DatabaseKeyProvider lock() delegates to manager lock`() {
        wireMocks()
        val manager = mockk<DatabaseKeyManager>(relaxed = true)
        val provider = DatabaseKeyProvider(manager)

        provider.lock()

        verify(exactly = 1) { manager.lock() }
    }

    /**
     * verify setMode() 委托给 manager(UI 层 Settings 调用契约)
     */
    @Test
    fun `DatabaseKeyProvider setMode delegates to manager`() = runBlocking {
        wireMocks()
        val manager = mockk<DatabaseKeyManager>(relaxed = true)
        val provider = DatabaseKeyProvider(manager)

        // suspend setMode → runBlocking 包住
        provider.setMode(PassphraseKeyWrapper.Mode.BIO)

        coVerify(exactly = 1) { manager.setMode(PassphraseKeyWrapper.Mode.BIO) }
    }
}
