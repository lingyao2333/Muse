// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// StreamUpdate — 流式推理事件(Sprint 59,C4 云端流式)

package com.muse.inference

import kotlinx.coroutines.flow.Flow

/**
 * 支持流式输出的 provider 可选能力。
 * dispatcher 按 `provider is StreamCapableProvider` 判定;不可用或失败时
 * 自动回退 provider.complete() 单发。
 */
interface StreamCapableProvider {
    /**
     * 增量输出流(每个元素 = 一个文本增量)。
     * 契约:
     *  - 异常 = 本次流式失败(dispatcher 降级下一 provider 或终止)
     *  - 正常结束 = 流结束(调用方持有已收集的全文)
     *  - 实现须在 IO 调度器上执行(flowOn / withContext)
     */
    fun streamChunks(request: com.muse.protocol.hongyuan.HybridRequest): Flow<String>
}

/**
 * 流式事件:
 *  - [Delta]:文本增量(UI 追加渲染)
 *  - [Completed]:推理完成(response.output = 权威全文,含 path/source/耗时,
 *    供记忆回写 + 气泡角标 + 落库)
 */
sealed class StreamUpdate {
    data class Delta(val text: String) : StreamUpdate()
    data class Completed(val response: InferenceResponse) : StreamUpdate()
}

