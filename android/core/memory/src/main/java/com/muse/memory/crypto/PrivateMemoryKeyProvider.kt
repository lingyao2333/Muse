// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PrivateMemoryKeyProvider — PRIVATE 人格独立记忆密钥(记忆 4.2)
//
// 独立于 DatabaseKeyManager 的 SQLCipher 主密钥:
//   - 32B 随机密钥存 SecureFileStore(filesDir/keystore/memory_private_ikm_v1.bin,
//     生产走 AndroidKeystore EncryptedFile)
//   - 首次启动生成,后续读回;进程启动时喂入 MemoryCrypto.providePrivateIkm
//   - 不参与任何云端同步/导出
// 2026-12-24:补 Keystore 瞬时错误重试(与 SyncKeyPairStore 同策略),失败显式抛错

package com.muse.memory.crypto

import kotlinx.coroutines.delay
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PrivateMemoryKeyProvider @Inject constructor(
    private val secureFileStore: SecureFileStore,
    private val memoryCrypto: MemoryCrypto,
) {
    companion object {
        const val FILENAME = "memory_private_ikm_v1.bin"
        private const val KEY_LEN = 32
        private const val MAX_RETRIES = 3
        private const val RETRY_DELAY_MS = 200L
    }

    /**
     * 读取已有密钥或生成新密钥,并注入 MemoryCrypto。
     * 幂等:重复调用返回同一密钥。
     * Keystore 瞬时错误最多重试 3 次,仍失败抛 IllegalStateException(由调用方记录)。
     */
    suspend fun ensureProvided(): ByteArray {
        var lastError: Throwable? = null
        for (attempt in 1..MAX_RETRIES) {
            try {
                val existing = secureFileStore.readBytes(FILENAME)?.takeIf { it.size == KEY_LEN }
                val key = existing ?: ByteArray(KEY_LEN)
                    .also { SecureRandom().nextBytes(it) }
                    .also { secureFileStore.writeBytes(FILENAME, it) }
                memoryCrypto.providePrivateIkm(key)
                return key
            } catch (t: Throwable) {
                lastError = t
                if (attempt < MAX_RETRIES) delay(RETRY_DELAY_MS * attempt)
            }
        }
        throw IllegalStateException("PRIVATE 独立记忆密钥初始化失败(重试 $MAX_RETRIES 次)", lastError)
    }
}
