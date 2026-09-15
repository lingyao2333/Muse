// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// InferenceRouterDualModelAdapter — Muse InferenceRouter → HongyuanDualModelClient 包装
//
// 背景:
//   Muse InferenceRouter.decide() (InferenceRouter.kt:53-78) 走 4 条硬编码规则,
//   鸿元 v45.3+ 计划暴露 HongyuanSDK_DualModelDecide C-ABI (GAP-5)。
//
// v45.27 Sprint 25(Muse 端对接):删 4 条硬编码规则,改成 thin adapter:
//   - decide() 直接转发到 inject 的 `HongyuanDualModelClient`(默认 JnaHongyuanDualModelClient)
//   - 保留异常 fallback:任意外部失败 → OFFLINE_ONLY + reason 字段带原因
//   - privacyLevel 计算委托(Muse 端业务策略,可注入)
//   - 鸿元 v45.23 真实 48 决策组合(8 规则 × 6 意图 × 4 隐私 × 5 策略)替代 Muse 4 条简化规则
//
// 设计原则:
//   - 接口签名 1:1 对应 HongyuanDualModelClient(Muse 端接口契约)
//   - 决策延迟预算:< 10ms(纯规则引擎,不能调 LLM)
//   - fallback chain 由 InferenceRouter 保留(降级链管理),不在此 adapter

package com.muse.inference

import com.muse.protocol.PersonaType
import com.muse.protocol.hongyuan.ComplexityLevel
import com.muse.protocol.hongyuan.DualModelDecision
import com.muse.protocol.hongyuan.DualModelQuery
import com.muse.protocol.hongyuan.HongyuanDualModelClient
import com.muse.protocol.hongyuan.Strategy
import javax.inject.Inject

/**
 * InferenceRouter → HongyuanDualModelClient 包装(薄壳)
 *
 * v45.27 Sprint 25:删 4 条硬编码规则,改成 thin adapter — 直接转发到 inject 的
 * `HongyuanDualModelClient` (默认 JnaHongyuanDualModelClient,鸿元 v45.23 真实 48
 * 决策组合空间替代 Muse 4 条简化规则)。
 *
 * 决策主入口 — v45.27 Sprint 25:thin forward to dualClient.decide()
 *
 * 删除原本的 4 条硬编码规则(decide / pathToDecision / estimateComplexity) —
 * 鸿元 v45.23+ `HongyuanSDK_DualModelDecide` C-ABI 内置 48 决策组合,作为
 * 单一 source of truth。
 *
 * 保留:
 *   - 异常 fallback:不让 UI 卡死,返回中性 OFFLINE_ONLY 决策
 *   - privacyLevel:仍走 Muse 端 estimator(PrivacyLevelEstimator 可注入)
 *   - reason 字段:含"inference 异常降级"标识 Muse 端 fallback
 *
 * 注意:本类 v45.27 不再 `implements HongyuanDualModelClient`,避免 Hilt DI 循环
 * 依赖(class 自己 implements + @Inject 同 interface 类型)。改为普通 helper
 * 类,production 代码直接用 `JnaHongyuanDualModelClient` (从 `HongyuanV45Factory
 * .createDualModelClient()`),InferenceRouterDualModelAdapter 仅作 Muse 端兼容
 * 包装 + 单测验证 dualClient 转调路径。
 *
 * @param dualClient 鸿元 v45.23+ JNA wrapper(`HongyuanSDK_DualModelDecide`)
 *                   直接构造(非 Hilt inject,因为本类不再 @Inject interface)
 * @param privacyEstimator 隐私等级计算委托(Muse 端业务策略,可注入)
 *                        默认:返回固定值 1(中性);生产环境可注入 persona-based estimator
 */
class InferenceRouterDualModelAdapter(
    private val dualClient: HongyuanDualModelClient,
    private val privacyEstimator: PrivacyLevelEstimator = DefaultPrivacyLevelEstimator,
) {

    /**
     * 决策主入口 — v45.27 Sprint 25:thin forward to dualClient.decide()
     *
     * 鸿元 v45.23+ 真实 48 决策组合 (8 规则 × 6 意图 × 4 隐私 × 5 策略)
     */
    suspend fun decide(query: DualModelQuery): DualModelDecision {
        return try {
            dualClient.decide(query)
        } catch (e: Exception) {
            // 异常 fallback:不让 UI 卡死,返回中性决策
            val personaType = parsePersonaType(query.personaJson)
            DualModelDecision(
                strategy = Strategy.OFFLINE_ONLY,
                reason = "inference 异常降级: ${e.message?.take(100)}",
                privacyLevel = privacyEstimator.estimate(query, personaType).coerceIn(0, 3),
                complexity = ComplexityLevel.SIMPLE,
            )
        }
    }

    /**
     * 解析 personaJson → PersonaType(保留,fallback 路径用)
     *
     * 鸿元 personaJson 是完整描述,Muse 端简化:仅提取 personaType 字段。
     * 解析失败 fallback 到 MASTER(中性)。
     */
    private fun parsePersonaType(personaJson: String): PersonaType {
        // 简化解析:直接 grep "personaType":"X" 模式
        val regex = Regex(""""personaType"\s*:\s*"([A-Z]+)"""")
        val match = regex.find(personaJson)
        val raw = match?.groupValues?.get(1) ?: return PersonaType.MASTER
        return runCatching { PersonaType.valueOf(raw) }.getOrDefault(PersonaType.MASTER)
    }
}

/**
 * 隐私等级估算接口(可注入,Muse 端业务策略)
 */
fun interface PrivacyLevelEstimator {
    fun estimate(query: DualModelQuery, personaType: PersonaType): Int
}

/**
 * 默认隐私等级估算:固定返回 1 中性值)
 *
 * 生产环境可注入 PersonaType-based estimator:
 *   MASTER/WORK/LIFE → 1
 *   PRIVATE → 3
 */
object DefaultPrivacyLevelEstimator : PrivacyLevelEstimator {
    override fun estimate(query: DualModelQuery, personaType: PersonaType): Int {
        return when (personaType) {
            PersonaType.PRIVATE -> 3
            else -> 1
        }
    }
}