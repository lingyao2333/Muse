// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// InferenceRouter — 推理路由决策器
//
// 详细决策表见 .harness/docs/inference-routing.md §2.2
// 关键规则:
//   1. isOffline → FAST_PATH(断网强制)
//   2. PRIVATE → FAST_PATH(端侧推理,数据不出设备)
//   3. 其它 → FAST_PATH(简单) 或 ORCHESTRATION(complex/tools)
//
// 2026-09-29 决策:云端推理档整体退役(MuseCloud 不再绑定/转发 LLM),
// CLOUD_PATH / CloudPathBackend 删除,降级链 FAST → ORCHESTRATION → 抛异常。
//
// 降级链:FAST → ORCHESTRATION → 抛 InferenceUnavailableException

package com.muse.inference

import com.hongyuan.sdk.v45.HybridRemoteException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class InferenceRouter @Inject constructor(
    private val fastPath: FastPathBackend,
    private val orchestrationPath: OrchestrationPathBackend,
) {

    /**
     * 推理路由主入口
     *
     * @return InferenceResponse(永远非 null;失败时 path = FALLBACK_ERROR)
     * @throws InferenceUnavailableException 推理路径全部不可用时
     */
    suspend fun route(request: InferenceRequest): InferenceResponse {
        val path = decide(request)
        val backend = backendFor(path)

        if (backend != null && backend.isAvailable) {
            return try {
                backend.infer(request)
            } catch (e: Throwable) {
                // 云端真错误(401/429/欠费)透传 UI,禁止降级到编排 Echo 占位
                if (e is HybridRemoteException) throw e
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
     * 硬编码规则删除,鸿元 rule_engine.go 自动接管
     * (8 类规则 × 6 类意图 × 4 级隐私 × 5 种策略)。
     * 详见 docs/Hongyuan-CABI-gaps.md §缺口 5。
     * Workaround grep 锚点: `GAP-5` 出现于此。
     */
    fun decide(request: InferenceRequest): InferencePath {
        val complexity = request.complexity ?: Complexity.estimate(request.input)

        return when {
            // 规则 1: 断网强制 fast_path
            request.isOffline -> InferencePath.FAST_PATH

            // 规则 2: PRIVATE 强制 fast_path(端侧推理,数据不出设备)
            request.personaType == com.muse.protocol.PersonaType.PRIVATE -> InferencePath.FAST_PATH

            // 规则 3: 其余按复杂度/工具需求分流
            complexity == Complexity.COMPLEX || request.requiresTools -> InferencePath.ORCHESTRATION_PATH
            else -> InferencePath.FAST_PATH
        }
    }

    /**
     * Sprint 59:流式路由。FAST_PATH 走增量流(云端档真流式,cache/local 单发);
     * 编排路径无流能力 → 单发包成流事件。fast path 全 miss 时按既有降级链
     * 落 orchestration 单发。
     */
    fun routeStream(request: InferenceRequest): Flow<StreamUpdate> = flow {
        val path = decide(request)
        if (path == InferencePath.FAST_PATH) {
            var completed = false
            fastPath.inferStream(request).collect { ev ->
                if (ev is StreamUpdate.Completed) completed = true
                emit(ev)
            }
            if (completed) return@flow
            // fast path 全 miss(无模型且云端不可用)→ 编排路径单发兜底
        }
        val resp = orchestrationPath.infer(request)
        emit(StreamUpdate.Delta(resp.content))
        emit(StreamUpdate.Completed(resp))
    }

    private fun backendFor(path: InferencePath): InferenceBackend? = when (path) {
        InferencePath.FAST_PATH -> fastPath
        InferencePath.ORCHESTRATION_PATH -> orchestrationPath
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
        // 降级顺序:FAST → ORCHESTRATION(云端档 2026-09-29 退役)
        val fallbackChain = listOf(InferencePath.FAST_PATH, InferencePath.ORCHESTRATION_PATH)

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

        // 推理路径全部失败
        val causeMsg = cause?.message ?: "推理路径全部不可用"
        throw InferenceUnavailableException(
            "推理失败(persona=${request.personaType}, attempted=$attempted): $causeMsg"
        )
    }
}
