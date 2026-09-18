// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// DatabaseKeyManager — SQLCipher 32 字节 passphrase 生命周期管理
// M3.5 改进:支持 mode 切换(NOBIO ↔ BIO)
//   - 启动时读 SharedPreferences("muse_crypto_mode") → Mode
//   - ensureUnlocked 用 wrapper.decrypt 拿到明文
//   - 用户切换 mode → setMode(newMode) + re-wrap
//
// M3.5.1 重构(wrapper 抽象):
//   PassphraseKeyWrapper / SecureFileStore 都是接口,Hilt 根据 CryptoEnvironment
//   注入 AndroidKeystore 或 SoftwareFallback 实现。

package com.muse.memory.crypto

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SQLCipher passphrase 生命周期管理(支持 mode 切换)
 *
 * 启动流程:
 *   1. ensureUnlocked() 读 filesDir/keystore/wrapped_passphrase_v1.bin
 *   2. PassphraseKeyWrapper.decrypt() 拿到 32 字节明文
 *   3. SecureRandom 32 字节首次启动自动生成
 *   4. lock() 内存清零
 *   5. setMode(BIO) → 重新 wrap wrapped file 到新 alias + 删旧 alias
 */
@Singleton
class DatabaseKeyManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val wrapper: PassphraseKeyWrapper,
    private val fileStore: SecureFileStore,
) {
    companion object {
        private const val WRAPPED_FILE = "wrapped_passphrase_v1.bin"
        private const val PASSPHRASE_LENGTH = 32  // SQLCipher 标准
        private const val PREFS_NAME = "muse_crypto_prefs"
        private const val KEY_MODE = "mode"
    }

    private val mutex = Mutex()
    private var unlockedPassphrase: ByteArray? = null
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 当前 crypto mode(UI 层观察) */
    val mode: StateFlow<PassphraseKeyWrapper.Mode> get() = wrapper.mode

    /**
     * 是否已解锁(明文 passphrase 驻留内存)
     */
    val isUnlocked: Boolean
        get() = unlockedPassphrase != null

    /**
     * 确保 passphrase 已解密到内存
     * - 已有 → 直接返回
     * - 无 wrapped file → 生成新随机 32 字节 + wrapper.wrap + 写
     * - 有 wrapped file → wrapper.unwrap + 缓存
     */
    suspend fun ensureUnlocked(): ByteArray = mutex.withLock {
        unlockedPassphrase?.let { return@withLock it }

        val plaintext: ByteArray = withContext(Dispatchers.IO) {
            if (fileStore.exists(WRAPPED_FILE)) {
                val wrapped = fileStore.readBytes(WRAPPED_FILE)
                    ?: throw IllegalStateException("wrapped file 存在但读取失败")
                wrapper.decrypt(wrapped)
            } else {
                // 首次启动 → 生成 32 字节随机 + wrap + 写
                val fresh = ByteArray(PASSPHRASE_LENGTH).also {
                    SecureRandom().nextBytes(it)
                }
                val wrapped = wrapper.encrypt(fresh)
                fileStore.writeBytes(WRAPPED_FILE, wrapped)
                fresh
            }
        }
        unlockedPassphrase = plaintext
        plaintext
    }

    /**
     * 锁定:清零内存中明文 passphrase
     */
    fun lock() {
        unlockedPassphrase?.fill(0)
        unlockedPassphrase = null
    }

    /**
     * **M3.5 新增**: 切换 crypto mode + re-wrap wrapped file
     *
     * 流程:
     *   1. 先确保 unlockedPassphrase 拿到明文
     *   2. 用新 mode 重新 wrap + 写 wrapped file
     *   3. 删 wrapper 的旧 master key(节省空间)
     *   4. 更新 SharedPreferences + StateFlow
     *
     * 注意:BIO 模式切换时调用方必须先 BiometricGate.prompt() 成功,
     * 否则 wrapper.encrypt 会抛 UserNotAuthenticatedException(仅 AndroidKeystore 实现)。
     */
    suspend fun setMode(newMode: PassphraseKeyWrapper.Mode) = mutex.withLock {
        if (wrapper.mode.value == newMode) return@withLock

        // 确保有明文(可能为空,因为切换发生在 lock 状态)
        val plaintext = unlockedPassphrase ?: ensureUnlockedLocked()

        // 用新 mode 重新 wrap + 写
        val newWrapped = withContext(Dispatchers.IO) {
            wrapper.encrypt(plaintext, newMode)
        }
        withContext(Dispatchers.IO) {
            fileStore.writeBytes(WRAPPED_FILE, newWrapped)
        }

        // 删旧 master key(节省空间)
        withContext(Dispatchers.IO) {
            wrapper.deleteMasterKey()
        }

        // 通知 wrapper 切换内部 mode + 持久化到 prefs
        wrapper.setMode(newMode)
        prefs.edit().putString(KEY_MODE, newMode.name).apply()
    }

    /**
     * mutex.withLock 内部调 ensureUnlocked 不能直接 await 自身,拆 helper。
     */
    private suspend fun ensureUnlockedLocked(): ByteArray {
        return if (fileStore.exists(WRAPPED_FILE)) {
            val wrapped = fileStore.readBytes(WRAPPED_FILE)
                ?: throw IllegalStateException("wrapped file 存在但读取失败")
            wrapper.decrypt(wrapped)
        } else {
            val fresh = ByteArray(PASSPHRASE_LENGTH).also { SecureRandom().nextBytes(it) }
            val wrapped = wrapper.encrypt(fresh)
            fileStore.writeBytes(WRAPPED_FILE, wrapped)
            fresh
        }.also { unlockedPassphrase = it }
    }
}
