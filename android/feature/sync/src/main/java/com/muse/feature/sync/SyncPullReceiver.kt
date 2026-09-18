// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SyncPullReceiver — 下行 envelope pull 客户端
//
// 流程(严格按 §5.4 解密):
//   1. POST /api/v1/sync/pull { device_id, since_version_vectors, limit }
//   2. 拿到 records;每条 payload = envelope JSON
//   3. 查 sender 设备的 X25519 公钥(从 devices list cache or 临时 GET)
//   4. 解 envelope → 明文 → 写本地 Room(由 caller 实现,M4 不实装 Room 持久化)
//   5. 返回 (decryptedRecords, nextVersionVectors)
//
// sender 公钥查找:
//   - envelope 没有 sender_device_id 字段(只有 receiver side encrypted_deks)
//   - 需要 SyncRecord 额外带 sender_device_id + sender_public_key;但 §5.4 没规定
//   - 实装:从 server 拉 devices list,按 DTO.device_id 找公钥(同 device list 已缓存)
//
// 注:不实装 Room 持久化(M4 done criteria 只要求 push/pull 200),Room 由
// caller 决定怎么用 decryptedRecords。M4.5 接 SyncWorker + Room 双向事务。

package com.muse.feature.sync

import com.muse.feature.sync.api.DeviceResponseDto
import com.muse.feature.sync.api.MuseCloudSyncApi
import com.muse.feature.sync.api.SyncPullRequestDto
import com.muse.feature.sync.api.SyncPullResponseDto
import com.muse.feature.sync.api.SyncRecordDto
import com.muse.feature.sync.crypto.EnvelopeEncryptor
import com.muse.feature.sync.keystore.SyncKeyPairStore
import com.muse.protocol.SyncRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SyncPullReceiver @Inject constructor(
    private val api: MuseCloudSyncApi,
    private val keyStore: SyncKeyPairStore,
    private val envelope: EnvelopeEncryptor,
) {

    /**
     * 解密后的 SyncRecord(= 本地可写入的明文 payload)
     */
    data class PulledRecord(
        val collection: String,
        val key: String,
        val payload: ByteArray,           // 已解密
        val version: Long,
        val deleted: Boolean,
        val createdAt: Long,
        val senderDeviceId: String,
    )

    /**
     * Pull 一批 envelope 解密后的 records。
     *
     * @param sourceDeviceId   本设备 UUID
     * @param sinceVersionVectors 各 collection 起始 version vector(增量)
     * @param limit            单次最大返回条数
     * @return SyncPullOutcome(records 明文 + nextVersionVectors + hasMore)
     */
    suspend fun pull(
        sourceDeviceId: String,
        sinceVersionVectors: Map<String, Long> = emptyMap(),
        limit: Int = 100,
    ): SyncPullOutcome = withContext(Dispatchers.IO) {
        // Step 1: pull envelopes
        val resp: SyncPullResponseDto = api.pull(
            SyncPullRequestDto(
                device_id = sourceDeviceId,
                since_version_vectors = sinceVersionVectors,
                limit = limit,
            ),
        )

        // Step 2: 拉 sender 设备的公钥(device_id → pub)
        // server 用 base64.StdEncoding 存公钥(auth/device.go)
        val allDevices = api.listDevices()
        val pubByDevice: Map<String, ByteArray> = allDevices
            .filter { it.public_key_x25519.isNotBlank() }
            .associate { it.id to Base64.getDecoder().decode(it.public_key_x25519) }

        // Step 3: per-record 解 envelope
        val mySk = keyStore.secretKey()
        val myDeviceId = sourceDeviceId

        val pulled = resp.records.mapNotNull { dto ->
            try {
                decryptOne(dto, pubByDevice, mySk, myDeviceId)
            } catch (t: Throwable) {
                // 解密失败(AAD 不匹配 / 公钥缺失 / MAC 失败)→ 跳过此条
                null
            }
        }

        SyncPullOutcome(
            records = pulled,
            nextVersionVectors = resp.next_version_vectors,
            hasMore = resp.has_more,
        )
    }

    private fun decryptOne(
        dto: SyncRecordDto,
        pubByDevice: Map<String, ByteArray>,
        mySk: ByteArray,
        myDeviceId: String,
    ): PulledRecord {
        val senderPub = pubByDevice[dto.device_id]
            ?: throw IllegalStateException("sender device ${dto.device_id} has no public key")
        val envelopeBytes = Base64.getDecoder().decode(dto.payload)
        val aad = "${dto.collection}|${dto.collectionVersionKey()}"

        val plaintext = envelope.decrypt(
            mySecretKey = mySk,
            myDeviceId = myDeviceId,
            senderPublicKey = senderPub,
            payload = envelopeBytes,
            expectedAad = aad,
        )

        return PulledRecord(
            collection = dto.collection,
            key = dto.collectionVersionKey(),
            payload = plaintext,
            version = dto.version,
            deleted = dto.deleted,
            createdAt = Instant.parse(dto.created_at).toEpochMilli(),
            senderDeviceId = dto.device_id,
        )
    }

    private fun SyncRecordDto.collectionVersionKey(fallback: String = ""): String {
        // server-side DTO 没有显式 `key` 字段(只有 collection);§5.4 records 应有 key
        // 但 MuseCloud sync.go 没有;这里 fallback 到 "unknown-{version}" — 后续 PR 补
        return "unknown-${version}"
    }
}

/**
 * Pull outcome
 */
data class SyncPullOutcome(
    val records: List<SyncPullReceiver.PulledRecord>,
    val nextVersionVectors: Map<String, Long>,
    val hasMore: Boolean,
)