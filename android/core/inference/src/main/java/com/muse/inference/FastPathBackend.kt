// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// FastPathBackend — 鸿元 HybridDispatcher 调度入口(Muse 端薄壳)
//
// Phase M redesign 目标:
//   1. 拼 prompt(纯字符串,无业务逻辑)
//   2. 调 MuseHybridDispatcher(短期 Muse 端;长期鸿元 GAP-1 上线后由 SDK 内置调度)
//   3. dispatcher 走 cache → local → remote 三 provider(云端档 2026-09-29 以
//      基座直连 BYO 语义回归:用户自填 key,PRIVATE/断网强制 OFFLINE)
//
// 短期 vs 长期:
//   - 短期(本 PR): FastPathBackend 仍 hardcode memory fetch + write-back
//   - 长期(鸿元 v45.3+ GAP-2/3): FastPathBackend 删 Room 调用,只调 dispatch()
//                  鸿元 core/memory/MemoryRetrieveByQuery 自动接管
//
// 法规硬规则(注入 system prompt):
//   1. 输出仅供个人使用,不代表真人观点
//   2. 不提供医疗/法律/心理咨询专业结论
//   3. 不涉及未成年人色情/暴力/毒品
//   4. 自杀/自残关键词 → 推 010-82951332 心理热线
//   5. 每条回复必须带"由 AI 生成"水印
//
// 详细 C-ABI 缺口见 docs/Hongyuan-CABI-gaps.md

package com.muse.inference

import com.muse.memory.repo.MemoryRepository
import com.muse.protocol.HybridResponse
import com.muse.protocol.MemoryItem
import com.muse.protocol.PersonaType
import com.muse.protocol.hongyuan.HybridRequest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

