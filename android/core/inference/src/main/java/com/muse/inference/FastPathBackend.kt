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

import com.muse.local.MuseLocalProvider
import com.muse.memory.repo.MemoryRepository
import com.muse.memory.repo.MemoryScope
import com.muse.memory.repo.PersonaProfile
import com.muse.memory.repo.PersonaProfileStore
import com.muse.protocol.HybridResponse
import com.muse.protocol.MemoryItem
import com.muse.protocol.PersonaType
import com.muse.protocol.SensitiveTextGate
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
    private val personaProfileStore: PersonaProfileStore,
    private val museHybridDispatcher: MuseHybridDispatcher,
    private val sensitiveGate: SensitiveTextGate,
    private val localProvider: MuseLocalProvider,
) : InferenceBackend {

    /**
     * 语音附件在**决策之前**转写成文本。
     *
     * 为什么必须在这里、而不是等 MuseLocalProvider 收到请求再转:
     * 敏感门禁读到的是这段文本。若转写发生在 provider 内部,门禁检查的
     * 就是 "[用户附带了一段语音:N.N 秒]" 这个占位符 —— 用户用语音说出银行卡号
     * 就会绕过检查(云端档开启时还会外发)。**转写必须在门禁之前完成。**
     */
    private suspend fun resolveVoice(request: InferenceRequest): InferenceRequest {
        if (request.contentType != com.muse.protocol.ContentType.VOICE.ordinal) return request
        val uri = request.attachmentUri
        if (uri.isNullOrBlank()) return request
        val text = localProvider.transcribeVoice(uri) ?: return request
        return request.copy(input = text, contentType = 0, attachmentUri = null)
    }

    override val path: InferencePath = InferencePath.FAST_PATH

    /**
     * 是否可用:
     * - 短期:cache + local 任一可用
     * - 长期:鸿元 dispatcher 整体可用
     */
    override val isAvailable: Boolean = true

    /**
     * mode 决策的唯一入口 —— infer() 与 inferStream() 都走这里。
     *
     * 之前两条路径各写一份 mode 逻辑,导致只在 infer() 加了敏感门禁、
     * inferStream(实际走的路径)完全漏掉,等于门禁形同虚设。**单一入口防漏。**
     *
     * 敏感判定:文本命中隐私敏感词(密码/身份证等)时强制本地。这是基座
     * ruleEngine 的"隐私敏感词"规则结论 —— 它做的是路由决策,不是内容改写
     * (基座的 core/redact 真脱敏未导出 C-ABI,JNI 拿不到)。
     */
    private suspend fun decideMode(
        request: InferenceRequest,
        prompt: String,
    ): HybridMode {
        if (request.personaType == PersonaType.PRIVATE || request.isOffline) {
            return HybridMode.OFFLINE
        }
        val sensitive = sensitiveGate.check(prompt)
        if (sensitive.isSensitive) {
            android.util.Log.i("FastPathBackend", "敏感内容命中(${sensitive.reason}),强制本地")
            return HybridMode.OFFLINE
        }
        return HybridMode.OFFLINE_FIRST
    }

    override suspend fun infer(request: InferenceRequest): InferenceResponse {
        val start = System.currentTimeMillis()

        // 1. 取 top-N 记忆(显著度 ≥ 0.3)
        // GAP-3:等鸿元 v45.3+ 暴露 HongyuanSDK_MemoryRetrieveByQuery C-ABI 后,
        // 这里改为只拼 query,Muse 端的 Room 查询删除,鸿元 multi_retriever.go
        // 自动接管向量 + 图 + BM25 + RRF 融合 + 反投毒检查。
        // 详见 docs/Hongyuan-CABI-gaps.md §缺口 3 + §缺口 7。
        // Workaround grep 锚点: `GAP-3` 出现于此。
        // 语音先转写 —— 敏感门禁与 prompt 组装都必须在拿到真实文本之后
        val req = resolveVoice(request)
        // 记忆 4.1/4.2:按查询相关性检索(词重叠 + 有效显著度 + 反投毒/衰减过滤),
        // WORK/LIFE 额外读取 MASTER 共享记忆,PRIVATE 仅自身命名空间。
        // 记忆 4.1:同时消费 system: 命名空间(全局/跨人格规则与审计事实)。
        val memoryContext = withContext(Dispatchers.IO) {
            memoryRepository.searchRelevant(
                personaIds = MemoryScope.readPersonaIds(req.personaType),
                query = req.input,
                limit = 5,
                minSalience = 0.3f,
            )
        }
        val systemContext = withContext(Dispatchers.IO) {
            runCatching { memoryRepository.searchSystem(req.input, limit = 3) }.getOrDefault(emptyList())
        }
        val profile = withContext(Dispatchers.IO) { personaProfileStore.load(req.personaType) }

        // 2. 拼 prompt(含法规硬规则 + 人格画像 + 系统记忆 + 用户上下文 + 记忆)
        val prompt = buildPrompt(req, memoryContext, profile, systemContext)

        // 3. 调 MuseHybridDispatcher(短期 Muse 端;长期 = 鸿元 SDK)
        // mode 决策(2026-09-29 云端档以基座直连 BYO 语义回归):
        //   - PRIVATE persona → OFFLINE(禁云,槽位序不含 remote)
        //   - isOffline → OFFLINE(断网)
        //   - 其它 → OFFLINE_FIRST(本地先行;用户启用云端档时 remote 为在线主力,
        //     本地 miss/error 降级;未启用时 remote 不可用被自然跳过)
        val mode = decideMode(req, prompt)
        val hybridRequest = HybridRequest(
            prefix = "muse:fastpath",
            prompt = prompt,
            mode = mode.value,
            personaId = personaKey(req.personaType),
            isPrivate = req.personaType == PersonaType.PRIVATE,
            // 采集层附件透传:VOICE 时 MuseLocalProvider 会先做本地 ASR 再进 LLM
            contentType = req.contentType,
            attachmentUri = req.attachmentUri,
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

        // 4. 写入对话记忆(记忆 4.1:去重 + 启发式显著度 + 条数受控)
        val memoryKey = withContext(Dispatchers.IO) {
            runCatching {
                memoryRepository.storeConversationTurn(
                    personaId = personaKey(request.personaType),
                    personaTypeName = request.personaType.name,
                    userInput = request.input,
                    assistantOutput = content,
                )
            }.getOrNull()
        }

        return InferenceResponse(
            path = path,
            content = content,
            tokensUsed = estimateTokens(prompt) + estimateTokens(content),
            inferenceTimeMs = System.currentTimeMillis() - start,
            memoryKeysWritten = listOfNotNull(memoryKey),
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
        val req = resolveVoice(request)
        val memoryContext = withContext(Dispatchers.IO) {
            memoryRepository.searchRelevant(
                personaIds = MemoryScope.readPersonaIds(req.personaType),
                query = req.input,
                limit = 5,
                minSalience = 0.3f,
            )
        }
        val systemContext = withContext(Dispatchers.IO) {
            runCatching { memoryRepository.searchSystem(req.input, limit = 3) }.getOrDefault(emptyList())
        }
        val profile = withContext(Dispatchers.IO) { personaProfileStore.load(req.personaType) }
        val prompt = buildPrompt(req, memoryContext, profile, systemContext)
        val mode = decideMode(req, prompt)
        val hybridRequest = HybridRequest(
            prefix = "muse:fastpath",
            prompt = prompt,
            mode = mode.value,
            personaId = personaKey(request.personaType),
            isPrivate = request.personaType == PersonaType.PRIVATE,
            temperature = 0.3f,
            // 采集层附件:VOICE 时 MuseLocalProvider 会先做本地 ASR 再进 LLM。
            // 注意 inferStream 自己也构造 HybridRequest(不是复用 infer 的),
            // 两处都要传,否则流式路径拿不到附件。
            contentType = request.contentType,
            attachmentUri = request.attachmentUri,
        )

        museHybridDispatcher.dispatchStreamEvents(hybridRequest).collect { ev ->
            when (ev) {
                is StreamUpdate.Delta -> emit(ev)
                is StreamUpdate.Completed -> {
                    val content = ev.response.content
                    // 记忆回写(与 infer 同款,记忆 4.1 去重/显著度/条数受控)
                    val memoryKey = withContext(Dispatchers.IO) {
                        runCatching {
                            memoryRepository.storeConversationTurn(
                                personaId = personaKey(request.personaType),
                                personaTypeName = request.personaType.name,
                                userInput = request.input,
                                assistantOutput = content,
                            )
                        }.getOrNull()
                    }
                    emit(StreamUpdate.Completed(InferenceResponse(
                        path = path,
                        content = content,
                        tokensUsed = estimateTokens(prompt) + estimateTokens(content),
                        inferenceTimeMs = System.currentTimeMillis() - start,
                        memoryKeysWritten = listOfNotNull(memoryKey),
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
     *
     * 实现搬到 [MemoryPromptAssembly](格式可枚举:DIALOGUE 生产默认 /
     * KEY_VALUE Sprint 51 之前的旧格式 / FLAT_FACT 实验格式),
     * 让生产链路与端到端评测共用同一份实现。
     */
    private fun buildPrompt(
        request: InferenceRequest,
        memoryContext: List<MemoryItem>,
        personaProfile: PersonaProfile? = null,
        systemContext: List<MemoryItem> = emptyList(),
    ): String = MemoryPromptAssembly.build(
        personaType = request.personaType,
        userInput = request.input,
        memoryContext = memoryContext,
        personaProfile = personaProfile,
        systemContext = systemContext,
    )

    private fun personaKey(type: PersonaType): String = "persona-${type.name}"

    private fun estimateTokens(text: String): Int {
        val chinese = text.count { it.code in 0x4E00..0x9FFF }
        val other = text.length - chinese
        return (chinese / 1.5).toInt() + (other / 4)
    }
}
