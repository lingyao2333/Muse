// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// EnvelopeEncryptor — M4 §5.4 信封加密实现
//
// 严格按 MuseCloud/docs/INTEGRATION_MUSE.md §5.4 + v1.1/v1.2 修正:
//
//   v1.1 修正:
//     原:device_key_id: <uuid>  +  encrypted_dek: <b64>
//     现:encrypted_deks: { <device_uuid>: <b64>, ... }  (Map,一对多设备)
//
//   v1.2 修正:
//     原:nonce: <b64 12B>   (单 nonce 不能同时给 wrap 和 ct 用)
//     现:wrap_nonce: <b64 12B>  +  ct_nonce: <b64 12B>
//
// 算法步骤:
//   1. 随机 32B DEK
//   2. 对每个 recipient device:
//        shared = X25519.ECDH(my_priv, recipient_pub)
//        wrap_key = HKDF-SHA256(shared, info=recipient_device_id, L=32)
//        wrap_nonce_per_device = random(12B) — 每设备独立,防 replay
//        encrypted_deks[device_id] = AES-256-GCM(wrap_key, wrap_nonce, plaintext=DEK)
//   3. ct_nonce = random(12B)
//   4. ciphertext = AES-256-GCM(DEK, ct_nonce, plaintext=plaintext, aad=collection|key)
//   5. envelope = EncryptedPayload(v=1, encrypted_deks, wrap_nonce, ct_nonce, ciphertext, aad)
//   6. payload = UTF-8 bytes of JSON(envelope)
//
// 解密步骤(对端 / 本端):
//   1. envelope = JSON.decode(payload)
//   2. 找 envelope.encrypted_deks[sender_device_id] → 自己的 wrapped DEK
//   3. shared = X25519.ECDH(my_priv, sender_pub)
//   4. wrap_key = HKDF-SHA256(shared, info=sender_device_id)
//   5. DEK = AES-256-GCM-Decrypt(wrap_key, wrap_nonce, encrypted_deks[sender_device_id])
//   6. plaintext = AES-256-GCM-Decrypt(DEK, ct_nonce, ciphertext, aad)
//   7. 校验 plaintext 非空、aad 与 record 匹配

package com.muse.feature.sync.crypto

import com.muse.feature.sync.crypto.LibsodiumNative.Companion.X25519_PUBLICKEYBYTES
import com.muse.feature.sync.crypto.LibsodiumNative.Companion.X25519_SECRETKEYBYTES
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** envelope JSON 字段(§5.4 + v1.1 + v1.2 修正) */
@Serializable
data class EncryptedPayload(
    /** envelope format version(M4 = 1) */
    val v: Int = 1,
    /** 每个接收设备的 wrap 后 DEK(key = device UUID,value = base64(wrap_nonce(12B) || ciphertext_with_mac)) */
    val encrypted_deks: Map<String, String>,
    /** plaintext AEAD 用的 12B nonce base64(v1.2 修正) */
    val ct_nonce: String,
    /** base64(AES-256-GCM(plaintext) with DEK) */
    val ciphertext: String,
    /** additional authenticated data(§5.4 = "collection|key") */
    val aad: String,
)

class EnvelopeEncryptor @javax.inject.Inject constructor() {

    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    /**
     * §5.4 加密步骤:生成 envelope。
     *
     * @param mySecretKey         本设备的 X25519 私钥(32B)
     * @param recipients          对端设备列表(id + 32B X25519 公钥)
     * @param plaintext           要加密的明文
     * @param aad                 绑定的 additional authenticated data("collection|key")
     * @return 序列化后的 payload,可直接塞进 SyncRecord.payload
     */
    fun encrypt(
        mySecretKey: X25519SecretKey,
        recipients: List<Recipient>,
        plaintext: ByteArray,
        aad: String,
    ): ByteArray {
        require(recipients.isNotEmpty()) { "recipients list must not be empty" }
        require(aad.isNotBlank()) { "aad must not be blank" }

        // Step 1: 随机 DEK
        val dek = AesGcm.randomKey()

        // Step 2: 对每个 recipient 包裹 DEK
        val encryptedDeks = LinkedHashMap<String, String>()
        for (r in recipients) {
            require(r.publicKey.size == X25519_PUBLICKEYBYTES) {
                "recipient ${r.deviceId} pubkey must be 32B, got ${r.publicKey.size}"
            }
            val shared = X25519.sharedSecret(mySecretKey, r.publicKey)
            val wrapKey = Hkdf.derive(
                ikm = shared,
                salt = null,
                info = r.deviceId.toByteArray(Charsets.UTF_8),
            )
            val wrapNonce = AesGcm.randomNonce()
            val wrapped = AesGcm.encrypt(
                key = wrapKey,
                nonce = wrapNonce,
                plaintext = dek,
                aad = null,  // §5.4 wrap 不绑 AAD(简化,ct 用 aad 即可)
            )
            // 与 wrap_nonce 拼接:w = wrap_nonce(12B) || ciphertext_with_mac(32+16)
            val combined = wrapNonce + wrapped
            encryptedDeks[r.deviceId] = Base64Url.encode(combined)
        }

        // Step 3 + 4: ct_nonce + AES-GCM(plaintext) with DEK + aad
        val ctNonce = AesGcm.randomNonce()
        val ciphertext = AesGcm.encrypt(
            key = dek,
            nonce = ctNonce,
            plaintext = plaintext,
            aad = aad.toByteArray(Charsets.UTF_8),
        )

        // Step 5: 组装 envelope
        val envelope = EncryptedPayload(
            encrypted_deks = encryptedDeks,
            ct_nonce = Base64Url.encode(ctNonce),
            ciphertext = Base64Url.encode(ciphertext),
            aad = aad,
        )

        // Step 6: 序列化为 UTF-8 字节
        return json.encodeToString(EncryptedPayload.serializer(), envelope).toByteArray(Charsets.UTF_8)
    }

