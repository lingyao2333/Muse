// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// InferenceBackend — 推理后端接口

package com.muse.inference

/**
 * 推理后端抽象
 *
 * 三个实现:
 *   - FastPathBackend (Phase C: HongyuanSDK.Complete mock;Phase E: llama.cpp)
 *   - OrchestrationPathBackend (Phase C: HongyuanSDK.AgentRun mock;Phase D: 工具调用)
 *   - CloudPathBackend (Phase C: NotImplementedError;M4: muse-cloud HTTP)
 *
 * 路由策略由 InferenceRouter 负责,Backend 只负责"被路由到后怎么做"。
 */
interface InferenceBackend {

    /** 此 Backend 代表的路径 */
    val path: InferencePath

    /** 是否当前可用(决定是否参与降级链) */
    val isAvailable: Boolean

    /** 执行推理 */
    suspend fun infer(request: InferenceRequest): InferenceResponse
}

/**
 * 推理不可用异常
 *
 * 当三路全部不可用(例如断网 + fast_path 加载失败 + cloud 未启用)时抛出
 */
class InferenceUnavailableException(message: String) : RuntimeException(message)
