// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// KeyManagerTest — DatabaseKeyManager 状态机测试(mockk 纯 JVM 版)
//
// **M3 验收**: 验证 §6 第 8 项
//   - 首次 ensureUnlocked 写入 wrapped file
//   - 第二次 ensureUnlocked 从 wrapped file 读(幂等)
//   - lock() 后 ensureUnlocked 重新走完整流程
//   - **关键断言**: 同一 wrapped file 多次解密得到同一明文
//
// mockk 完全替代 PassphraseKeyWrapper / SecureFileStore / Context,
// 避免 Android Keystore / EncryptedFile 的 Android-only 依赖。

package com.muse.memory.crypto

import android.content.Context
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap

class KeyManagerTest {

    private val context = mockk<Context>(relaxed = true)
    private val wrapper = mockk<PassphraseKeyWrapper>(relaxed = false)
    private val fileStore = mockk<SecureFileStore>(relaxed = false)

    // In-memory 文件 + 静态 XOR "Keystore" 状态
    private val files = ConcurrentHashMap<String, ByteArray>()

    @After
    fun tearDown() {
        files.clear()
    }

    private fun wireMocks() {
        // SecureFileStore 用 in-memory 状态
        // 用 it: String / it: ByteArray 让 Kotlin 在编译期推断类型
        every { fileStore.exists(any<String>()) } answers {
            val name = it.invocation.args[0] as String
            files.containsKey(name)
        }
        every { fileStore.delete(any<String>()) } answers {
            val name = it.invocation.args[0] as String
            files.remove(name) != null
        }
        coEvery { fileStore.writeBytes(any<String>(), any<ByteArray>()) } coAnswers {
            val name = it.invocation.args[0] as String
            val data = it.invocation.args[1] as ByteArray
            files[name] = data.copyOf()
        }
        coEvery { fileStore.readBytes(any<String>()) } coAnswers {
            val name = it.invocation.args[0] as String
            files[name]?.copyOf()
        }

        // PassphraseKeyWrapper 用 XOR 模拟 wrap/unwrap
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

    @Test
    fun `ensureUnlocked first call generates new random passphrase and persists wrapped file`() = runBlocking {
        wireMocks()
        val manager = DatabaseKeyManager(context, wrapper, fileStore)
        assertFalse("manager 应该初始为未解锁", manager.isUnlocked)

        val pass1 = manager.ensureUnlocked()

        // 断言 1:返回 32 字节
        assertEquals("passphrase 应为 32 字节", 32, pass1.size)
        // 断言 2:已解锁状态
        assertTrue("manager 应处于已解锁状态", manager.isUnlocked)
        // 断言 3:wrapped file 已被写入
        assertTrue("wrapped_passphrase_v1.bin 应已被写入",
            files.containsKey("wrapped_passphrase_v1.bin"))
        // 断言 4:wrapped != 明文(即使 XOR 也是 wrap 操作)
        val wrapped = files["wrapped_passphrase_v1.bin"]
        assertNotNull("wrapped file 应存在", wrapped)
        assertEquals("wrapped 与 plaintext 长度应一致", pass1.size, wrapped!!.size)
        assertFalse("wrapped 与 plaintext 字节必须不同", pass1.contentEquals(wrapped))
    }

    @Test
    fun `ensureUnlocked second call reads from wrapped file and returns same passphrase (idempotent)`() = runBlocking {
        wireMocks()
        val manager = DatabaseKeyManager(context, wrapper, fileStore)

        val pass1 = manager.ensureUnlocked()
        val pass2 = manager.ensureUnlocked()

        // **关键断言**: 同一个 wrapped file 应能反复解出同一个明文
        assertArrayEquals("第二次 ensureUnlocked 应返回相同明文(幂等)", pass1, pass2)
    }

    @Test
    fun `lock then ensureUnlocked regenerates from same wrapped file`() = runBlocking {
        wireMocks()
        val manager = DatabaseKeyManager(context, wrapper, fileStore)

        // ⚠️ pass1 是 DatabaseKeyManager.unlockedPassphrase 的同一引用
        // lock() 会 fill(0) 就地清零内存,所以这里必须先拷贝再 lock,
        // 否则 pass1 会被清成全 0
        val pass1Snapshot = manager.ensureUnlocked().copyOf()
        manager.lock()
        assertFalse("lock 后应处于未解锁状态", manager.isUnlocked)

        val pass2 = manager.ensureUnlocked()

        // 关键断言:wrapped file 没被重新写 → 解密后明文一致
        assertArrayEquals("lock+ensureUnlocked 应返回相同明文(wrapped file 未变)", pass1Snapshot, pass2)
        assertTrue("lock 后 ensureUnlocked 应回到解锁", manager.isUnlocked)
    }

    @Test
    fun `multiple managers share the same wrapped file - portable across instances`() = runBlocking {
        wireMocks()
        // 模拟进程重启:manager1 退出,manager2 重建,但 filesDir 还在
        val manager1 = DatabaseKeyManager(context, wrapper, fileStore)
        val pass1 = manager1.ensureUnlocked()

        val manager2 = DatabaseKeyManager(context, wrapper, fileStore)
        assertFalse("manager2 初始应未解锁", manager2.isUnlocked)
        val pass2 = manager2.ensureUnlocked()

        // 关键断言:不同 manager 实例能共享同一个 wrapped file
        assertArrayEquals("新实例应能解密同一个 wrapped file", pass1, pass2)
    }

    @Test
    fun `wrapped file uses schema versioned name v1`() = runBlocking {
        wireMocks()
        val manager = DatabaseKeyManager(context, wrapper, fileStore)
        manager.ensureUnlocked()

        // Schema 命名必须包含 v1(为未来 rotation / migration 留位置)
        assertTrue("wrapped file 应使用 v1 schema 名",
            files.containsKey("wrapped_passphrase_v1.bin"))
    }

    @Test
    fun `ensureUnlocked caches after first call - no repeated decrypt`() = runBlocking {
        wireMocks()
        val manager = DatabaseKeyManager(context, wrapper, fileStore)

        manager.ensureUnlocked()
        manager.ensureUnlocked()  // 第二次应直接走 unlockedPassphrase 缓存,不再 decrypt
        manager.ensureUnlocked()

        // **首次启动路径** (wrapped file 不存在):
        //   encrypt(fresh) → writeBytes → 返回明文
        //   **没有 decrypt 调用**
        verify(exactly = 1) { wrapper.encrypt(any<ByteArray>(), any()) }
        verify(exactly = 0) { wrapper.decrypt(any<ByteArray>(), any()) }
        coVerify(exactly = 1) { fileStore.writeBytes(any<String>(), any<ByteArray>()) }
        coVerify(exactly = 0) { fileStore.readBytes(any<String>()) }
    }

    @Test
    fun `ensureUnlocked with existing wrapped file uses decrypt exactly once`() = runBlocking {
        wireMocks()
        // 预先写一个 wrapped file,模拟"已存在的安装"
        val preExistingPass = byteArrayOf(
            1, 2, 3, 4, 5, 6, 7, 8, 9, 10,
            11, 12, 13, 14, 15, 16, 17, 18, 19, 20,
            21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32,
        )
        val preExistingWrapped = preExistingPass.map { (it.toInt() xor 0xA5).toByte() }.toByteArray()
        files["wrapped_passphrase_v1.bin"] = preExistingWrapped

        val manager = DatabaseKeyManager(context, wrapper, fileStore)

        val pass1 = manager.ensureUnlocked()
        val pass2 = manager.ensureUnlocked()  // 缓存命中,不读 file 也不 decrypt

        // **已有 wrapped file 路径**:
        //   readBytes → decrypt → 缓存 → 返回明文
        //   第二次走 unlockedPassphrase 缓存
        assertArrayEquals("应能从已有 wrapped file 解密得到明文", preExistingPass, pass1)
        assertArrayEquals("第二次 ensureUnlocked 应返回相同明文", pass1, pass2)

        verify(exactly = 0) { wrapper.encrypt(any<ByteArray>(), any()) }  // 首次启动才会 encrypt
        verify(exactly = 1) { wrapper.decrypt(any<ByteArray>(), any()) }
        coVerify(exactly = 0) { fileStore.writeBytes(any<String>(), any<ByteArray>()) }
        coVerify(exactly = 1) { fileStore.readBytes(any<String>()) }  // 只在首次 unwrap 读一次
    }
}
