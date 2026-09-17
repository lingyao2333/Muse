// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Hongyuan Team / Muse (灵犀) Project
//
// JnaHongyuanCognitiveOrchestratorClient — Sprint 21 GAP-13 Cognitive Orchestrator JNA wrapper
//
// 覆盖 C-ABI:
// - HongyuanSDK_CognitiveOrchestratorDecide       (single)
// - HongyuanSDK_CognitiveOrchestratorDecideBatch  (batch)
//
// 鸿元 sdkshared/cognitive_orchestrator.go v45.24+ 实装,PFC charge + fatigue + reward 模型。
//
// 接入方:
// - :core:inference/InferenceRouterDualModelAdapter.kt 可在成本预估时调 Decide
// - :core:plugin/rsi/LocalRSIEngine.kt 可在批量决策时调 DecideBatch

package com.hongyuan.sdk.v45

import com.sun.jna.Pointer

/**
 * Cognitive Orchestrator 客户端 facade
 */
class JnaHongyuanCognitiveOrchestratorClient internal constructor(
    private val native: HongyuanV45Native,
    private val handle: Long,
) {

    /**
     * 单 query 决策
     *
     * @param requestJSON `{query, complexity, fatigue, reward}`
     * @return JSON string `{mode, base_cost, adjusted_cost, estimated_latency_ms,
     *                       reason, mood_valence, mood_intensity, pfc_charge_count}`
     */
    fun decide(requestJSON: String): String? =
        readOwnedCString(native.HongyuanSDK_CognitiveOrchestratorDecide(handle, requestJSON))

    /**
     * 批量决策(避免 N 次 round-trip)
     *
     * @param requestJSON `{samples: [{query, complexity, fatigue, reward}, ...]}`
     * @return JSON string `{decisions: [cognitiveDecisionJSON, ...], count}`
     */
    fun decideBatch(requestJSON: String): String? =
        readOwnedCString(native.HongyuanSDK_CognitiveOrchestratorDecideBatch(handle, requestJSON))

    /**
     * 给一个 task 扣 PFC charge(单 JSON 参)
     *
     * @param requestJSON `{task_id, complexity, fatigue}`
     * @return JSON string `{ok: bool, task_id, charged_amount, pfc_balance, reason}`
     */
    fun chargeTask(requestJSON: String): String? =
        readOwnedCString(native.HongyuanSDK_CognitiveOrchestratorChargeTask(handle, requestJSON))

    /**
     * 取当前 PFC + mood + fatigue 全状态(无参)
     *
     * @return JSON string `{pfc_balance, mood_valence, mood_intensity, fatigue, recent_decisions[]}`
     */
    fun state(): String? =
        readOwnedCString(native.HongyuanSDK_CognitiveOrchestratorState(handle))

    private fun readOwnedCString(p: Pointer?): String? {
        if (p == null) return null
        val s = p.getString(0, "UTF-8")
        if (native.HongyuanSDK_CStringIsOwned(p) != 0) {
            native.HongyuanSDK_FreeCString(p)
        }
        return s
    }
}