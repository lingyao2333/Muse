// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PersonaKeyStore — PRIVATE persona 私钥持久化
//
// 文件布局(filesDir/keystore/persona_privkey_v1_<persona_id>.bin):
//   - 32B X25519 secret key(经过 AndroidKeystore + EncryptedFile 包装)
//   - 文件不存在 → 首次 generate
//
// 与 SyncKeyPairStore 的区别:
//   - SyncKeyPairStore:1 对 / device(用于 sync 信封 push/pull),复用 SecureFileStore
//   - PersonaKeyStore:1 对 / PRIVATE persona,独立命名空间(persona 可能增删,
//     SyncKeyPair 全局唯一不变)
//
// 不做 pass rotation(M4.5-C 不在范围)。

package com.muse.persona

import com.muse.memory.crypto.SecureFileStore
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 单 PRIVATE persona 的 keypair 存储。
 */
@Singleton
class PersonaKeyStore @Inject constructor(
    private val secureFileStore: SecureFileStore,
) {
    companion object {
        /** 文件名前缀;后缀 = persona_id(避免不同 persona 互串) */
        private const val FILENAME_PREFIX = "persona_privkey_v1_"
        private const val X25519_KEY_LEN = 32
    }

    /**
     * 为指定 persona 生成 X25519 keypair,落 EncryptedFile,返回 (publicKey, secretKey)。
     *
     * 幂等:已存在 → 读回现有 keypair(M4.5-C 实装后所有 PRIVATE persona 创建
     * 都是同一路径)。
     */
    suspend fun getOrCreate(personaId: String): Pair<ByteArray, ByteArray> {
        val filename = FILENAME_PREFIX + personaId
        val existing = secureFileStore.readBytes(filename)
        if (existing != null && existing.size == X25519_KEY_LEN) {
            val pk = PersonaX25519.deriveKeyPair(existing).first
            return pk to existing
        }
        // 首次:SecureRandom + EncryptedFile 落盘
        val (pk, sk) = PersonaX25519.generateKeyPair()
        secureFileStore.writeBytes(filename, sk)
        return pk to sk
    }

    /** 测试用:删 cache + 删文件 */
    suspend fun reset(personaId: String) {
        secureFileStore.delete(FILENAME_PREFIX + personaId)
    }
}
