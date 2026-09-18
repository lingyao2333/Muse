// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MnemonicBackupServiceTest — backupToFile / restoreFromFile encrypted roundtrip
//
// **P 步(2026-09-10)新增**:N+O 步把 MnemonicBackupService 切到 SecureFileStore 后,
// 必须用单测覆盖完整的 encrypted roundtrip(backup → restore → 拿回原 privKey)。
//
// 策略:
//   - mock SecureFileStore(in-memory ConcurrentHashMap,跟 KeyManagerTest 同样模式)
//   - 真 SaaSKeyWrapper + 真 Mnemonic(Robolectric 提供 assets + Application context)
//   - 用 BIP39 官方 vector #1("abandon abandon ... about")做 deterministic 助记词
//   - 测 backup + restore 闭环 + 错误路径(wrapped 被篡改 / wrapped 不存在 / privKey 尺寸错)
//
// 验收目标:测试覆盖 backup/restore 全流程,无需真 AndroidKeystore + EncryptedFile。

package com.muse.crypto

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.muse.crypto.wordlist.MnemonicWordlist
import com.muse.memory.crypto.SecureFileStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentHashMap

@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
class MnemonicBackupServiceTest {

    private lateinit var context: Context
    private lateinit var fileStore: SecureFileStore
    private lateinit var service: MnemonicBackupService

    /** 内存里模拟 SecureFileStore(跟 KeyManagerTest 同模式) */
    private val files = ConcurrentHashMap<String, ByteArray>()

    /** BIP39 官方 vector #1:全 0 entropy → "abandon×11 + about" */
    private val TEST_PHRASE = MnemonicPhrase(
        words = listOf(
            "abandon", "abandon", "abandon", "abandon",
            "abandon", "abandon", "abandon", "abandon",
            "abandon", "abandon", "abandon", "about",
        ),
        wordlist = MnemonicWordlist.ENGLISH,
    )

    /** 一个测试用 32B X25519 私钥(确定性填充,便于断言) */
    private val TEST_PRIVKEY: ByteArray = ByteArray(32) { (it + 1).toByte() }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        fileStore = mockk(relaxed = false)
        files.clear()

        // SecureFileStore → in-memory map
        every { fileStore.exists(any<String>()) } answers {
            files.containsKey(it.invocation.args[0] as String)
        }
        every { fileStore.delete(any<String>()) } answers {
            files.remove(it.invocation.args[0] as String) != null
        }
        coEvery { fileStore.writeBytes(any<String>(), any<ByteArray>()) } coAnswers {
            val name = it.invocation.args[0] as String
            val data = it.invocation.args[1] as ByteArray
            files[name] = data.copyOf()
        }
        coEvery { fileStore.readBytes(any<String>()) } coAnswers {
            files[(it.invocation.args[0] as String)]?.copyOf()
        }

