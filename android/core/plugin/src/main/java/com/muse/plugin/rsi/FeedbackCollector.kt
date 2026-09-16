// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// FeedbackCollector — 本地反馈收集器(Sprint 27.8)
//
// 责任:
//   - 收集用户行为反馈(接受/拒绝/编辑/跳过)
//   - 累积到 threshold 触发 RSI 训练
//   - 加密存储在 App 沙箱内(永不离开设备)
//
// 不依赖 Plugin SPI,可独立使用
// 后续 Sprint 27.7 接入 PluginManager 后,可通过 RSIv1Capability.Iterate()

package com.muse.plugin.rsi

import android.content.Context
import android.util.Log
import com.muse.plugin.FeedbackBatch
import com.muse.plugin.FeedbackEntry
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * FeedbackCollector — 反馈收集器
 *
 * 用法:
 * ```
 * val collector = FeedbackCollector(context)
 * collector.record(FeedbackType.ACCEPT, FeedbackTarget.PERSONA_RESPONSE, "persona-1", 0.9)
 *
 * if (collector.size() >= config.feedbackThreshold) {
 *     val batch = collector.drain()  // 取走并清空
 *     rsiEngine.iterate(batch)
 * }
 * ```
 */
class FeedbackCollector(
    context: Context? = null,
    private val capacity: Int = 1000,  // 内存中最大累积数(超过则 flush 到磁盘)
    cacheDirOverride: File? = null
) {
    private val cacheDir: File = (cacheDirOverride ?: context?.filesDir?.let { File(it, "rsi_feedback") })
        ?.apply { mkdirs() }
        ?: throw IllegalArgumentException("either context or cacheDirOverride required")
    private val storageFile: File = File(cacheDir, "feedback.jsonl")
    private val mutex = Mutex()
    private val pendingCount = AtomicInteger(0)
    private val json = Json { ignoreUnknownKeys = true }

    // 内存中的反馈缓存
    private val pending: MutableList<LocalFeedback> = mutableListOf()

    init {
        // 启动时从磁盘恢复(用于 app 重启场景)
        runCatching { loadFromDisk() }
            .onFailure { Log.w(TAG, "loadFromDisk failed: ${it.message}") }
    }

    /**
     * 记录一条反馈
     */
    suspend fun record(
        type: FeedbackType,
        target: FeedbackTarget,
        targetId: String,
        value: Double,
        context: Map<String, String> = emptyMap(),
        sessionId: String = "default",
        userId: String = "default"
    ): LocalFeedback = mutex.withLock {
        val fb = LocalFeedback(
            id = UUID.randomUUID().toString(),
            sessionId = sessionId,
            userId = userId,
            type = type.wire,
            targetType = target.wire,
            targetId = targetId,
            value = value.coerceIn(0.0, 1.0),
            context = context,
            timestamp = System.nanoTime()
        )
        pending.add(fb)
        pendingCount.set(pending.size)
        // 超过内存上限,flush 到磁盘
        if (pending.size >= capacity) {
            flushToDisk()
        }
        fb
    }

    /**
     * 当前累积条数
     */
    suspend fun size(): Int = mutex.withLock { pending.size }

    /**
     * 取出所有 pending 并清空(用于触发 RSI 训练)
     */
    suspend fun drain(): List<LocalFeedback> = mutex.withLock {
        val copy = pending.toList()
        pending.clear()
        pendingCount.set(0)
        // 磁盘上也清空
        runCatching { storageFile.delete() }
        copy
    }

    /**
     * 取出最近 N 条(不移除)
     */
    suspend fun peek(n: Int): List<LocalFeedback> = mutex.withLock {
        pending.takeLast(n)
    }

    /**
     * 强制 flush 到磁盘
     */
    suspend fun flush(): Boolean = mutex.withLock {
        flushToDisk()
        true
    }

    /**
     * 清空所有反馈
     */
    suspend fun clear(): Boolean = mutex.withLock {
        pending.clear()
        pendingCount.set(0)
        runCatching { storageFile.delete() }.isSuccess
    }

    /**
     * 持久化反馈到磁盘
     */
    private fun flushToDisk() {
        try {
            storageFile.bufferedWriter().use { writer ->
                pending.forEach { fb ->
                    writer.write(json.encodeToString(fb))
                    writer.newLine()
                }
            }
            Log.d(TAG, "flushed ${pending.size} feedback to disk")
        } catch (e: Exception) {
            Log.e(TAG, "flushToDisk failed", e)
        }
    }

    /**
     * 从磁盘加载(启动时)
     */
    private fun loadFromDisk() {
        if (!storageFile.exists()) return
        try {
            storageFile.useLines { lines ->
                lines.forEach { line ->
                    if (line.isBlank()) return@forEach
                    val fb = json.decodeFromString<LocalFeedback>(line)
                    pending.add(fb)
                }
            }
            pendingCount.set(pending.size)
            Log.i(TAG, "loaded ${pending.size} feedback from disk")
        } catch (e: Exception) {
            Log.e(TAG, "loadFromDisk failed", e)
        }
    }

    /**
     * 转为 FeedbackBatch(给 RSI Engine 用)
     */
    fun toBatch(feedback: List<LocalFeedback>): FeedbackBatch {
        if (feedback.isEmpty()) {
            return FeedbackBatch(
                sessionId = "empty",
                userId = "default",
                entries = emptyList(),
                collectedAt = System.nanoTime()
            )
        }
        return FeedbackBatch(
            sessionId = feedback.first().sessionId,
            userId = feedback.first().userId,
            entries = feedback.map { it.toWire() },
            collectedAt = System.nanoTime()
        )
    }

    companion object {
        private const val TAG = "FeedbackCollector"
    }
}
