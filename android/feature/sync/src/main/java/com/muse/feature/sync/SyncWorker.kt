// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SyncWorker — M4.5-A.4 WorkManager 后台 sync 任务
//
// 设计目标:
//   - 把 push + pull 合并成一次后台任务(原子单元,失败整体重试)
//   - 输入数据(INPUT_RECORDS_KEY):待 push 的 SyncRecord 列表(由 caller 序列化)
//   - 输入数据(INPUT_DEVICE_ID_KEY):本设备 UUID
//   - 输出:Result.success() / Result.retry() / Result.failure()
//
// 限制(M5+ 范围):
//   - 输入 records 序列化方案:用 JSON 字符串(避免 Worker Data 限制 + 字节数组转换)
//   - 后续可换成 Room @Entity 直传(避免序列化往返)
//
// 不在 M4.5-A.4 范围:
//   - 双向事务(本地写 + push 成功才算 commit)— M4.5+ 后续
//   - 冲突解决策略(last-write-wins 已经 server 端处理)

package com.muse.feature.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import com.muse.protocol.SyncRecord
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val arbiter: SyncArbiter,
    private val pullReceiver: SyncPullReceiver,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val deviceId = inputData.getString(INPUT_DEVICE_ID_KEY)
            ?: return Result.failure(errorData("missing $INPUT_DEVICE_ID_KEY"))
        val recordsJson = inputData.getString(INPUT_RECORDS_KEY)
            ?: return Result.failure(errorData("missing $INPUT_RECORDS_KEY"))
        val sinceVersionVectors = inputData.getString(INPUT_SINCE_VV_KEY)
            ?.let { Json.decodeFromString<Map<String, Long>>(it) }
            ?: emptyMap()

        // 1) Push 本地待同步 records(若有)
        val pending: List<PendingRecordDto> = runCatching {
            Json.decodeFromString<List<PendingRecordDto>>(recordsJson)
        }.getOrDefault(emptyList())

        if (pending.isNotEmpty()) {
            val syncRecords = pending.map { it.toSyncRecord() }
            val deferred = arbiter.schedule(syncRecords, deviceId)
            val pushResult = try {
                deferred.await()
            } catch (e: Throwable) {
                return Result.retry()
            }
            if (pushResult is SyncArbitrationResult.Failure) {
                return Result.retry()
            }
        }

        // 2) Pull 远端增量
        val pullOutcome = try {
            pullReceiver.pull(deviceId, sinceVersionVectors, limit = 100)
        } catch (e: Throwable) {
            return Result.retry()
        }

        // 3) 输出 data:next version vectors + records(由 caller 落库)
        val output = Data.Builder()
            .putString(OUTPUT_NEXT_VV_KEY, Json.encodeToString(pullOutcome.nextVersionVectors))
            .putString(OUTPUT_RECORDS_KEY, Json.encodeToString(pullOutcome.records.map { it.toDto() }))
            .putBoolean(OUTPUT_HAS_MORE_KEY, pullOutcome.hasMore)
            .build()
        return Result.success(output)
    }

    companion object {
        const val INPUT_DEVICE_ID_KEY = "device_id"
        const val INPUT_RECORDS_KEY = "records_json"
        const val INPUT_SINCE_VV_KEY = "since_vv_json"
        const val OUTPUT_NEXT_VV_KEY = "next_vv_json"
        const val OUTPUT_RECORDS_KEY = "pulled_records_json"
        const val OUTPUT_HAS_MORE_KEY = "has_more"
        const val UNIQUE_WORK_NAME = "muse_sync_periodic"
        const val IMMEDIATE_WORK_NAME = "muse_sync_immediate"

        fun errorData(msg: String): Data = Data.Builder().putString("error", msg).build()
    }
}

/**
 * 简化的 SyncRecord 序列化 DTO(避免传递 ByteArray payload 经 Data 转换)
 *
 * 注:payload 必须是 envelope 加密后的字节数组;这里用 base64 字符串传递。
 */
@Serializable
data class PendingRecordDto(
    val collection: String,
    val key: String,
    /** base64(envelope JSON bytes) */
    val payloadB64: String,
    val version: Long,
    val deleted: Boolean,
    val createdAt: Long,
    val deviceId: String? = null,
) {
    fun toSyncRecord(): SyncRecord = SyncRecord(
        collection = collection,
        key = key,
        payload = java.util.Base64.getDecoder().decode(payloadB64),
        version = version,
        deleted = deleted,
        createdAt = createdAt,
        deviceId = deviceId,
    )
}

/**
 * pull 返回的记录落库 DTO
 */
@Serializable
data class PulledRecordDto(
    val collection: String,
    val key: String,
    /** 明文 payload bytes(已 envelope decrypt) */
    val payloadB64: String,
    val version: Long,
    val deleted: Boolean,
    val createdAt: Long,
    val senderDeviceId: String,
)

private fun SyncPullReceiver.PulledRecord.toDto(): PulledRecordDto = PulledRecordDto(
    collection = collection,
    key = key,
    payloadB64 = java.util.Base64.getEncoder().encodeToString(payload),
    version = version,
    deleted = deleted,
    createdAt = createdAt,
    senderDeviceId = senderDeviceId,
)