    /**
     * §5.4 解密步骤:从 envelope 拿回 plaintext。
     *
     * @param mySecretKey         本设备的 X25519 私钥(32B)
     * @param myDeviceId          本设备 UUID(envelope.encrypted_deks 的 key)
     * @param senderPublicKey     发送方公钥(32B)— 来自 metadata
     * @param payload             SyncRecord.payload 字节数组(JSON UTF-8)
     * @param expectedAad         期望的 AAD("collection|key")
     * @return 明文
     */
    fun decrypt(
        mySecretKey: X25519SecretKey,
        myDeviceId: String,
        senderPublicKey: X25519PublicKey,
        payload: ByteArray,
        expectedAad: String,
    ): ByteArray {
        require(mySecretKey.size == X25519_SECRETKEYBYTES) { "my priv must be 32B" }
        require(senderPublicKey.size == X25519_PUBLICKEYBYTES) { "sender pub must be 32B" }

        val envelope = json.decodeFromString(
            EncryptedPayload.serializer(),
            String(payload, Charsets.UTF_8),
        )
        require(envelope.aad == expectedAad) {
            "AAD mismatch: got '${envelope.aad}' want '$expectedAad'"
        }

        // 找本设备 wrap 的 DEK
        val wrappedB64 = envelope.encrypted_deks[myDeviceId]
            ?: throw IllegalArgumentException("no envelope entry for device $myDeviceId")

        // shared = ECDH(my_priv, sender_pub)
        val shared = X25519.sharedSecret(mySecretKey, senderPublicKey)

        // wrap_key = HKDF(shared, info=my_device_id)
        val wrapKey = Hkdf.derive(
            ikm = shared,
            salt = null,
            info = myDeviceId.toByteArray(Charsets.UTF_8),
        )

        // unwrap DEK
        val combined = Base64Url.decode(wrappedB64)
        require(combined.size >= LibsodiumNative.AES256GCM_NPUBBYTES + LibsodiumNative.AES256GCM_MACBYTES) {
            "wrapped DEK too short: ${combined.size}"
        }
        val wrapNonce = combined.copyOfRange(0, LibsodiumNative.AES256GCM_NPUBBYTES)
        val wrapped = combined.copyOfRange(LibsodiumNative.AES256GCM_NPUBBYTES, combined.size)
        val dek = AesGcm.decrypt(wrapKey, wrapNonce, wrapped, aad = null)

        // decrypt plaintext
        val ctNonce = Base64Url.decode(envelope.ct_nonce)
        val ciphertext = Base64Url.decode(envelope.ciphertext)
        return AesGcm.decrypt(
            key = dek,
            nonce = ctNonce,
            ciphertext = ciphertext,
            aad = expectedAad.toByteArray(Charsets.UTF_8),
        )
    }

    /** Recipient 输入:每个 device 一份 */
    data class Recipient(val deviceId: String, val publicKey: X25519PublicKey)
}

/**
 * Base64 URL-safe 编码(无 padding)— §5.4 wire 规范用 base64(impl 用 URL-safe 防止
 * 在 JSON 字符串里需要 escape /+/=)。
 */
internal object Base64Url {
    fun encode(data: ByteArray): String = java.util.Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(data)

    fun decode(s: String): ByteArray = java.util.Base64.getUrlDecoder().decode(s)
}