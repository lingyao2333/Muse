// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemorySyncProducer — 记忆 4.1:MEMORY_BACKUP 同步 producer
//
// 把本地可同步记忆组装成 SyncRecord(后续由 SyncPushSender envelope 加密上行):
//   - 受 CloudConfig.shouldSend(DataType.MEMORY_BACKUP) 门控(通过 MemoryBackupConsent 注入)
//   - 只读取 MemoryRepository.listForSync():PRIVATE / TAINTED 强制排除(双层防御)
//   - payload = MemoryItem JSON(明文),由 SyncPushSender 用 X25519 信封 E2E 加密,服务端零知识
//   - collection = "memory_items",key = "<personaId>|<memoryKey>"

package com.muse.feature.sync

import com.muse.memory.repo.MemoryRepository
import com.muse.protocol.MemoryItem
import com.muse.protocol.SyncRecord
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

/** 记忆备份同意门控(由 CloudSyncController 的 MEMORY_BACKUP consent 实现) */
fun interface MemoryBackupConsent {
    fun isAllowed(): Boolean
}

@Singleton
class MemorySyncProducer @Inject constructor(
    private val memoryRepository: MemoryRepository,
    private val consent: MemoryBackupConsent,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     * 生成待推送的记忆 SyncRecord。
     * 未开启 MEMORY_BACKUP 同意 → 空列表(不读库、不外发)。
     */
    suspend fun produce(deviceId: String, limit: Int = 200): List<SyncRecord> {
        if (!consent.isAllowed()) return emptyList()
        val items = memoryRepository.listForSync(limit)
            .filter { !it.personaId.equals(MemoryRepository.PRIVATE_PERSONA_ID, ignoreCase = true) }
        return items.map { item ->
            SyncRecord(
                collection = COLLECTION,
                key = "${item.personaId}|${item.key}",
                payload = json.encodeToString(MemoryItem.serializer(), item).toByteArray(Charsets.UTF_8),
                version = item.transactionTime,
                deleted = false,
                createdAt = item.transactionTime,
                deviceId = deviceId,
            )
        }
    }

    /** 生成可直接交给 SyncScheduler.enqueueImmediate 的 DTO 列表 */
    suspend fun producePending(deviceId: String, limit: Int = 200): List<PendingRecordDto> =
        produce(deviceId, limit).map { rec ->
            PendingRecordDto(
                collection = rec.collection,
                key = rec.key,
                payloadB64 = Base64.getEncoder().encodeToString(rec.payload),
                version = rec.version,
                deleted = rec.deleted,
                createdAt = rec.createdAt,
                deviceId = rec.deviceId,
            )
        }

    companion object {
        const val COLLECTION = "memory_items"
    }
}
