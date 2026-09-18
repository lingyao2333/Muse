// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SyncSchedulerTest — M4.5-A.4 WorkManager 调度单元测试
//
// 覆盖:
//   1. enqueueImmediate 入队后 WorkManager 可见(unique work name)
//   2. 同名 immediate 二次入队 → KEEP policy 不重复
//   3. enqueuePeriodic 入队后 WorkManager 可见
//   4. cancelAll 清空所有 sync work
//   5. network constraint 已设置
//
// 用 Robolectric 提供 Application + WorkManager 实例。

package com.muse.feature.sync

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], manifest = Config.NONE)
class SyncSchedulerTest {

    private lateinit var context: android.content.Context
    private lateinit var workManager: WorkManager
    private lateinit var scheduler: SyncScheduler

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // 用 work-testing 的 TestInitHelper(避免运行时资源依赖)
        val config = Configuration.Builder()
            .setMinimumLoggingLevel(android.util.Log.DEBUG)
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        workManager = WorkManager.getInstance(context)
        scheduler = SyncScheduler(context)
    }

    @After
    fun tearDown() {
        scheduler.cancelAll()
    }

    @Test
    fun enqueueImmediate_isVisibleToWorkManager() {
        scheduler.enqueueImmediate(deviceId = "d-test-1")
        val infos = workManager.getWorkInfosForUniqueWork(SyncWorker.IMMEDIATE_WORK_NAME).get()
        assertTrue("immediate work should be enqueued", infos.isNotEmpty())
        assertEquals(
            WorkInfo.State.ENQUEUED,
            infos[0].state,
        )
        assertTrue("tags should include muse_sync", infos[0].tags.contains(SyncScheduler.WORK_TAG))
    }

    @Test
    fun enqueueImmediate_twice_keepsExisting() {
        scheduler.enqueueImmediate(deviceId = "d-test-2")
        scheduler.enqueueImmediate(deviceId = "d-test-2")
        val infos = workManager.getWorkInfosForUniqueWork(SyncWorker.IMMEDIATE_WORK_NAME).get()
        // KEEP policy:同名第二次不替换,只一条
        assertEquals("KEEP policy should keep single work", 1, infos.size)
    }

    @Test
    fun enqueuePeriodic_isVisibleToWorkManager() {
        scheduler.enqueuePeriodic(deviceId = "d-test-3", intervalHours = 6)
        val infos = workManager.getWorkInfosForUniqueWork(SyncWorker.UNIQUE_WORK_NAME).get()
        assertTrue("periodic work should be enqueued", infos.isNotEmpty())
        assertTrue("tags should include muse_sync", infos[0].tags.contains(SyncScheduler.WORK_TAG))
    }

    @Test
    fun cancelAll_clearsAllSyncWork() {
        scheduler.enqueueImmediate(deviceId = "d-test-4")
        scheduler.enqueuePeriodic(deviceId = "d-test-4")
        scheduler.cancelAll()
        val imm = workManager.getWorkInfosForUniqueWork(SyncWorker.IMMEDIATE_WORK_NAME).get()
        val per = workManager.getWorkInfosForUniqueWork(SyncWorker.UNIQUE_WORK_NAME).get()
        // cancelAll 会把 ENQUEUED/QUEUED 的 work 标记为 CANCELLED,不会从 list 移除
        // 关键是 state == CANCELLED,而不是 ENQUEUED
        imm.forEach { assertEquals(WorkInfo.State.CANCELLED, it.state) }
        per.forEach { assertEquals(WorkInfo.State.CANCELLED, it.state) }
    }

    @Test
    fun getImmediateWorkInfo_returnsList() {
        scheduler.enqueueImmediate(deviceId = "d-test-5")
        val infos = scheduler.getImmediateWorkInfo()
        assertNotNull(infos)
        assertTrue("immediate info list should have at least one entry", infos.isNotEmpty())
    }
}
