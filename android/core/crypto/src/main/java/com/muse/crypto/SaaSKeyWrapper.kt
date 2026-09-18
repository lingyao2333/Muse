// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SaaSKeyWrapper — DEK(mnemonic seed)→ AES-256-GCM 包裹本地密钥
//
// 用途:跨设备恢复路径
//   1. 用户首次注册 → 生成 SyncKeyPair(私钥落 EncryptedFile,M3 SecureFileStore 加密)
//   2. 用户备份 12 词 → DEK = PBKDF2(mnemonic) + HKDF-SHA256(info="muse-sync-v1")
//   3. SaaSKeyWrapper.wrap(syncKeyPair.privKey) → AES-GCM(DEK, nonce, privKey) → 落 EncryptedFile
//   4. 换设备:输入 12 词 → 派生 DEK → unwrap → 恢复 privKey → SyncKeyPairStore.writeBytes
//
// 设计要点:
//   - DEK 不持久化,只从 mnemonic 派生(丢了助记词 = 丢了 DEK = 重新注册)
//   - wrap/unwrap 是 deterministic shape:AES-256-GCM nonce 12B + ciphertext 32B + MAC 16B
//   - 信息论安全:DEK 由 mnemonic 决定,nonce 随机化 ciphertext,跨平台互通
//
// 构造:非 Hilt,纯类;services 持有引用。

package com.muse.crypto

import android.content.Context
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.crypto.Mac
import java.security.SecureRandom

class SaaSKeyWrapper(private val context: Context) {

    companion object {
        private const val DEK_LEN = 32      // AES-256
        private const val NONCE_LEN = 12     // AES-GCM nonce
        private const val MAC_LEN = 16       // AES-GCM tag
        private const val HKDF_INFO = "muse-sync-v1"
        private const val SALT = "muse-bip39-seed-v1"  // HKDF salt(固定,mnemonic 已自带熵)
    }

    private val mnemonicGen: Mnemonic by lazy { Mnemonic(context) }

    /**
     * 用 mnemonic 派生 DEK。
     */
    fun deriveDek(mnemonic: MnemonicPhrase, passphrase: CharArray = charArrayOf()): ByteArray {
        val seed = mnemonicGen.toSeed(mnemonic, passphrase)
        return HkdfSha256.derive(
            ikm = seed,
            salt = SALT.toByteArray(),
            info = HKDF_INFO.toByteArray(),
            outlen = DEK_LEN,
        )
    }

    /**
     * 包裹私钥(本地密钥)用 DEK。
     */
    fun wrap(dek: ByteArray, plaintext: ByteArray): ByteArray {
        require(dek.size == DEK_LEN) { "DEK must be 32B, got ${dek.size}" }
        val nonce = ByteArray(NONCE_LEN).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(dek, "AES"),
            GCMParameterSpec(128, nonce),
        )
        val ctWithMac = cipher.doFinal(plaintext)
        return nonce + ctWithMac
    }

    /**
     * 解开 wrap() 包裹的私钥。
     */
    fun unwrap(dek: ByteArray, wrapped: ByteArray): ByteArray {
        require(dek.size == DEK_LEN) { "DEK must be 32B, got ${dek.size}" }
        require(wrapped.size >= NONCE_LEN + MAC_LEN) {
            "wrapped too short: ${wrapped.size}"
        }
        val nonce = wrapped.copyOfRange(0, NONCE_LEN)
        val ctWithMac = wrapped.copyOfRange(NONCE_LEN, wrapped.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(dek, "AES"),
            GCMParameterSpec(128, nonce),
        )
        return cipher.doFinal(ctWithMac)
    }

    /**
     * 完整恢复路径:输入 12 词 + 包裹的私钥 → 输出原私钥。
     */
    fun recover(mnemonic: MnemonicPhrase, wrappedPrivKey: ByteArray, passphrase: CharArray = charArrayOf()): ByteArray {
        val dek = deriveDek(mnemonic, passphrase)
        return unwrap(dek, wrappedPrivKey)
    }
}

/**
 * HKDF-SHA256 extract + expand(纯 Java,跟 feature/sync Hkdf.kt 同实现)
 */
internal object HkdfSha256 {
    fun derive(ikm: ByteArray, salt: ByteArray?, info: ByteArray?, outlen: Int): ByteArray {
        require(outlen > 0) { "outlen must be > 0" }
        val effectiveSalt = salt ?: ByteArray(32)
        val prk = hmacSha256(effectiveSalt, ikm)

        val out = ByteArray(outlen)
        var offset = 0
        var prev = ByteArray(0)
        var counter = 1
        while (offset < outlen) {
            val input = ByteArray(prev.size + (info?.size ?: 0) + 1)
            System.arraycopy(prev, 0, input, 0, prev.size)
            if (info != null) System.arraycopy(info, 0, input, prev.size, info.size)
            input[input.size - 1] = counter.toByte()
            prev = hmacSha256(prk, input)
            val take = minOf(prev.size, outlen - offset)
            System.arraycopy(prev, 0, out, offset, take)
            offset += take
            counter++
        }
        return out
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }
}
