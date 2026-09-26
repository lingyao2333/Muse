// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// InferenceRouter — 三路推理路由决策器
//
// 详细决策表见 .harness/docs/inference-routing.md §2.2
// 关键规则:
//   1. isOffline → FAST_PATH(断网强制)
//   2. PRIVATE → FAST_PATH(强制禁云,即使 cloudEnabled)
//   3. !cloudEnabled → FAST_PATH(默认) 或 ORCHESTRATION(complex/tools)
//   4. cloudEnabled → FAST_PATH(简单) 或 ORCHESTRATION(否则)
//
// 降级链:FAST → ORCHESTRATION → CLOUD → 抛 InferenceUnavailableException

package com.muse.inference

import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class InferenceRouter @Inject constructor(
    private val fastPath: FastPathBackend,
    private val orchestrationPath: OrchestrationPathBackend,
    private val cloudPath: CloudPathBackend,
) {

    /**
     * 推理路由主入口
     *
     * @return InferenceResponse(永远非 null;失败时 path = FALLBACK_ERROR)
     * @throws InferenceUnavailableException 三路全部不可用时
     */
    suspend fun route(request: InferenceRequest): InferenceResponse {
        val path = decide(request)
        val backend = backendFor(path)

        if (backend != null && backend.isAvailable) {
            return try {
                backend.infer(request)
            } catch (e: Throwable) {
                // Backend 自身失败,降级到下一路径
                fallback(request, attempted = path, cause = e)
            }
        }

        // 该路径不可用,降级
        return fallback(request, attempted = path, cause = null)
    }

    /**
     * 决策表(公开方法,便于测试 + UI 调试)
     *
     * GAP-5:等鸿元 v45.3+ 暴露 HongyuanSDK_DualModelDecide C-ABI 后,
     * 此方法改为调 `HongyuanDualModelClient.decide()` 拿 strategy,
     * 4 条硬编码规则删除,鸿元 rule_engine.go 自动接管
     * (8 类规则 × 6 类意图 × 4 级隐私 × 5 种策略)。
     * 详见 docs/Hongyuan-CABI-gaps.md §缺口 5。
     * Workaround grep 锚点: `GAP-5` 出现于此。
     */
    fun decide(request: InferenceRequest): InferencePath {
        val complexity = request.complexity ?: Complexity.estimate(request.input)

        return when {
            // 规则 1: 断网强制 fast_path
            request.isOffline -> InferencePath.FAST_PATH

            // 规则 2: PRIVATE 禁云(无论 cloud_enabled 与否)
            request.personaType == com.muse.protocol.PersonaType.PRIVATE -> InferencePath.FAST_PATH

            // 规则 3: 未启用云端,只能在 fast_path 和 orchestration 之间选
            !request.cloudEnabled -> {
                when {
                    complexity == Complexity.COMPLEX || request.requiresTools -> InferencePath.ORCHESTRATION_PATH
                    else -> InferencePath.FAST_PATH
                }
            }

            // 规则 4: 启用云端,简单请求走 fast(端侧优先)。
            // Sprint 53:去掉 !requiresMemory —— 记忆是 FAST_PATH 的本地能力
            // (FastPathBackend 自带记忆取回),要求记忆不应把消息推去编排路径;
            // 此前 cloud 开启后 requiresMemory 恒 true → 全部落 ORCHESTRATION echo
            else -> when {
                complexity == Complexity.SIMPLE && !request.requiresTools ->
                    InferencePath.FAST_PATH
                else -> InferencePath.ORCHESTRATION_PATH
            }
        }
    }

    private fun backendFor(path: InferencePath): InferenceBackend? = when (path) {
        InferencePath.FAST_PATH -> fastPath
        InferencePath.ORCHESTRATION_PATH -> orchestrationPath
        InferencePath.CLOUD_PATH -> cloudPath
        InferencePath.FALLBACK_ERROR -> null
    }

    /**
     * 降级链:尝试下一可用路径
     */
    private suspend fun fallback(
        request: InferenceRequest,
        attempted: InferencePath,
        cause: Throwable?,
    ): InferenceResponse {
        // 降级顺序:FAST → ORCHESTRATION → CLOUD
        // 但 PRIVATE 永不走 CLOUD(SPEC §5)
        val fallbackChain = when {
            request.personaType == com.muse.protocol.PersonaType.PRIVATE ->
                listOf(InferencePath.FAST_PATH, InferencePath.ORCHESTRATION_PATH)
            else ->
                listOf(InferencePath.FAST_PATH, InferencePath.ORCHESTRATION_PATH, InferencePath.CLOUD_PATH)
        }

        for (nextPath in fallbackChain) {
            if (nextPath == attempted) continue

            val backend = backendFor(nextPath) ?: continue
            if (!backend.isAvailable) continue

            return try {
                backend.infer(request)
            } catch (e: Throwable) {
                continue
            }
        }

        // 三路全部失败
        val causeMsg = cause?.message ?: "三路推理全部不可用"
        throw InferenceUnavailableException(
            "推理失败(persona=${request.personaType}, attempted=$attempted): $causeMsg"
        )
    }
}
