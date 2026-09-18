// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Hkdf — HKDF-SHA256 extract + expand(纯 Java 实现,不依赖 libsodium)
//
// 用途:M4 §5.4 步骤 2.2
//   wrap_key = HKDF-SHA256(shared_secret, salt=nil, info=device_key_id, L=32)
//
// 实装理由:libsodium 1.0.22 把 `crypto_kdf_hkdf_sha256` 拆成 `_extract` + `_expand`
// 两个原语,而 Kotlin JNA 绑定仍按 libsodium 1.0.5 的合并 API 命名。
// 改用纯 Java javax.crypto.Mac(HMAC-SHA256) 实现 HKDF-RFC5869,免去 JNA 兼容坑,
// 跟 JS 端(libsodium-wrappers / Node webcrypto.subtle HKDF)行为完全一致。
//
// 算法严格按 RFC 5869:
//   1. Extract: PRK = HMAC-SHA256(salt, IKM)
//      (盐为 nil/空时,RFC 5869 §2.2 规定用零长度串 — Java 直接传 0 长度 byte[])
//   2. Expand: OKM = T(1) || T(2) || ... where
//      T(i) = HMAC-SHA256(PRK, T(i-1) || info || i)
//   3. 取前 L 字节

package com.muse.feature.sync.crypto

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** HKDF-SHA256 输出长度(§5.4:32 字节 wrap_key) */
const val HKDF_OUTPUT_LEN = 32

object Hkdf {

    /**
     * HKDF-SHA256 extract + expand(RFC 5869)
     *
     * @param ikm     input keying material(>= 16B;典型值 = X25519 shared secret 32B)
     * @param salt    extract salt(可空 = 无 salt,RFC 5869 §2.2 用零长度串)
     * @param info    expand context info(可空;典型值 = device_key_id UTF-8 字节)
     * @param outlen  输出字节数(典型值 = 32)
     * @return        派生密钥
     */
    fun derive(ikm: ByteArray, salt: ByteArray?, info: ByteArray?, outlen: Int = HKDF_OUTPUT_LEN): ByteArray {
        require(outlen > 0) { "outlen must be > 0" }
        require(ikm.size >= 16) { "ikm too short: ${ikm.size} (HKDF needs >= 16B)" }

        // ─── 1. Extract: PRK = HMAC-SHA256(salt, IKM) ───
        // RFC 5869 §2.2: 当 salt 未提供时,使用 HashLen 零字节(对 SHA256 = 32 字节零)
        val effectiveSalt = salt ?: ByteArray(32)
        val prk = hmacSha256(effectiveSalt, ikm)

        // ─── 2. Expand: T(i) = HMAC-SHA256(PRK, T(i-1) || info || i) ───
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
