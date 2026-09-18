// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// LibsodiumNative — JNA 直连 libsodium 1.0.22 的 JNI bindings
//
// 仅引入 M4 信封加密必须的 4 类原语:
//   1. randombytes_buf              — 32 字节 DEK / 私钥 / nonce
//   2. crypto_scalarmult_curve25519 — X25519 ECDH(共享密钥派生)
//   3. crypto_aead_aes256gcm_*      — DEK wrap + 明文 AEAD
//   4. crypto_kdf_hkdf_sha256_*     — wrap_key 派生(info = device_key_id)
//
// 不引 `crypto_box_seal`,因为我们走严格 ECIES 双层 envelope(§5.4)。
//
// libsodium .so 通过 Native.load("sodium", LibsodiumNative::class.java) 加载,
// JNA 在 Android 上从 jniLibs/{abi}/liblibsodium.so 找(详见 libs/libsodium-android.aar)。

package com.muse.feature.sync.crypto

import com.sun.jna.Library
import com.sun.jna.Pointer as CPointer

/**
 * JNA 直连 libsodium 原语(M4 必需子集)
 *
 * **重要**:本接口的方法名 + 参数顺序与 libsodium 头文件 `sodium.h` 一致,
 * Kotlin 调用时直接传 ByteArray,JNA 自动映射 `unsigned char *` + 长度。
 *
 * **ABI 限制**:libsodium 1.0.22 arm64-v8a + x86_64,已编译进 libsodium-android.aar。
 */
@Suppress("FunctionName", "unused", "LongParameterList")
interface LibsodiumNative : Library {

    companion object {
        /** Android 上 Native.load("sodium", ...) 等价于 System.loadLibrary("sodium") */
        const val SODIUM_LIBRARY_NAME = "sodium"

        // ─── 常量 ────────────────────────────────────────────

        /** crypto_aead_aes256gcm KEYBYTES(32) */
        const val AES256GCM_KEYBYTES = 32

        /** crypto_aead_aes256gcm NPUBBYTES(12,AES-GCM nonce) */
        const val AES256GCM_NPUBBYTES = 12

        /** crypto_aead_aes256gcm MACBYTES(16,auth tag) */
        const val AES256GCM_MACBYTES = 16

        /** crypto_scalarmult_curve25519 BYTES(32,共享密钥) */
        const val SCALAR_MULT_BYTES = 32

        /** X25519 公钥/私钥字节数 */
        const val X25519_PUBLICKEYBYTES = 32
        const val X25519_SECRETKEYBYTES = 32
    }

    // ─── randombytes_buf ────────────────────────────────────────

    /**
     * 填充 [buf] 长度为 [size] 的随机字节(cryptographically secure)。
     * libsodium 实现走 /dev/urandom 或同等熵源。
     */
    fun randombytes_buf(buf: ByteArray, size: Long)

    // ─── crypto_scalarmult_curve25519(X25519)────────────────────────

    /**
     * 计算 X25519 共享秘密 q = n * p(n=32B 私钥,p=32B 公钥)。
     * 失败返回 -1,成功返回 0。**注**:X25519 输出是 raw scalar,不做 KDF。
     */
    fun crypto_scalarmult_curve25519(q: ByteArray, n: ByteArray, p: ByteArray): Int

    // ─── crypto_aead_aes256gcm_* ────────────────────────────────

    /**
     * AES-256-GCM encrypt。
     *
     * libsodium 1.0.x 完整 C 签名:9 个参数(m4.5+ 修了之前缺 nsec 导致的 SEGV):
     *   c, *clen, m, mlen, ad, adlen, nsec(NULL), npub, k
     *
     * @param c       输出密文缓冲(长度 ≥ mlen + MACBYTES)
     * @param clenP   输出 [c] 实际写入字节数
     * @param m       明文
     * @param mlen    明文长度
     * @param ad      additional authenticated data(可空 → pass null + adlen=0)
     * @param adlen   AAD 长度
     * @param npub    12 字节 nonce
     * @param k       32 字节 key
     * @return        0 成功;-1 失败
     */
    fun crypto_aead_aes256gcm_encrypt(
        c: ByteArray, clenP: LongArray,
        m: ByteArray, mlen: Long,
        ad: ByteArray?, adlen: Long,
        nsec: ByteArray?,       // libsodium 保留参数(必须 null)
        npub: ByteArray, k: ByteArray,
    ): Int

    /**
     * AES-256-GCM decrypt。
     */
    fun crypto_aead_aes256gcm_decrypt(
        m: ByteArray, mlenP: LongArray,
        c: ByteArray, clen: Long,
        ad: ByteArray?, adlen: Long,
        nsec: ByteArray?,       // libsodium 保留参数(必须 null)
        npub: ByteArray, k: ByteArray,
    ): Int

    // ─── crypto_kdf_hkdf_sha256_* ────────────────────────────────

    /**
     * HKDF-SHA256 extract + expand(libsodium 1.0.18+ 合并 API)。
     *
     * @param prk     output derived key(长度 [outlen])
     * @param outlen  输出字节数
     * @param ikm     input keying material(可空 → pass empty + ikmlen=0)
     * @param ikmlen  ikm 长度
     * @param salt    extract salt(可空 → pass null + saltlen=0)
     * @param saltlen salt 长度
     * @param info    expand info(可空)
     * @param infolen info 长度
     * @return        0 成功;-1 失败
     */
    fun crypto_kdf_hkdf_sha256(
        prk: ByteArray, outlen: Long,
        ikm: ByteArray?, ikmlen: Long,
        salt: ByteArray?, saltlen: Long,
        info: ByteArray?, infolen: Long,
    ): Int

    // ─── Sodium 初始化 ────────────────────────────────────────

    /**
     * libsodium 全局初始化。Android 1.0.18+ 第一次 Native.load 时自动调用,
     * 但显式调用更安全(返回 -1 表示已初始化;返回 0 表示首次成功)。
     */
    fun sodium_init(): Int

    /** 抑制 unused CPointer 警告 */
    @Suppress("unused")
    fun unusedPtr(p: CPointer?) = Unit
}