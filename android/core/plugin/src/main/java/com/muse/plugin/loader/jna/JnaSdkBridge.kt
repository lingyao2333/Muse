// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// JnaSdkBridge — 现有 JNA 调用的统一入口(Sprint 27.3)
//
// 责任:
//   - 持有 :core:hongyuan 模块的 JNA 接口引用
//   - 提供 Capability 适配器需要的调用方法
//   - 初始化/关闭 lifecycle
//
// 注:本类是 Sprint 27.3 的骨架,完整实装在 Sprint 27.7+
//    现在通过 mock 模拟基础调用,确保 Plugin SPI 流程通畅

package com.muse.plugin.loader.jna

import android.util.Log
import com.muse.plugin.DecisionRequest
import com.muse.plugin.DecisionResponse
import com.muse.plugin.FeedbackBatch
import com.muse.plugin.HostAPI
import com.muse.plugin.InferenceRequest
import com.muse.plugin.InferenceResponse
import com.muse.plugin.KappaResult
import com.muse.plugin.MemoryEntry
import com.muse.plugin.PluginException
import com.muse.plugin.ErrorCode
import com.muse.plugin.Query
import com.muse.plugin.RSIResult
import com.muse.plugin.StreamChunk
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * JnaSdkBridge — 现有 70 C-ABI export 的 Kotlin 包装
 *
 * 当前实装:mock 实现(Sprint 27.3 骨架)
 * Sprint 27.7:对接 :core:hongyuan HongyuanV45Native 真实 JNA 接口
 */
interface JnaSdkBridge {
    fun initialize(hostApi: HostAPI?): Boolean
    fun shutdown()

    // Inference
    fun inferSync(req: InferenceRequest): InferenceResponse
    fun inferStream(req: InferenceRequest, onChunk: (StreamChunk) -> Unit): String
    fun cancelInference(id: String): Boolean

    // Memory
    fun storeMemory(entry: MemoryEntry): Boolean
    fun retrieveMemory(query: Query): List<MemoryEntry>
    fun evolveMemory(threshold: Int): Boolean

    // Decide
    fun decide(req: DecisionRequest): DecisionResponse

    // Kappa
    fun computeKappa(batch: FeedbackBatch): KappaResult

    // RSI
    fun rsiIterate(batch: FeedbackBatch): RSIResult

    // Sprint 28.7+ 异步调度(由 RealJnaSdkBridge 通过 contract.callCapability 调 plugin 的
    // "execute_scheduled_task" capability,本 mock 接口返 sync 完成状态)
    fun scheduleAsync(taskDescriptor: String): Long

    /**
     * 查询 schedule 状态
     *
     * @return null = 未找到;或 状态字符串("pending"/"running"/"completed:..."/"cancelled"/"failed:...")
     */
    fun pollScheduled(scheduleId: Long): String?

    /**
     * 取消 schedule
     *
     * @return 1 = 已取消;0 = 未找到 / 已完成 / 失败(对齐 HostAPI 返回 Int)
     */
    fun cancelScheduled(scheduleId: Long): Int

    /**
     * Sprint 40+:plugin capability 通用 dispatch(JSON in / JSON out)
     *
     * 默认实现返 null(仅 MockJnaSdkBridge / RealJnaSdkBridge override)。
     * PluginManager.buildDispatcher() 用此方法路由 host_schedule 的 plugin 任务。
     *
     * @return Capability_Invoke 输出 JSON;null = 失败 / 不支持该 capName
     */
    fun callCapability(capName: String, inputJson: String): String? = null
}

/**
 * MockJnaSdkBridge — 单元测试用 mock 实现
 *
 * 所有调用返回默认值,用于验证 Plugin SPI 流程
 */
class MockJnaSdkBridge : JnaSdkBridge {
    private var initialized = false

    override fun initialize(hostApi: HostAPI?): Boolean {
        initialized = true
        return true
    }

    override fun shutdown() {
        initialized = false
    }

    override fun inferSync(req: InferenceRequest): InferenceResponse =
        InferenceResponse(
            id = req.id,
            model = req.model,
            content = "mock response for ${req.messages.size} messages"
        )

    override fun inferStream(req: InferenceRequest, onChunk: (StreamChunk) -> Unit): String {
        onChunk(StreamChunk(id = req.id, delta = "mock", done = true))
        return req.id
    }

    override fun cancelInference(id: String): Boolean = true

    override fun storeMemory(entry: MemoryEntry): Boolean = true

    override fun retrieveMemory(query: Query): List<MemoryEntry> = emptyList()

    override fun evolveMemory(threshold: Int): Boolean = true

    override fun decide(req: DecisionRequest): DecisionResponse =
        DecisionResponse(
            shouldDelegate = req.complexity > 50,
            strategy = if (req.privacyLevel > 70) "LOCAL_FIRST" else "REMOTE_FIRST",
            confidence = 0.85,
            reason = "mock decision"
        )

    override fun computeKappa(batch: FeedbackBatch): KappaResult =
        KappaResult(
            sessionId = batch.sessionId,
            overall = 0.75,
            perAxis = mapOf("accuracy" to 0.8, "latency" to 0.7)
        )

    override fun rsiIterate(batch: FeedbackBatch): RSIResult {
        if (batch.entries.size < 10) {
            throw PluginException(
                ErrorCode.RSI_PROMOTER_REJECTED,
                "not enough feedback for iteration (have ${batch.entries.size})"
            )
        }
        return RSIResult(
            iterationId = "iter-${System.currentTimeMillis()}",
            shouldPromote = true,
            durationMs = 1000
        )
    }

    private val mockScheduleCounter = AtomicLong(0)
    private val mockScheduleStatus = ConcurrentHashMap<Long, String>()

    override fun scheduleAsync(taskDescriptor: String): Long {
        val id = mockScheduleCounter.incrementAndGet()
        mockScheduleStatus[id] = "pending"
        return id
    }

    override fun pollScheduled(scheduleId: Long): String? =
        mockScheduleStatus[scheduleId]

    override fun cancelScheduled(scheduleId: Long): Int {
        val current = mockScheduleStatus[scheduleId] ?: return 0
        if (current.startsWith("pending") || current == "running") {
            mockScheduleStatus[scheduleId] = "cancelled"
            return 1
        }
        return 0
    }

    fun isInitialized() = initialized
}
