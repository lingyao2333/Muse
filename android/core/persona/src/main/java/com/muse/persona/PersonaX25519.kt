// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PersonaX25519 — X25519 keypair 生成 + RFC 7748 clamp
//
// 用途:PRIVATE persona 需要 envelope 加密自身 traits(M5+ 实装 envelope + traits),
// 本类先生成真随机 keypair。M4.5-C 阶段先落地 keypair 本地存储,envelope 加密留 M5+。
//
// 算法:
//   - secret = SecureRandom(32B)
//   - clamp per RFC 7748: sk[0] &= 248; sk[31] &= 127; sk[31] |= 64
//   - public = scalarmult(sk, basepoint_9)
//
// 实现选择:libsodium scalarmult_curve25519(已对齐 Muse Android envelope 链路,
// feature/sync 用同一组 crypto primitives)。libsodium-android.aar 通过本地
// fileTree 依赖注入(m4.5-c 落地)。
//
// 替代方案:Android KeyPairGenerator("XDH") 需要 API 33+,我们 minSdk 26,故用
// libsodium 保证向后兼容。

package com.muse.persona

import com.sun.jna.Native
import com.sun.jna.Library
import com.sun.jna.Pointer
import java.security.SecureRandom

/**
 * JNA 直连 libsodium X25519 子集
 * 只用 2 个原语:scalarmult_curve25519 + scalarmult_base(后者实际是同一函数
 * scalarmult + 硬编码 basepoint 9,libsodium 命名)。Sodium.instance 的初始化
 * 复用 MuseApp.onCreate 的 System.loadLibrary("sodium")。
 */
internal interface SodiumX25519 : Library {
    companion object {
        const val LIB_NAME = "sodium"

        @JvmStatic
        val instance: SodiumX25519 by lazy {
            Native.load(LIB_NAME, SodiumX25519::class.java) as SodiumX25519
        }
    }

    /** crypto_scalarmult_curve25519 — out = sk * pub */
    fun crypto_scalarmult_curve25519(
        out: ByteArray, sk: ByteArray, pub: ByteArray,
    ): Int

    /** crypto_scalarmult_base — out = sk * basepoint_9 */
    fun crypto_scalarmult_base(out: ByteArray, sk: ByteArray): Int
}

object PersonaX25519 {

    /** X25519 密钥长度(字节) */
    const val KEY_LEN = 32

    /**
     * 生成 X25519 keypair。
     *
     * @return (publicKey, secretKey),均为 32B
     */
    fun generateKeyPair(): Pair<ByteArray, ByteArray> {
        val sk = ByteArray(KEY_LEN)
        SecureRandom().nextBytes(sk)
        return deriveKeyPair(sk)
    }

    /**
     * 由私钥派生公钥(pub = BASEPOINT * priv,RFC 7748 clamp 由 libsodium 内部做)。
     *
     * @return (publicKey, secretKey) — secretKey 已是 RFC 7748 clamp 后的值
     */
    fun deriveKeyPair(sk: ByteArray): Pair<ByteArray, ByteArray> {
        require(sk.size == KEY_LEN) { "X25519 secret must be 32 bytes, got ${sk.size}" }
        val clamped = sk.copyOf()
        clamped[0] = (clamped[0].toInt() and 248).toByte()
        clamped[31] = ((clamped[31].toInt() and 127) or 64).toByte()
        val pk = ByteArray(KEY_LEN)
        val rc = SodiumX25519.instance.crypto_scalarmult_base(pk, clamped)
        check(rc == 0) { "X25519 base multiplication failed: $rc" }
        return pk to clamped
    }

    /**
     * 检测 32B 字节数组是否全为 0(M4.5-C 之前的占位公钥)。
     *
     * 真正的 X25519 公钥几乎不可能全 0(概率 ≈ 2^-256),所以这个判断
     * 在迁移路径上绝对可靠。
     */
    fun isAllZero(bytes: ByteArray?): Boolean {
        if (bytes == null || bytes.size != KEY_LEN) return false
        return bytes.all { it == 0.toByte() }
    }
}
