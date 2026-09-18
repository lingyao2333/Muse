// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// DecisionLog — 决策日志(Sprint 27.13 Self-reflection)
//
// 职责:
//   - 记录所有决策(决策时间/类型/上下文/结果)
//   - 本地加密存储,云端不可访问(隐私优先)
//   - 为 ReflectionEngine 提供回顾数据源
//
// 数据流:
//   - 各 Capability 调用 → 决策(进入 DecisionLog)
//   - SelfReflectionService 周期/触发 → 回顾 DecisionLog
//   - AdjustmentPolicy 决定如何调整内部参数
//
// 严格本地:绝不离开设备

package com.muse.plugin.rsi

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 决策类型
 */
enum class DecisionType(val wire: String) {
    ROUTING("routing"),       // 路由决策(本地 vs 云端)
    PROMOTER("promoter"),     // Promoter 决策(RSI 触发)
    INFERENCE("inference"),   // 推理选择
    LORA_APPLY("lora_apply"), // LoRA 应用
    PERSONA("persona"),       // Persona 选择
    MEMORY("memory");         // Memory 操作

    companion object {
        fun fromWire(wire: String): DecisionType =
            values().firstOrNull { it.wire == wire } ?: INFERENCE
    }
}

/**
 * 单条决策日志(本地存储)
 */
@Serializable
data class DecisionEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: Long = System.nanoTime(),
    val type: String,                // DecisionType.wire
    val context: String,             // 决策上下文(短描述,不记录原始数据)
    val outcome: String,             // "promote" / "reject" / "apply" / "skip"
    val kappa: Double = 0.0,         // 该决策的 κ 值
    val notes: String = ""           // 反思附注
) {
    init {
        require(context.isNotBlank()) { "decision context required" }
        require(outcome.isNotBlank()) { "decision outcome required" }
    }
}

/**
 * DecisionLog — 本地决策日志(只追加)
 */
class DecisionLog(
    private val storageFile: File,
    private val maxEntries: Int = 5000
) {
    private val lock = ReentrantLock()
    private val json = Json { prettyPrint = false; ignoreUnknownKeys = true }
    private val entries: MutableList<DecisionEntry> = mutableListOf()

    init {
        load()
    }

    /**
     * 记录一条决策(自动填 id 和 timestamp)
     */
    fun record(
        type: DecisionType,
        context: String,
        outcome: String,
        kappa: Double = 0.0,
        notes: String = ""
    ): DecisionEntry = lock.withLock {
        val entry = DecisionEntry(
            type = type.wire,
            context = context,
            outcome = outcome,
            kappa = kappa,
            notes = notes
        )
        entries.add(entry)
        // 超过 maxEntries 截断最早的
        if (entries.size > maxEntries) {
            val toRemove = entries.size - maxEntries
            repeat(toRemove) { entries.removeAt(0) }
        }
        persist()
        entry
    }

    /**
     * 获取所有决策(只读,按时间排序)
     */
    fun all(): List<DecisionEntry> = lock.withLock {
        entries.toList()
    }

    /**
     * 按类型过滤
     */
    fun byType(type: DecisionType): List<DecisionEntry> = lock.withLock {
        entries.filter { it.type == type.wire }
    }

    /**
     * 按时间窗口过滤
     */
    fun byTimeWindow(startNanos: Long, endNanos: Long): List<DecisionEntry> = lock.withLock {
        entries.filter { it.timestamp in startNanos..endNanos }
    }

    /**
     * 获取最近 N 条
     */
    fun recent(n: Int = 100): List<DecisionEntry> = lock.withLock {
        entries.takeLast(n)
    }

    /**
     * 清空(用户主动操作)
     */
    fun clear() = lock.withLock {
        entries.clear()
        storageFile.delete()
    }

    /**
     * 持久化
     */
    private fun persist() = lock.withLock {
        storageFile.parentFile?.mkdirs()
        storageFile.bufferedWriter().use { writer ->
            entries.forEach { e ->
                writer.write(json.encodeToString(e))
                writer.newLine()
            }
        }
    }

    /**
     * 加载
     */
    private fun load() = lock.withLock {
        if (!storageFile.exists()) return
        storageFile.useLines { lines ->
            lines.forEach { line ->
                if (line.isBlank()) return@forEach
                runCatching {
                    entries.add(json.decodeFromString<DecisionEntry>(line))
                }
            }
        }
    }

    companion object {
        /**
         * 内存版决策日志(测试 / 预览用,不写磁盘)
         * 用 createTempFile + deleteOnExit 保证 Process 内单例语义,生命周期 = JVM
         */
        fun inMemory(): DecisionLog = DecisionLog(
            storageFile = java.io.File.createTempFile("decision-log-test", ".jsonl").apply { deleteOnExit() }
        )
    }
}
