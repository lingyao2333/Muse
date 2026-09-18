// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// OrchestrationPathBackend — 鸿元 AgentRun 编排(Phase C mock,Phase D 接工具调用)
//
// 当前 Phase C 行为:直接转发 input 给 HongyuanSDK.AgentRun(基座当前 echo mock)
// 未来:接工具调用 / 沙箱执行 / 多步规划(详见 .harness/docs/inference-routing.md §5)
//
// GAP-6:等鸿元 v45.4+ 暴露 HongyuanSDK_AgentRunWithTools C-ABI 后,
// 此处改为调 tools_json + max_steps,鸿元 agent 循环自动接管。
// 详见 docs/Hongyuan-CABI-gaps.md §缺口 6。
// Workaround grep 锚点: `GAP-6` 出现于此。

package com.muse.inference

import com.hongyuan.sdk.HongyuanSDK
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class OrchestrationPathBackend @Inject constructor() : InferenceBackend {

    override val path: InferencePath = InferencePath.ORCHESTRATION_PATH
    override val isAvailable: Boolean = true

    /**
     * 共享 SDK + Instance(agentRun 是 HongyuanInstance 的方法)
     */
    private val sdk: HongyuanSDK = HongyuanSDK("hongyuan-sdk")
    private val instance: com.hongyuan.sdk.HongyuanInstance = sdk.newInstance(
        apiKey = "phase-c-mock-key",
        baseURL = "https://api.openai.com/v1",
    )

    override suspend fun infer(request: InferenceRequest): InferenceResponse {
        val start = System.currentTimeMillis()

        // Phase C mock:直接调 AgentRun(基座返回 echo)
        // Phase D 升级:接工具调用列表 + 沙箱执行 + 多步规划
        // GAP-6:鸿元 v45.4+ 后替换为 AgentRunWithTools(input, tools_json, max_steps)
        val content: String = withContext(Dispatchers.IO) {
            instance.agentRun(request.input)
        }

        return InferenceResponse(
            path = path,
            content = content,
            tokensUsed = estimateTokens(request.input) + estimateTokens(content),
            inferenceTimeMs = System.currentTimeMillis() - start,
        )
    }

    private fun estimateTokens(text: String): Int {
        val chinese = text.count { it.code in 0x4E00..0x9FFF }
        val other = text.length - chinese
        return (chinese / 1.5).toInt() + (other / 4)
    }
}
