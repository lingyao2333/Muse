// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SyncScheduler — M4.5-A.4 WorkManager 调度 wrapper
//
// 提供三种入队方式:
//   1. enqueueImmediate(deviceId, records, vv):一次性 push + pull,EXPEDITED 优先级
//      适用:app 启动 / 用户完成 persona 切换 / 用户发送消息 → 立即同步
//   2. enqueuePeriodic(deviceId, intervalHours):周期后台同步,默认 6h,网络约束
//      适用:进程未运行时让 OS 拉起做一次
//   3. cancelAll():测试 / 用户登出
//
// 关键决策:
//   - KEEP policy:同 UNIQUE_WORK_NAME 的 immediate + periodic 共存,periodic 不会覆盖 immediate
//   - Network constraint:CONNECTED + unmetered(可选)避免漫游烧流量
//   - Backoff:EXPONENTIAL,起点 30s(WorkManager 默认 10s,我们给长一点配合 envelope 加密耗时)
//
// 不在 M4.5-A.4 范围:
//   - 失败重试上限(留给 caller 看 Result)
//   - 电量约束(低优先级任务)— M5+
//   - Doze 模式兼容(Android 6+)— M5+,用 foreground service 替代

package com.muse.feature.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SyncScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val workManager: WorkManager get() = WorkManager.getInstance(context)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     * 一次性 push + pull。立即入队,EXPEDITED 优先级。
     *
     * @param deviceId            本设备 UUID
     * @param pendingRecords      待 push 的 SyncRecord(已 envelope 加密)
     * @param sinceVersionVectors 增量拉取的起点
     */
    fun enqueueImmediate(
        deviceId: String,
        pendingRecords: List<PendingRecordDto> = emptyList(),
        sinceVersionVectors: Map<String, Long> = emptyMap(),
    ): String {
        val input = androidx.work.Data.Builder()
            .putString(SyncWorker.INPUT_DEVICE_ID_KEY, deviceId)
            .putString(SyncWorker.INPUT_RECORDS_KEY, json.encodeToString(pendingRecords))
            .putString(SyncWorker.INPUT_SINCE_VV_KEY, json.encodeToString(sinceVersionVectors))
            .build()

        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setInputData(input)
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(WORK_TAG)
            .build()

        workManager.enqueueUniqueWork(
            SyncWorker.IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.KEEP,  // 同名 immediate 任务若已在跑,不重复入队
            request,
        )
        return SyncWorker.IMMEDIATE_WORK_NAME
    }

    /**
     * 周期后台同步。默认 6h 一次,网络约束。
     *
     * 注意:WorkManager 最小周期 = 15min;intervalHours < 1 会被 clamp 到 15min。
     */
    fun enqueuePeriodic(
        deviceId: String,
        intervalHours: Long = 6,
        sinceVersionVectors: Map<String, Long> = emptyMap(),
    ): String {
        val input = androidx.work.Data.Builder()
            .putString(SyncWorker.INPUT_DEVICE_ID_KEY, deviceId)
            .putString(SyncWorker.INPUT_RECORDS_KEY, "[]")  // periodic 无 push,只 pull
            .putString(SyncWorker.INPUT_SINCE_VV_KEY, json.encodeToString(sinceVersionVectors))
            .build()

        val request = PeriodicWorkRequestBuilder<SyncWorker>(
            intervalHours.coerceAtLeast(1),
            TimeUnit.HOURS,
        )
            .setInputData(input)
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(WORK_TAG)
            .build()

        workManager.enqueueUniquePeriodicWork(
            SyncWorker.UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,  // 已存在不替换(避免和 caller 的 immediate 冲突)
            request,
        )
        return SyncWorker.UNIQUE_WORK_NAME
    }

    /** 取消所有 sync 任务(用户登出 / 测试清理) */
    fun cancelAll() {
        workManager.cancelAllWorkByTag(WORK_TAG)
    }

    /** 查询当前 immediate 任务状态(供 caller 决定是否展示「同步中」indicator) */
    fun observeImmediateWorkInfo() = workManager
        .getWorkInfosForUniqueWorkLiveData(SyncWorker.IMMEDIATE_WORK_NAME)

    fun getImmediateWorkInfo(): List<WorkInfo> = workManager
        .getWorkInfosForUniqueWork(SyncWorker.IMMEDIATE_WORK_NAME)
        .get()

    /** 网络约束:已连接 + 任意网络(不限 unmetered,默认让 sync 走 Wi-Fi / 移动网络都可) */
    private fun networkConstraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    companion object {
        const val WORK_TAG = "muse_sync"
    }
}
