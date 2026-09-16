// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// AdjustmentPolicy — 自动调节策略(Sprint 27.13 Self-reflection)
//
// 职责:
//   - 接收 ReflectionResult,自动调整 RSIConfig 内部参数
//   - 安全约束(调整幅度有限制,不会剧烈变化)
//   - 每次调整记录到决策日志(审计追踪)

package com.muse.plugin.rsi

import com.muse.plugin.rsi.DecisionType
import kotlin.math.max
import kotlin.math.min

/**
 * 调节配置(安全约束)
 */
data class AdjustmentLimits(
    /** 每次反思最多调整 κ 阈值幅度 */
    val maxKappaAdjustment: Double = 0.05,

    /** κ 阈值上限 */
    val maxKappaThreshold: Double = 0.95,

    /** κ 阈值下限 */
    val minKappaThreshold: Double = 0.5,

    /** 每次反思最多调整 variance 阈值幅度 */
    val maxVarianceAdjustment: Double = 0.05,

    /** variance 阈值上限 */
    val maxVarianceThreshold: Double = 0.3,

    /** variance 阈值下限 */
    val minVarianceThreshold: Double = 0.05,

    /** 两次自动调节最小间隔 */
    val minAdjustmentIntervalMs: Long = 24 * 60 * 60 * 1000L  // 24 小时
)

/**
 * 调节动作记录
 */
data class AdjustmentRecord(
    val timestamp: Long,
    val pattern: ReflectionPattern,
    val beforeKappa: Double,
    val afterKappa: Double,
    val beforeVariance: Double,
    val afterVariance: Double,
    val reason: String
)

/**
 * AdjustmentPolicy — 安全自动调节
 *
 * 关键安全约束:
 *   - 调整幅度有限(每反思 ≤ ±0.05)
 *   - 阈值有上下限(0.5 ≤ κ ≤ 0.95)
 *   - 24 小时内最多调一次
 *   - 每次调整记录(可审计)
 *   - 用户可手动撤销(rollback)
 */
class AdjustmentPolicy(
    private val decisionLog: DecisionLog,
    private val limits: AdjustmentLimits = AdjustmentLimits()
) {
    private val lock = Any()
    private var lastAdjustmentAt: Long = 0L
    private val adjustmentHistory: MutableList<AdjustmentRecord> = mutableListOf()

    /**
     * 应用反思结果
     *
     * @param current 当前 RSIConfig
     * @param result 反思引擎结果
     * @return 新的 RSIConfig(已调整)+ 调节记录
     */
    fun apply(
        current: com.muse.plugin.rsi.RSIConfig,
        result: ReflectionResult
    ): Pair<com.muse.plugin.rsi.RSIConfig, AdjustmentRecord?> = synchronized(lock) {
        // 1) 检查间隔(防止频繁调节)
        val now = System.nanoTime()
        if (lastAdjustmentAt > 0 &&
            (now - lastAdjustmentAt) < limits.minAdjustmentIntervalMs * 1_000_000L
        ) {
            decisionLog.record(
                type = DecisionType.PROMOTER,
                context = "adjustment_skipped_too_soon",
                outcome = "skip",
                notes = "上次调节距今不足 24h"
            )
            return@synchronized current to null
        }

        // 2) 如果不需要调整,直接返回
        if (!result.needsAdjustment) {
            decisionLog.record(
                type = DecisionType.PROMOTER,
                context = "reflection_${result.pattern.wire}",
                outcome = "no_adjustment_needed",
                kappa = result.overallKappa
            )
            return current to null
        }

        // 3) 计算调整后阈值(应用安全约束)
        val beforeKappa = current.kappaPromoteThreshold
        val beforeVariance = current.kappaVarianceThreshold

        val newKappa = result.suggestedKappaThreshold?.let { suggested ->
            val delta = suggested - beforeKappa
            val clampedDelta = delta.coerceIn(
                -limits.maxKappaAdjustment,
                limits.maxKappaAdjustment
            )
            (beforeKappa + clampedDelta).coerceIn(
                limits.minKappaThreshold,
                limits.maxKappaThreshold
            )
        } ?: beforeKappa

        val newVariance = result.suggestedVarianceThreshold?.let { suggested ->
            val delta = suggested - beforeVariance
            val clampedDelta = delta.coerceIn(
                -limits.maxVarianceAdjustment,
                limits.maxVarianceAdjustment
            )
            (beforeVariance + clampedDelta).coerceIn(
                limits.minVarianceThreshold,
                limits.maxVarianceThreshold
            )
        } ?: beforeVariance

        // 4) 检查是否有实际变化
        if (newKappa == beforeKappa && newVariance == beforeVariance) {
            decisionLog.record(
                type = DecisionType.PROMOTER,
                context = "adjustment_no_change",
                outcome = "skip",
                notes = "调整后无变化(已在边界)"
            )
            return current to null
        }

        // 5) 应用调整
        val adjusted = current.copy(
            kappaPromoteThreshold = newKappa,
            kappaVarianceThreshold = newVariance
        )
        lastAdjustmentAt = now

        val record = AdjustmentRecord(
            timestamp = now,
            pattern = result.pattern,
            beforeKappa = beforeKappa,
            afterKappa = newKappa,
            beforeVariance = beforeVariance,
            afterVariance = newVariance,
            reason = result.suggestion
        )
        adjustmentHistory.add(record)

        decisionLog.record(
            type = DecisionType.PROMOTER,
            context = "adjustment_applied",
            outcome = "apply",
            notes = "kappa: ${beforeKappa}→${newKappa}, variance: ${beforeVariance}→${newVariance}"
        )

        return adjusted to record
    }

    /**
     * 获取调节历史(只读)
     */
    fun history(): List<AdjustmentRecord> = synchronized(lock) {
        adjustmentHistory.toList()
    }

    /**
     * 撤销最近一次调节(用户主动操作)
     */
    fun rollback(
        current: com.muse.plugin.rsi.RSIConfig
    ): com.muse.plugin.rsi.RSIConfig? {
        return synchronized(lock) {
            val last = adjustmentHistory.lastOrNull() ?: return@synchronized null
            val rolled = current.copy(
                kappaPromoteThreshold = last.beforeKappa,
                kappaVarianceThreshold = last.beforeVariance
            )
            adjustmentHistory.removeAt(adjustmentHistory.size - 1)
            lastAdjustmentAt = 0L  // 重置间隔
            decisionLog.record(
                type = DecisionType.PROMOTER,
                context = "adjustment_rollback",
                outcome = "rollback",
                notes = "kappa=${last.beforeKappa}, variance=${last.beforeVariance}"
            )
            rolled
        }
    }
}