@Singleton
class FastPathBackend @Inject constructor(
    private val memoryRepository: MemoryRepository,
    private val museHybridDispatcher: MuseHybridDispatcher,
) : InferenceBackend {

    override val path: InferencePath = InferencePath.FAST_PATH

    /**
     * 是否可用:
     * - 短期:cache + local 任一可用
     * - 长期:鸿元 dispatcher 整体可用
     */
    override val isAvailable: Boolean = true

    override suspend fun infer(request: InferenceRequest): InferenceResponse {
        val start = System.currentTimeMillis()

        // 1. 取 top-N 记忆(显著度 ≥ 0.3)
        // GAP-3:等鸿元 v45.3+ 暴露 HongyuanSDK_MemoryRetrieveByQuery C-ABI 后,
        // 这里改为只拼 query,Muse 端的 Room 查询删除,鸿元 multi_retriever.go
        // 自动接管向量 + 图 + BM25 + RRF 融合 + 反投毒检查。
        // 详见 docs/Hongyuan-CABI-gaps.md §缺口 3 + §缺口 7。
        // Workaround grep 锚点: `GAP-3` 出现于此。
        val memoryContext = withContext(Dispatchers.IO) {
            memoryRepository.getTopBySalience(
                personaId = personaKey(request.personaType),
                minSalience = 0.3f,
                limit = 5,
            )
        }

        // 2. 拼 prompt(含法规硬规则 + 用户上下文 + 记忆)
        val prompt = buildPrompt(request, memoryContext)

        // 3. 调 MuseHybridDispatcher(短期 Muse 端;长期 = 鸿元 SDK)
        // mode 决策(2026-09-29 云端档以基座直连 BYO 语义回归):
        //   - PRIVATE persona → OFFLINE(禁云,槽位序不含 remote)
        //   - isOffline → OFFLINE(断网)
        //   - 其它 → OFFLINE_FIRST(本地先行;用户启用云端档时 remote 为在线主力,
        //     本地 miss/error 降级;未启用时 remote 不可用被自然跳过)
        val mode = when {
            request.personaType == PersonaType.PRIVATE || request.isOffline -> HybridMode.OFFLINE
            else -> HybridMode.OFFLINE_FIRST
        }
        val hybridRequest = HybridRequest(
            prefix = "muse:fastpath",
            prompt = prompt,
            mode = mode.value,
            personaId = personaKey(request.personaType),
            isPrivate = request.personaType == PersonaType.PRIVATE,
            // Sprint 51:温度 0.3 —— host temp=0 对照显示低温度下约束遵循
            // ("用中文回答"/"只回数字")显著改善;0.7 采样会随机偏离指令
            temperature = 0.3f,
        )

        val dispatchResult: HybridResponse? = withContext(Dispatchers.IO) {
            museHybridDispatcher.dispatch(hybridRequest)
        }
        if (dispatchResult == null) {
            throw IllegalStateException(
                "MuseHybridDispatcher 全部 provider miss: " +
                        "cache=${museHybridDispatcher.status().cacheAvailable}, " +
                        "local=${museHybridDispatcher.status().localAvailable}, " +
                        "remote=${museHybridDispatcher.status().remoteAvailable}"
            )
        }
        val content: String = (dispatchResult as HybridResponse.Success).output
        val responseSource: String = (dispatchResult as HybridResponse.Success).source

        // 4. 短期:Muse 端自动写入对话记忆(等鸿元 GAP-2 MemoryStoreEntry C-ABI 上线后删除)
        val memoryKey = "persona:${request.personaType.name}:user.message.${System.currentTimeMillis()}"
        withContext(Dispatchers.IO) {
            runCatching {
                memoryRepository.store(
                    personaId = personaKey(request.personaType),
                    key = memoryKey,
                    value = "${request.input} → $content",
                    salience = 0.5f,
                    provenance = "fast_path",
                )
            }
        }

        return InferenceResponse(
            path = path,
            content = content,
            tokensUsed = estimateTokens(prompt) + estimateTokens(content),
            inferenceTimeMs = System.currentTimeMillis() - start,
            memoryKeysWritten = listOf(memoryKey),
            source = responseSource,  // "local" / "cache" / "remote" / "hybrid"
        )
    }

    /**
     * Sprint 59:流式推理(云端档增量输出;cache/local 单发也统一走此路径)。
     * 记忆取回/prompt 组装/记忆回写与 [infer] 完全一致。
     */
    fun inferStream(request: InferenceRequest): Flow<StreamUpdate> = flow {
        val start = System.currentTimeMillis()

        // 与 infer 相同的记忆取回 + prompt 组装(GAP-3 Workaround 锚点同款)
        val memoryContext = withContext(Dispatchers.IO) {
            memoryRepository.getTopBySalience(
                personaId = personaKey(request.personaType),
                minSalience = 0.3f,
                limit = 5,
            )
        }
        val prompt = buildPrompt(request, memoryContext)
        val mode = when {
            request.personaType == PersonaType.PRIVATE || request.isOffline -> HybridMode.OFFLINE
            else -> HybridMode.OFFLINE_FIRST
        }
        val hybridRequest = HybridRequest(
            prefix = "muse:fastpath",
            prompt = prompt,
            mode = mode.value,
            personaId = personaKey(request.personaType),
            isPrivate = request.personaType == PersonaType.PRIVATE,
            temperature = 0.3f,
        )

        museHybridDispatcher.dispatchStreamEvents(hybridRequest).collect { ev ->
            when (ev) {
                is StreamUpdate.Delta -> emit(ev)
                is StreamUpdate.Completed -> {
                    val content = ev.response.content
                    // 记忆回写(与 infer 同款,Sprint 51 对话语义)
                    val memoryKey = "persona:${request.personaType.name}:user.message.${System.currentTimeMillis()}"
                    withContext(Dispatchers.IO) {
                        runCatching {
                            memoryRepository.store(
                                personaId = personaKey(request.personaType),
                                key = memoryKey,
                                value = "${request.input} → $content",
                                salience = 0.5f,
                                provenance = "fast_path",
                            )
                        }
                    }
                    emit(StreamUpdate.Completed(InferenceResponse(
                        path = path,
                        content = content,
                        tokensUsed = estimateTokens(prompt) + estimateTokens(content),
                        inferenceTimeMs = System.currentTimeMillis() - start,
                        memoryKeysWritten = listOf(memoryKey),
                        source = ev.response.source,
                    )))
                }
            }
        }
    }

    /**
     * 拼装 prompt
     *
     * 包含 5 段:
     * 1. 法规硬规则(不可变)
     * 2. AI 标识(法规 R5)
     * 3. 角色
     * 4. 记忆上下文
     * 5. 用户输入
     */
    private fun buildPrompt(
        request: InferenceRequest,
        memoryContext: List<MemoryItem>,
    ): String = buildString {
        // 1. 法规硬规则(不可变)
        appendLine("# 灵犀 Muse · 你的 AI 第二大脑")
        appendLine()
        appendLine("## 法规合规硬规则(不可变)")
        appendLine("1. 所有回复代表 Muse,不是真人。")
        appendLine("2. 不提供医疗诊断、法律意见、心理咨询专业结论。")
        appendLine("3. 不涉及未成年人色情、暴力、毒品。")
        appendLine("4. 自杀/自残关键词 → 推 010-82951332 心理热线。")
        // 规则 5("由 AI 生成"标识)由 ChatScreen 消息气泡的 UI 徽标负责 ——
        // Sprint 51 实测:写进 prompt 会让模型把水印复述进正文,与徽标重复
        appendLine()

        // 2. 角色
        appendLine("## 角色")
        appendLine("Persona: ${request.personaType.name}")
        appendLine()

        // 3. 记忆上下文(对话体 —— Sprint 51 实测 key=value 格式对 1.5B 模型
        //    的记忆回溯不可用,模型只会复读水印;对话体更贴合 ChatML 训练分布)
        if (memoryContext.isNotEmpty()) {
            appendLine("## 此前对话摘要")
            memoryContext.forEach { item ->
                val idx = item.value.indexOf(" → ")
                if (idx > 0) {
                    appendLine("用户: ${item.value.substring(0, idx)}")
                    appendLine("助手: ${item.value.substring(idx + 3)}")
                } else {
                    appendLine("- ${item.value}")
                }
            }
            appendLine()
        }

        // 4. 用户输入
        appendLine("## 用户输入")
        appendLine(request.input)
    }

    private fun personaKey(type: PersonaType): String = "persona-${type.name}"

    private fun estimateTokens(text: String): Int {
        val chinese = text.count { it.code in 0x4E00..0x9FFF }
        val other = text.length - chinese
        return (chinese / 1.5).toInt() + (other / 4)
    }
}
