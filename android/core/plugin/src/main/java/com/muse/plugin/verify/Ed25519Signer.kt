// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Ed25519Signer — 本地自签名工具(Sprint 27.2)
//
// 用于本地 RSI 训练产出签名:
//   - Muse 启动时生成 keypair
//   - 私钥 SecureStore 加密存储(不跨设备同步)
//   - 公钥 pinned 在 SDK 端 config
//
// 使用 JDK 15+ EdEC provider(无需引入额外依赖)

package com.muse.plugin.verify

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.EdECPoint
import java.security.spec.EdECPrivateKeySpec
import java.security.spec.EdECPublicKeySpec
import java.security.spec.NamedParameterSpec
import java.util.Base64

/**
 * Ed25519 签名器(本地自签)
 *
 * 使用 JDK 15+ EdEC provider:
 *   - 算法名:"Ed25519"
 *   - Signature.getInstance("Ed25519")
 *
 * 签名目标:32 bytes raw(通常是 sha256 的 raw bytes,不是 hex 字符串)
 */
object Ed25519Signer {

    private const val ALGORITHM = "Ed25519"

    /**
     * 判断 key algorithm 是否为 Ed25519
     *
     * JDK 15+ EdEC 实现的 key 可能返回:
     *   - "Ed25519"(直接 Ed25519 spec)
     *   - "EdDSA"(更通用的算法名,具体由 NamedParameterSpec 决定)
     */
    private fun isEd25519(algorithm: String): Boolean =
        algorithm == ALGORITHM || algorithm == "EdDSA"

    /**
     * 生成新的 Ed25519 keypair
     *
     * @return KeyPair(publicKey 用于验证,privateKey 用于签名)
     */
    fun generateKeyPair(): KeyPair {
        val kpg = KeyPairGenerator.getInstance(ALGORITHM)
        return kpg.generateKeyPair()
    }

    /**
     * 对 raw bytes 签名(签名目标是 32 bytes)
     *
     * @param data 待签名数据(典型:sha256 输出的 32 bytes raw)
     * @param privateKey Ed25519 私钥
     * @return 64 bytes signature
     */
    fun sign(data: ByteArray, privateKey: java.security.PrivateKey): ByteArray {
        require(isEd25519(privateKey.algorithm)) {
            "expected Ed25519 key, got ${privateKey.algorithm}"
        }
        val signer = Signature.getInstance(ALGORITHM)
        signer.initSign(privateKey)
        signer.update(data)
        return signer.sign()
    }

    /**
     * 验签
     *
     * @param data 原始数据
     * @param signature 64 bytes signature
     * @param publicKey Ed25519 公钥
     * @return true 签名有效
     */
    fun verify(data: ByteArray, signature: ByteArray, publicKey: java.security.PublicKey): Boolean {
        require(isEd25519(publicKey.algorithm)) {
            "expected Ed25519 key, got ${publicKey.algorithm}"
        }
        return try {
            val verifier = Signature.getInstance(ALGORITHM)
            verifier.initVerify(publicKey)
            verifier.update(data)
            verifier.verify(signature)
        } catch (e: Exception) {
            false
        }
    }

    /**
     * 公钥 → hex(64 chars, lowercase)
     */
    fun publicKeyToHex(publicKey: java.security.PublicKey): String {
        require(isEd25519(publicKey.algorithm)) {
            "expected Ed25519 key, got ${publicKey.algorithm}"
        }
        // JDK 15+ EdEC PublicKey.encoded 返回 X.509 格式(包含 OID 前缀)
        // 提取最后 32 bytes 作为原始公钥
        val raw = publicKey.encoded
        val ed25519Raw = if (raw.size >= 32) raw.copyOfRange(raw.size - 32, raw.size) else raw
        return ed25519Raw.toHex()
    }

    /**
     * 私钥 → hex(64 chars, lowercase,纯 32 bytes seed)
     *
     * 注:JDK Ed25519 私钥 encoded 是 PKCS#8 格式(48 bytes),包含 16 bytes header + 32 bytes seed
     * 我们只取 seed 部分,这样 hex 长度固定 64 chars,跨 JDK/Go 兼容
     */
    fun privateKeyToHex(privateKey: java.security.PrivateKey): String {
        require(isEd25519(privateKey.algorithm)) {
            "expected Ed25519 key, got ${privateKey.algorithm}"
        }
        val encoded = privateKey.encoded
        // Ed25519 PKCS#8:48 bytes total,最后 32 bytes 是 seed
        require(encoded.size >= 32) { "unexpected private key length: ${encoded.size}" }
        val seed = encoded.copyOfRange(encoded.size - 32, encoded.size)
        return seed.toHex()
    }

    /**
     * hex → 公钥
     *
     * 从 raw 32 bytes 重建 Java PublicKey(用标准 X.509 DER 前缀包装)
     *
     * X.509 SubjectPublicKeyInfo for Ed25519:
     *   30 2a                              ; SEQUENCE (length 42)
     //     30 05                            ;   SEQUENCE AlgorithmIdentifier (length 5)
     //       06 03 2b 65 70                 ;     OID 1.3.101.112
     //     03 21                            ;   BIT STRING (length 33)
     //       00                             ;     unused bits
     //       <32 bytes raw public key>
     */
    fun publicKeyFromHex(hex: String): java.security.PublicKey {
        val raw = hex.fromHex()
        require(raw.size == 32) { "Ed25519 public key must be 32 bytes, got ${raw.size}" }
        val x509Prefix = byteArrayOf(
            0x30.toByte(), 0x2a.toByte(),
            0x30.toByte(), 0x05.toByte(),
            0x06.toByte(), 0x03.toByte(), 0x2b.toByte(), 0x65.toByte(), 0x70.toByte(),
            0x03.toByte(), 0x21.toByte(),
            0x00.toByte()
        )
        val x509Bytes = x509Prefix + raw
        val kf = java.security.KeyFactory.getInstance(ALGORITHM)
        return kf.generatePublic(java.security.spec.X509EncodedKeySpec(x509Bytes))
    }

    /**
     * hex → 私钥
     */
    fun privateKeyFromHex(hex: String): java.security.PrivateKey {
        val raw = hex.fromHex()
        require(raw.size == 32) { "Ed25519 private key seed must be 32 bytes, got ${raw.size}" }
        val kf = java.security.KeyFactory.getInstance(ALGORITHM)
        // Ed25519:EdECPrivateKeySpec(NamedParameterSpec, byte[] seed)
        val spec = EdECPrivateKeySpec(NamedParameterSpec.ED25519, raw)
        return kf.generatePrivate(spec)
    }

    /**
     * Base64 URL-safe 编码(用于 SecureStore 存储)
     */
    fun encodeBase64(data: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(data)

    /**
     * Base64 URL-safe 解码
     */
    fun decodeBase64(encoded: String): ByteArray =
        Base64.getUrlDecoder().decode(encoded)
}

/** ByteArray.toHex() */
fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

/** String.fromHex() */
fun String.fromHex(): ByteArray {
    require(length % 2 == 0) { "hex string length must be even" }
    return ByteArray(length / 2) { i ->
        Integer.parseInt(substring(i * 2, i * 2 + 2), 16).toByte()
    }
}