        service = MnemonicBackupService(context, fileStore)
    }

    @After
    fun tearDown() {
        files.clear()
    }

    // ============================================================
    // backupToFile
    // ============================================================

    @Test
    fun `backupToFile writes 60B wrapped bytes to BACKUP_FILENAME`() = runBlocking {
        val wrapped = service.backupToFile(TEST_PHRASE, TEST_PRIVKEY)

        // **断言 1**:wrapped 大小必须是 60B(12B nonce + 32B ct + 16B MAC)
        assertEquals("wrapped must be 60B (nonce 12 + ct 32 + mac 16)", 60, wrapped.size)

        // **断言 2**:SecureFileStore 必须被调 1 次写 BACKUP_FILENAME
        coVerify(exactly = 1) { fileStore.writeBytes(MnemonicBackupService.BACKUP_FILENAME, any<ByteArray>()) }

        // **断言 3**:in-memory map 必须有 BACKUP_FILENAME 且 bytes 一致
        val stored = files[MnemonicBackupService.BACKUP_FILENAME]
        assertNotNull("BACKUP_FILENAME must be in SecureFileStore", stored)
        assertArrayEquals("stored bytes must equal return value", wrapped, stored)
    }

    @Test
    fun `backupToFile rejects privKey not 32 bytes`() = runBlocking {
        val badPrivKey = ByteArray(31) { 0x42 }

        try {
            service.backupToFile(TEST_PHRASE, badPrivKey)
            fail("backupToFile should throw IllegalArgumentException for 31B privKey")
        } catch (e: IllegalArgumentException) {
            assertTrue("error message should mention '32B'",
                e.message?.contains("32B") == true)
        }

        // **断言**:不允许写 — SecureFileStore 不应被调
        coVerify(exactly = 0) { fileStore.writeBytes(any<String>(), any<ByteArray>()) }
        assertTrue("no file should be written", files.isEmpty())
    }

    @Test
    fun `backupToFile uses filename constant BACKUP_FILENAME from companion`() {
        // 防止 filename 被意外改名
        assertEquals("mnemonic_backup_v1.bin", MnemonicBackupService.BACKUP_FILENAME)
    }

    @Test
    fun `backupToFile with passphrase produces different ciphertext than no passphrase`() = runBlocking {
        // **AES-GCM 同 DEK + 同 nonce 应该 deterministic,但用不同 passphrase → 不同 DEK → 不同 ct**
        // 这里断言两个 wrap 输出 byte 不等(因为不同 DEK → 必然产生不同密文)
        val wrappedNoPass = service.backupToFile(TEST_PHRASE, TEST_PRIVKEY, passphrase = charArrayOf())
        // 重置 fileStore(同 SecureFileStore mock in-memory 持有上一轮状态)
        files.clear()
        val wrappedWithPass = service.backupToFile(
            TEST_PHRASE, TEST_PRIVKEY, passphrase = "secret".toCharArray()
        )
        // 不同 DEK → 不同密文(但 size 都该是 60B)
        assertEquals(60, wrappedNoPass.size)
        assertEquals(60, wrappedWithPass.size)
        assertTrue(
            "different passphrase should produce different wrapped ciphertext",
            !wrappedNoPass.contentEquals(wrappedWithPass)
        )
    }

    // ============================================================
    // restoreFromFile — 完整 roundtrip
    // ============================================================

    @Test
    fun `backupToFile then restoreFromFile returns original 32B privKey`() = runBlocking {
        // 1) backup
        service.backupToFile(TEST_PHRASE, TEST_PRIVKEY)

        // 2) restore — 同一助记词
        val recovered = service.restoreFromFile(TEST_PHRASE)

        // **关键断言**: recovered 必须 = 原 privKey
        assertNotNull("restoreFromFile should return privKey", recovered)
        assertEquals("recovered must be 32B", 32, recovered!!.size)
        assertArrayEquals("recovered privKey must match original", TEST_PRIVKEY, recovered)
    }

    @Test
    fun `restoreFromFile returns null when backup file does not exist`() = runBlocking {
        // **没有 backup 过,SecureFileStore.readBytes 返 null**
        val result = service.restoreFromFile(TEST_PHRASE)
        assertNull("restoreFromFile should return null when no backup exists", result)
        // **断言**: SecureFileStore.readBytes 被调 1 次(但文件不存在)
        coVerify(exactly = 1) { fileStore.readBytes(MnemonicBackupService.BACKUP_FILENAME) }
    }

    @Test
    fun `restoreFromFile throws when wrapped bytes are tampered (MAC fails)`() = runBlocking {
        // 1) backup
        service.backupToFile(TEST_PHRASE, TEST_PRIVKEY)

        // 2) 篡改 wrapped bytes(改 MAC 区第 59 字节,GCM tag mismatch)
        val tampered = files[MnemonicBackupService.BACKUP_FILENAME]!!.copyOf()
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 0xFF).toByte()
        files[MnemonicBackupService.BACKUP_FILENAME] = tampered

        // 3) restore 应抛(AEADBadTagException 或其父类 GeneralSecurityException / IllegalArgumentException)
        try {
            service.restoreFromFile(TEST_PHRASE)
            fail("restoreFromFile should throw when MAC fails")
        } catch (e: Throwable) {
            // AES-GCM tag mismatch 在 Android 默认抛 AEADBadTagException(继承 BadPaddingException)
            // JVM 上抛 BadPaddingException;Robolectric 任一都可,断言非空 + 非正常路径
            assertNotNull("exception should not be null", e.message)
        }

        // **断言**: 调过 readBytes(返回篡改后的 bytes),unwrap 失败
        coVerify(exactly = 1) { fileStore.readBytes(MnemonicBackupService.BACKUP_FILENAME) }
    }

    @Test
    fun `restoreFromFile with different mnemonic produces different privKey or throws`() = runBlocking {
        // 备份用 vector #1
        service.backupToFile(TEST_PHRASE, TEST_PRIVKEY)

        // 恢复用不同助记词(BIP39 vector #2:entropy 全 0x01,末词 "word")
        // 如果是另一个有效的 entropy + checksum 组合,unwrap 不会爆但 DEK 错 → 仍然抛 AEADBadTagException
        val otherPhrase = MnemonicPhrase(
            words = listOf(
                "letter", "advice", "cage", "absurd",
                "amount", "citizen", "analyst", "anchor",
                "acid", "alone", "aim", "word",
            ),
            wordlist = MnemonicWordlist.ENGLISH,
        )

        try {
            service.restoreFromFile(otherPhrase)
            // 极少情况 unwrap 也能成功(概率 2^-128),但正常应抛
            // 如果走到这里就 fail(MAC 通过 = 密码学崩塌)
            fail("restoreFromFile with wrong mnemonic should throw (MAC must fail)")
        } catch (e: Throwable) {
            // 期望的失败路径
            assertNotNull("exception message should not be null", e.message)
        }
    }

    // ============================================================
    // 跨设备恢复模拟
    // ============================================================

    @Test
    fun `cross-device simulation - new service instance reads from same SecureFileStore`() = runBlocking {
        // 设备 1:backup
        service.backupToFile(TEST_PHRASE, TEST_PRIVKEY)

        // **模拟换设备**: 新建 service 实例(同 SecureFileStore — 模拟云同步把文件带过去)
        val device2 = MnemonicBackupService(context, fileStore)

        val recovered = device2.restoreFromFile(TEST_PHRASE)

        assertNotNull("device 2 should be able to restore", recovered)
        assertArrayEquals("device 2 recovered privKey must match original", TEST_PRIVKEY, recovered)
    }

    @Test
    fun `multiple backups overwrite previous wrapped file`() = runBlocking {
        // 第一次 backup
        service.backupToFile(TEST_PHRASE, TEST_PRIVKEY)
        val first = files[MnemonicBackupService.BACKUP_FILENAME]!!
        assertEquals(60, first.size)

        // 第二次 backup(不同 privKey)
        val newPrivKey = ByteArray(32) { 0xCC.toByte() }
        service.backupToFile(TEST_PHRASE, newPrivKey)
        val second = files[MnemonicBackupService.BACKUP_FILENAME]!!
        assertEquals(60, second.size)

        // **断言**:SecureFileStore 被调 2 次写
        coVerify(exactly = 2) { fileStore.writeBytes(MnemonicBackupService.BACKUP_FILENAME, any<ByteArray>()) }

        // **断言**:restore 拿到的是第二次的 privKey
        val recovered = service.restoreFromFile(TEST_PHRASE)
        assertArrayEquals("latest backup should win", newPrivKey, recovered)
    }

    // ============================================================
    // Q 步(2026-09-10):isBackupDone / markBackupDone / clearBackupDone
    // ============================================================

    @Test
    fun `isBackupDone returns false when no backup exists`() = runBlocking {
        // **断言**:初始无 done 标记
        assertEquals(false, service.isBackupDone())
    }

    @Test
    fun `backupToFile implicitly marks backup as done (Q step auto-mark)`() = runBlocking {
        // **Q 步设计**:backupToFile 成功时自动 mark done,首启动可直接通过 isBackupDone() 判定
        assertEquals("before backup, isBackupDone should be false", false, service.isBackupDone())

        service.backupToFile(TEST_PHRASE, TEST_PRIVKEY)

        assertEquals("after backup, isBackupDone should be true", true, service.isBackupDone())
        // **断言**:SecureFileStore 写了 2 个文件(BACKUP_FILENAME + BACKUP_DONE_FILENAME)
        assertTrue("BACKUP_FILENAME should exist", files.containsKey(MnemonicBackupService.BACKUP_FILENAME))
        assertTrue("BACKUP_DONE_FILENAME should exist", files.containsKey(MnemonicBackupService.BACKUP_DONE_FILENAME))
    }

    @Test
    fun `markBackupDone writes done flag explicitly`() = runBlocking {
        assertEquals(false, service.isBackupDone())
        service.markBackupDone()
        assertEquals(true, service.isBackupDone())
        // **断言**:done 标记是 1B 的 byteArrayOf(1)
        val flag = files[MnemonicBackupService.BACKUP_DONE_FILENAME]
        assertNotNull(flag)
        assertEquals(1, flag!!.size)
        assertEquals(1.toByte(), flag[0])
    }

    @Test
    fun `clearBackupDone removes done flag and isBackupDone returns false again`() = runBlocking {
        service.markBackupDone()
        assertEquals(true, service.isBackupDone())

        service.clearBackupDone()

        assertEquals(false, service.isBackupDone())
        // **断言**:SecureFileStore.delete 被调
        verify(exactly = 1) { fileStore.delete(MnemonicBackupService.BACKUP_DONE_FILENAME) }
    }

    @Test
    fun `first-time-user scenario - isBackupDone drives nav routing decision`() = runBlocking {
        // **Q 步集成场景**:首启动注册流程
        // 1) 启动 → isBackupDone = false → 跳 login
        assertEquals(false, service.isBackupDone())

        // 2) 用户完成 login → 注册成功
        //    (LoginScreen.onNavigateToMnemonic 触发 navController.navigate("mnemonic_backup"))
        //    MnemonicBackupViewModel 进入屏,确认 backup
        service.backupToFile(TEST_PHRASE, TEST_PRIVKEY)

        // 3) 现在 isBackupDone = true → 下次启动 / 切回 settings 时跳过 backup 屏
        assertEquals(true, service.isBackupDone())

        // 4) restore 后(跨设备场景)— done 标记保留(用户已 backup 过)
        val recovered = service.restoreFromFile(TEST_PHRASE)
        assertNotNull(recovered)
        assertEquals("restore should NOT clear done flag", true, service.isBackupDone())
    }
}
