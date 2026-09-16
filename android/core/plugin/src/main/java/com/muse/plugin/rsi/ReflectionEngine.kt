// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ReflectionEngine — 决策回顾引擎(Sprint 27.13 Self-reflection)
//
// 职责:
//   - 周期性分析 DecisionLog
//   - 识别模式(全 accept / 全 reject / 混合)
//   - 计算"调整建议"(给 AdjustmentPolicy 用)
//   - 触发 AdjustmentPolicy 自动调节
//
// 关键隐私保证:
//   - 完全本地,绝不上传
//   - 只看聚合模式,不读取原始 feedback 数据

package com.muse.plugin.rsi

import kotlinx.serialization.Serializable

/**
 * 反思模式(识别)
 */
enum class ReflectionPattern(val wire: String) {
    /** 全部接受 → 太保守?提高 κ 阈值 */
    ALL_ACCEPT("all_accept"),

    /** 全部拒绝 → 太激进?降低 κ 阈值 */
    ALL_REJECT("all_reject"),

    /** 混合反馈 → 正常,无需调整 */
    MIXED("mixed"),

    /** 高方差 → κ 阈值可收紧 */
    HIGH_VARIANCE("high_variance"),

    /** 样本不足 → 跳过 */
    INSUFFICIENT_SAMPLES("insufficient_samples")
}

/**
 * 反思结果(给 AdjustmentPolicy 用)
 */
@Serializable
data class ReflectionResult(
    val pattern: ReflectionPattern,
    val sampleSize: Int,
    val overallKappa: Double,
    val variance: Double,
    val suggestion: String,
    /** 建议调整的 κ 阈值(可选) */
    val suggestedKappaThreshold: Double? = null,
    /** 建议调整的 variance 阈值(可选) */
    val suggestedVarianceThreshold: Double? = null,
    val timestamp: Long = System.nanoTime()
) {
    /** 是否需要调整 */
    val needsAdjustment: Boolean
        get() = suggestedKappaThreshold != null || suggestedVarianceThreshold != null
}

/**
 * ReflectionEngine — 决策回顾引擎
 */
class ReflectionEngine(
    private val decisionLog: DecisionLog
) {
    /**
     * 回顾最近 N 条决策
     *
     * 过滤规则:
     *   - 忽略中性 outcome(analyze/system 等)
     *   - 只分析实际决策(accept/reject/promote/apply/skip 等)
     */
    fun reflect(recentN: Int = 200): ReflectionResult {
        // 过滤掉非决策 outcome(analyze/system 等中性事件)
        val decisionOutcomes = setOf("promote", "accept", "apply", "reject", "skip")
        val allEntries = decisionLog.recent(recentN)
        val entries = allEntries.filter { it.outcome in decisionOutcomes }

        if (entries.size < 10) {
            return ReflectionResult(
                pattern = ReflectionPattern.INSUFFICIENT_SAMPLES,
                sampleSize = entries.size,
                overallKappa = 0.0,
                variance = 0.0,
                suggestion = "样本不足(<10),跳过调整"
            )
        }

        // 计算 κ 度量
        val kappas = entries.map { it.kappa }
        val overallKappa = kappas.average()
        val variance = computeVariance(kappas)

        // 模式识别
        val outcomes = entries.map { it.outcome }
        val allAccept = outcomes.all { it == "promote" || it == "accept" || it == "apply" }
        val allReject = outcomes.all { it == "reject" || it == "skip" }

        return when {
            allAccept -> ReflectionResult(
                pattern = ReflectionPattern.ALL_ACCEPT,
                sampleSize = entries.size,
                overallKappa = overallKappa,
                variance = variance,
                suggestion = "全部接受 — 阈值可提高(更保守)",
                suggestedKappaThreshold = (overallKappa + 0.05).coerceAtMost(0.95)
            )
            allReject -> ReflectionResult(
                pattern = ReflectionPattern.ALL_REJECT,
                sampleSize = entries.size,
                overallKappa = overallKappa,
                variance = variance,
                suggestion = "全部拒绝 — 阈值可降低(更宽松)",
                suggestedKappaThreshold = (overallKappa - 0.05).coerceAtLeast(0.5)
            )
            variance > 0.3 -> ReflectionResult(
                pattern = ReflectionPattern.HIGH_VARIANCE,
                sampleSize = entries.size,
                overallKappa = overallKappa,
                variance = variance,
                suggestion = "高方差 — 收紧 variance 阈值",
                suggestedVarianceThreshold = (variance - 0.05).coerceAtLeast(0.05)
            )
            else -> ReflectionResult(
                pattern = ReflectionPattern.MIXED,
                sampleSize = entries.size,
                overallKappa = overallKappa,
                variance = variance,
                suggestion = "混合反馈 — 当前阈值合适,无需调整"
            )
        }
    }

    /**
     * 计算方差
     */
    private fun computeVariance(values: List<Double>): Double {
        if (values.size < 2) return 0.0
        val mean = values.average()
        val sumSq = values.sumOf { (it - mean).let { d -> d * d } }
        return sumSq / (values.size - 1)
    }
}
