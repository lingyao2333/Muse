// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// AesGcm — AES-256-GCM(libsodium 1.0.22 crypto_aead_aes256gcm_*)
//
// 用途:M4 §5.4 步骤 2.3 + 步骤 3
//   - DEK wrap: AES-256-GCM(wrap_key, nonce_wrap, plaintext=DEK)
//   - 明文 seal: AES-256-GCM(DEK, nonce_ct, plaintext=plaintext, aad=collection|key)
//
// libsodium AES-GCM 与 JCA 兼容(同样的 12B nonce + 16B MAC + 32B key),
// 只是 API 顺序与 Java Cipher 不同(直接 ByteArray 进出,无 IV/GCMParameterSpec)。

package com.muse.feature.sync.crypto

import com.muse.feature.sync.crypto.LibsodiumNative.Companion.AES256GCM_KEYBYTES
import com.muse.feature.sync.crypto.LibsodiumNative.Companion.AES256GCM_MACBYTES
import com.muse.feature.sync.crypto.LibsodiumNative.Companion.AES256GCM_NPUBBYTES

/** AES-256-GCM 加密:输出 ciphertext || MAC(默认顺序) */
object AesGcm {

    init {
        require(AES256GCM_KEYBYTES == 32) { "libsodium AES-GCM key must be 32B" }
        require(AES256GCM_NPUBBYTES == 12) { "libsodium AES-GCM nonce must be 12B" }
        require(AES256GCM_MACBYTES == 16) { "libsodium AES-GCM MAC must be 16B" }
    }

    /**
     * AES-256-GCM encrypt。
     *
     * @return 密文 = ciphertext || MAC(libsodium 默认顺序),长度 = mlen + 16
     */
    fun encrypt(
        key: ByteArray,
        nonce: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray? = null,
    ): ByteArray {
        require(key.size == AES256GCM_KEYBYTES) {
            "AES-GCM key must be 32B, got ${key.size}"
        }
        require(nonce.size == AES256GCM_NPUBBYTES) {
            "AES-GCM nonce must be 12B, got ${nonce.size}"
        }
        val out = ByteArray(plaintext.size + AES256GCM_MACBYTES)
        val clenHolder = LongArray(1)
        val rc = Sodium.instance.crypto_aead_aes256gcm_encrypt(
            out, clenHolder,
            plaintext, plaintext.size.toLong(),
            aad, (aad?.size ?: 0).toLong(),
            null,           // nsec: libsodium 保留参数,必须 null
            nonce, key,
        )
        check(rc == 0) { "AES-256-GCM encrypt failed: $rc" }
        check(clenHolder[0] == out.size.toLong()) {
            "AES-GCM output length mismatch: got ${clenHolder[0]} want ${out.size}"
        }
        return out
    }

    /**
     * AES-256-GCM decrypt。MAC/AAD 校验失败抛 IllegalStateException(libsodium rc=-1)。
     */
    fun decrypt(
        key: ByteArray,
        nonce: ByteArray,
        ciphertext: ByteArray,
        aad: ByteArray? = null,
    ): ByteArray {
        require(key.size == AES256GCM_KEYBYTES) {
            "AES-GCM key must be 32B, got ${key.size}"
        }
        require(nonce.size == AES256GCM_NPUBBYTES) {
            "AES-GCM nonce must be 12B, got ${nonce.size}"
        }
        require(ciphertext.size >= AES256GCM_MACBYTES) {
            "ciphertext too short (need >= ${AES256GCM_MACBYTES}B MAC)"
        }
        val out = ByteArray(ciphertext.size - AES256GCM_MACBYTES)
        val mlenHolder = LongArray(1)
        val rc = Sodium.instance.crypto_aead_aes256gcm_decrypt(
            out, mlenHolder,
            ciphertext, ciphertext.size.toLong(),
            aad, (aad?.size ?: 0).toLong(),
            null,           // nsec: libsodium 保留参数,必须 null
            nonce, key,
        )
        check(rc == 0) { "AES-256-GCM decrypt failed (bad MAC or AAD mismatch): $rc" }
        check(mlenHolder[0] == out.size.toLong()) {
            "AES-GCM output length mismatch: got ${mlenHolder[0]} want ${out.size}"
        }
        return out
    }

    /** 生成 12 字节随机 nonce(libsodium randombytes_buf,密码学安全) */
    fun randomNonce(): ByteArray {
        val n = ByteArray(AES256GCM_NPUBBYTES)
        Sodium.instance.randombytes_buf(n, AES256GCM_NPUBBYTES.toLong())
        return n
    }

    /** 生成 32 字节随机 key */
    fun randomKey(): ByteArray {
        val k = ByteArray(AES256GCM_KEYBYTES)
        Sodium.instance.randombytes_buf(k, AES256GCM_KEYBYTES.toLong())
        return k
    }
}