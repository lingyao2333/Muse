// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// X25519 — 32B 公钥 + 32B 私钥 + ECDH 共享秘密
//
// 用途:M4 信封加密 §5.4 步骤 2.1 — sender_priv + recipient_pub → shared_secret
//
// 注:本类只做 ECDH,不做 X25519 私钥本身怎么生成(我们不调用
// crypto_box_keypair 因为 Curve25519 公钥派生依赖 basepoint 固定值,
// 直接用 crypto_scalarmult_base 反而更显式可控)。

package com.muse.feature.sync.crypto

import java.security.SecureRandom

/** X25519 公钥 32 字节 */
typealias X25519PublicKey = ByteArray

/** X25519 私钥 32 字节 */
typealias X25519SecretKey = ByteArray

/** X25519 ECDH 共享秘密 32 字节 */
typealias X25519SharedSecret = ByteArray

object X25519 {

    private const val KEY_LEN = 32

    /**
     * RFC 7748 §5 X25519 标准 basepoint(小端 u9)
     */
    private val BASEPOINT: ByteArray = byteArrayOf(
        9, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0,
    )

    /**
     * 生成 X25519 keypair。
     *
     * 私钥 = SecureRandom 32 字节(libsodium scalarmult_curve25519 内部做 RFC 7748 clamp)。
     * 公钥 = scalarmult(priv, BASEPOINT)。
     */
    fun generateKeyPair(): Pair<X25519PublicKey, X25519SecretKey> {
        val sk = ByteArray(KEY_LEN)
        SecureRandom().nextBytes(sk)
        val pk = publicKeyFromSecret(sk)
        return pk to sk
    }

    /**
     * 由私钥派生公钥(pub = BASEPOINT * priv)。
     */
    fun publicKeyFromSecret(secretKey: X25519SecretKey): X25519PublicKey {
        require(secretKey.size == KEY_LEN) {
            "X25519 secret must be 32 bytes, got ${secretKey.size}"
        }
        val pk = ByteArray(KEY_LEN)
        val rc = Sodium.instance.crypto_scalarmult_curve25519(pk, secretKey, BASEPOINT)
        check(rc == 0) { "X25519 base multiplication failed: $rc" }
        return pk
    }

    /**
     * X25519 ECDH:计算共享秘密 shared = priv * peerPub。
     *
     * 双方各算一次得到同一 shared secret。
     * libsodium scalarmult_curve25519 内部已 clamp + RFC 7748。
     */
    fun sharedSecret(priv: X25519SecretKey, peerPub: X25519PublicKey): X25519SharedSecret {
        require(priv.size == KEY_LEN) { "priv must be 32 bytes" }
        require(peerPub.size == KEY_LEN) { "peerPub must be 32 bytes" }
        val out = ByteArray(KEY_LEN)
        val rc = Sodium.instance.crypto_scalarmult_curve25519(out, priv, peerPub)
        check(rc == 0) { "X25519 scalarmult failed: $rc" }
        return out
    }
}