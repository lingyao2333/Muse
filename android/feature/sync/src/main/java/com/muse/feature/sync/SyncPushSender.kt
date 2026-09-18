// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SyncPushSender — 上行 envelope push 客户端
//
// 流程(严格按 §5.4):
//   1. GET /api/v1/auth/devices → 拿本 user 所有 device 的 X25519 公钥
//   2. 对每条 SyncRecord:
//        DEK = random(32B)
//        对每个 remote device:
//          shared = X25519.ECDH(my_priv, remote_pub)
//          wrap_key = HKDF(shared, info=remote_device_id)
//          wrap_nonce = random(12B)
//          wrapped = AES-256-GCM(wrap_key, wrap_nonce, DEK)
//          encrypted_deks[remote_device_id] = base64(wrap_nonce || wrapped)
//        ct_nonce = random(12B)
//        ciphertext = AES-256-GCM(DEK, ct_nonce, plaintext, aad=collection|key)
//        envelope = EncryptedPayload(...)
//        record.payload = UTF-8 bytes of JSON(envelope)
//   3. POST /api/v1/sync/push { device_id, records: [enveloped records] }
//   4. 处理 SyncPushResponse:accepted/rejected 反馈给 caller
//
// 注:本地 device 也在 recipients 里(包括自己)— 跨设备同步才有效;push 给自己
// 主要用于「本地先 push 到云,从另一台 pull 回本机」 的单向流;实战中本机拉不到自己
// 的记录(versionVector 已 +1)。

package com.muse.feature.sync

import com.muse.feature.sync.api.MuseCloudSyncApi
import com.muse.feature.sync.api.SyncPushRequestDto
import com.muse.feature.sync.api.SyncPushResponseDto
import com.muse.feature.sync.api.SyncRecordDto
import com.muse.feature.sync.crypto.EnvelopeEncryptor
import com.muse.feature.sync.crypto.EnvelopeEncryptor.Recipient
import com.muse.feature.sync.keystore.SyncKeyPairStore
import com.muse.protocol.SyncRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
// import removed

@Singleton
class SyncPushSender @Inject constructor(
    private val api: MuseCloudSyncApi,
    private val keyStore: SyncKeyPairStore,
    private val envelope: EnvelopeEncryptor,
) {

    /**
     * Push 一批 SyncRecord 到 muse-cloud(envelope 化)。
     *
     * @param records          本地待推送的 SyncRecord(明文 payload)
     * @param sourceDeviceId   本设备 UUID(claims.DeviceID)
     * @return SyncPushResponseDto(accepted/rejected 由 server 决策)
     */
    suspend fun push(records: List<SyncRecord>, sourceDeviceId: String): SyncPushResponseDto =
        withContext(Dispatchers.IO) {
            check(records.isNotEmpty()) { "records must not be empty" }

            // Step 1: 拉所有 device + 它们的 X25519 公钥
            val devices = api.listDevices()
            val recipients = devices
                .filter { it.public_key_x25519.isNotBlank() }
                // server 用 base64.StdEncoding 存公钥(auth/device.go)
                .map { Recipient(it.id, Base64.getDecoder().decode(it.public_key_x25519)) }
            check(recipients.isNotEmpty()) {
                "no devices with public_key_x25519 found; ensure SyncKeyRegistry ran after login"
            }

            // Step 2: per-record envelope
            val mySk = keyStore.secretKey()
            val dtoRecords = records.map { rec ->
                val plaintext = rec.payload  // 服务端零知识:本地 SQLite 已 AES-256-GCM 加密的密文
                val aad = "${rec.collection}|${rec.key}"
                val envelopeBytes = envelope.encrypt(
                    mySecretKey = mySk,
                    recipients = recipients,
                    plaintext = plaintext,
                    aad = aad,
                )
                SyncRecordDto(
                    id = null,
                    collection = rec.collection,
                    device_id = sourceDeviceId,
                    version = rec.version,
                    payload = Base64.getEncoder().encodeToString(envelopeBytes),
                    deleted = rec.deleted,
                    created_at = Instant.ofEpochMilli(rec.createdAt).toString(),
                )
            }

            // Step 3: 上传
            val resp = api.push(SyncPushRequestDto(device_id = sourceDeviceId, records = dtoRecords))
            resp
        }
}