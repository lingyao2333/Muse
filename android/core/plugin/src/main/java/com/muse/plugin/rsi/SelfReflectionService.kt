// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SelfReflectionService — 自反思服务(Sprint 27.13)
//
// 公开接口:
//   - runOnce():执行一次完整反思周期
//   - reflect():只分析不调整
//   - adjust(latest config):手动触发调节
//   - history():调节历史
//   - rollback():撤销最近调节
//
// 周期:
//   - 启动时:1 次(可选)
//   - 每天:1 次(默认)
//   - 累积 N 条决策时:1 次
//   - 手动触发:Settings UI 按钮

package com.muse.plugin.rsi

import com.muse.plugin.rsi.RSIConfig
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 反思触发源
 */
enum class ReflectionTrigger(val wire: String) {
    STARTUP("startup"),       // 启动时
    DAILY("daily"),           // 每天
    ON_THRESHOLD("on_threshold"),  // 累积 N 条决策时
    MANUAL("manual");          // 手动

    companion object {
        fun fromWire(wire: String): ReflectionTrigger =
            values().firstOrNull { it.wire == wire } ?: MANUAL
    }
}

/**
 * SelfReflectionService — 自反思服务公开接口
 */
class SelfReflectionService(
    private val decisionLog: DecisionLog,
    private val reflectionEngine: ReflectionEngine,
    private val adjustmentPolicy: AdjustmentPolicy
) {
    private val mutex = Mutex()

    /**
     * 执行一次完整反思周期
     *
     * @param config 当前 RSIConfig
     * @param trigger 触发源(默认 MANUAL)
     * @return 更新后的 RSIConfig(可能未变化)
     */
    fun runOnce(
        config: RSIConfig,
        trigger: ReflectionTrigger = ReflectionTrigger.MANUAL
    ): RSIConfig {
        decisionLog.record(
            type = DecisionType.PROMOTER,
            context = "reflection_triggered_${trigger.wire}",
            outcome = "analyze"
        )

        // 1) 反思
        val result = reflectionEngine.reflect()

        // 2) 调节
        val (adjusted, record) = adjustmentPolicy.apply(config, result)

        record?.let {
            decisionLog.record(
                type = DecisionType.PROMOTER,
                context = "adjustment_completed",
                outcome = "applied",
                kappa = result.overallKappa,
                notes = "pattern=${it.pattern.wire}"
            )
        }

        return adjusted
    }

    /**
     * 只分析不调整(供 Settings UI 显示洞察)
     */
    fun reflect(): ReflectionResult = reflectionEngine.reflect()

    /**
     * 撤销最近调节
     */
    fun rollback(config: RSIConfig): RSIConfig? =
        adjustmentPolicy.rollback(config)

    /**
     * 调节历史
     */
    fun adjustmentHistory(): List<AdjustmentRecord> = adjustmentPolicy.history()

    /**
     * 决策日志
     */
    fun decisionLog(): DecisionLog = decisionLog
}
