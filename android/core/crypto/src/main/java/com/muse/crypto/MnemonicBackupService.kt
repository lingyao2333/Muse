// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MnemonicBackupService — 把本设备 SyncKeyPair 私钥用 BIP39 助记词 DEK 包裹
//
// 用途:M4.5-B 跨设备恢复(SPEC §6)
//   1. 用户注册成功后 → 生成 12 词助记词 → 用 SaaSKeyWrapper.wrap() 包裹 SyncKeyPair 私钥
//   2. 包裹结果(60B)落 SecureFileStore(mnemonic_backup_v1.bin)— AndroidKeystore + EncryptedFile 加密
//   3. 用户在新设备输入 12 词 → SaaSKeyWrapper.unwrap() 恢复私钥 → SyncKeyPairStore.writeRawKey()
//
// 与 SyncKeyPairStore 的关系:
//   - SyncKeyPairStore:日常 push/pull 用(AndroidKeystore 直接包 32B 私钥)
//   - MnemonicBackupService:换设备备份用(DEK 由助记词派生,跨设备/重装可重建)
// 两者并存:SyncKeyPair 是热数据(每次 push 解密),Mnemonic backup 是冷数据(只在用户主动备份时读写)
//
// N+O 步(2026-09-10):用 SecureFileStore 替代 plaintext file I/O 占位

package com.muse.crypto

import android.content.Context
import com.muse.crypto.wordlist.MnemonicWordlist
import com.muse.memory.crypto.SecureFileStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MnemonicBackupService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val secureFileStore: SecureFileStore,   // N 步:复用 core:memory SecureFileStore
) {
    private val mnemonic: Mnemonic by lazy { Mnemonic(context) }
    private val wrapper: SaaSKeyWrapper by lazy { SaaSKeyWrapper(context) }

    companion object {
        /** 备份文件名(filesDir/keystore/ 下,AndroidKeystore + EncryptedFile 包裹) */
        const val BACKUP_FILENAME = "mnemonic_backup_v1.bin"
        /**
         * backup-done 标记文件名(EncryptedFile 包裹的 1B)
         *
         * Q 步(2026-09-10):用于首启动判定"是否已完成强制 backup 引导"。
         *   - 仅 backup 文件存在不能判定 — restore 路径会写新 backup,不需要再引导
         *   - 标记文件独立存在,确保用户明确"看到了 12 词并勾选确认"
         */
        const val BACKUP_DONE_FILENAME = "mnemonic_backup_done_v1.flag"
        /** 单条包裹大小(32B privKey + 12B nonce + 16B GCM MAC = 60B) */
        const val WRAPPED_LEN = 32 + 12 + 16
    }

    /**
     * 生成新 12 词助记词(M4.5-B 默认 English,中文由 UI 切换)。
     */
    suspend fun generateMnemonic(wordlist: MnemonicWordlist = MnemonicWordlist.ENGLISH): MnemonicPhrase =
        withContext(Dispatchers.IO) { mnemonic.generate(wordlist) }

    /**
     * 用 mnemonic 包裹 privKey,落 SecureFileStore(mnemonic_backup_v1.bin)。
     *
     * @param phrase  12 词助记词(用户须立即抄写备份)
     * @param privKey 32B SyncKeyPair 私钥(来自 SyncKeyPairStore.secretKey())
     * @return wrapped bytes(60B)
     */
    suspend fun backupToFile(
        phrase: MnemonicPhrase,
        privKey: ByteArray,
        passphrase: CharArray = charArrayOf(),
    ): ByteArray = withContext(Dispatchers.IO) {
        require(privKey.size == 32) { "privKey must be 32B, got ${privKey.size}" }
        val dek = wrapper.deriveDek(phrase, passphrase)
        val wrapped = wrapper.wrap(dek, privKey)
        // N 步:用 SecureFileStore 替代 plaintext file I/O
        secureFileStore.writeBytes(BACKUP_FILENAME, wrapped)
        // **Q 步(2026-09-10)**: 完成 backup 同时落 done 标记,首启动判定走 isBackupDone()
        // 写在 backupToFile 内(而非 markBackupDone 单开):保证"backup 落盘 = 引导完成"
        secureFileStore.writeBytes(BACKUP_DONE_FILENAME, byteArrayOf(1))
        wrapped
    }

    /**
     * 从 backup 文件 + mnemonic 恢复 privKey。
     *
     * O 步(2026-09-10):只返 raw 32B privKey,**不**写回 SyncKeyPairStore
     * (避免 core:crypto → feature:sync 反向依赖)。调用方(ViewModel)拿到后
     * 自己 inject SyncKeyPairStore 再调 writeRawKey。
     *
     * @param phrase 用户输入的 12 词助记词
     * @return 32B 原始 privKey — 调用方需 SyncKeyPairStore.writeRawKey()
     */
    suspend fun restoreFromFile(
        phrase: MnemonicPhrase,
        passphrase: CharArray = charArrayOf(),
    ): ByteArray? = withContext(Dispatchers.IO) {
        val wrapped = secureFileStore.readBytes(BACKUP_FILENAME) ?: return@withContext null
        wrapper.recover(phrase, wrapped, passphrase)
    }

    /**
     * Q 步(2026-09-10):首启动判定 backup 是否已 done。
     *
     * 用于首启动注册流程判断是否跳过强制 backup 引导屏。
     * 注意:仅检查 done 标记,不看 backup 文件本身(避免 restore 路径误判)。
     */
    suspend fun isBackupDone(): Boolean = withContext(Dispatchers.IO) {
        secureFileStore.exists(BACKUP_DONE_FILENAME)
    }

    /**
     * Q 步(2026-09-10):手动 mark backup done(供 backupToFile 之外的路径调用)。
     *
     * 当前只有 backupToFile 内部会调,保留 API 以便:
     *   - 测试用(直接落 done 标记,不真 wrap)
     *   - 未来 restore 路径成功时也 mark done(用户在备份缺失设备上 restore 后跳过引导)
     */
    suspend fun markBackupDone() = withContext(Dispatchers.IO) {
        secureFileStore.writeBytes(BACKUP_DONE_FILENAME, byteArrayOf(1))
    }

    /**
     * Q 步(2026-09-10):清除 backup done 标记(测试 / 用户主动重置时用)。
     */
    suspend fun clearBackupDone() = withContext(Dispatchers.IO) {
        secureFileStore.delete(BACKUP_DONE_FILENAME)
    }
}
