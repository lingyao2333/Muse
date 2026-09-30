// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseLocalProvider — 鸿元 HybridDispatcher local Provider 实现
//
// 背景:鸿元 SDK HybridDispatcher 调度 cache→local→remote 三级。
//       local 由 Muse 端用 llama.cpp + Qwen3.8 GGUF 实装。
//       等鸿元 v45.3+ `RegisterHybridDispatcher` C-ABI 上线后,
//       本类通过 c-abi 注入到鸿元 dispatcher(GAP-1)。
//
// 短期(Muse 内部):FastPathBackend 直接调 complete()/isLoaded()。
// 长期(鸿元 C-ABI 扩容后):MuseHybridDispatcher 持有三个 provider 实例,
//                              FastPathBackend 只调 hybridComplete(mode)。

package com.muse.local

import android.content.Context
import com.muse.llama.MuseLlamaRuntime
import com.muse.protocol.HybridResponse
import com.muse.protocol.hongyuan.HongyuanHybridProvider
import com.muse.protocol.hongyuan.HybridRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * 鸿元 local provider — Muse 端实现
 *
 * 推理后端:MuseLlamaRuntime(llama.cpp v0.4.0 + Qwen3.8 GGUF)
 *
 * 法规约束(强制):
 * - 始终可用(在 GGUF 加载后)
 * - PRIVATE persona 永远只走 local(强制禁云)— 鸿元 dispatcher 走 mode=Offline
 */
@Singleton
class MuseLocalProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    private val llama: MuseLlamaRuntime,
) : HongyuanHybridProvider {

    override fun name(): String =
        "muse-local-" + (llama.modelName?.substringBefore('.') ?: "unloaded")

    override fun available(): Boolean = llama.isLoaded()

    /**
     * 按已加载模型套 chat template(Sprint 49 修回复乱码):
     * FastPathBackend 拼的 prompt 是"规则+记忆+用户输入"的文档体,直接裸喂
     * instruct 模型会输出乱码 —— 必须包进模型训练时的对话格式。
     * 模型名来自 GGUF 文件名(llama.modelName),未知模型退回裸 prompt。
     */
    /**
     * addSpecial:是否让 JNI 侧 tokenizer 附加 BOS。
     *   - Llama2 系需要 <s>(true);
     *   - Qwen2/ChatML 不能加 —— v0.4.0 对 qwen2 的 add_special 会前置
     *     <|endoftext|>,模型立即吐 <|im_end|>(实测 EOG at gen 0,回复为空)。
     */
    private data class PromptSpec(val text: String, val addSpecial: Boolean)

    private fun applyChatTemplate(userContent: String): PromptSpec {
        val model = llama.modelName.orEmpty()
        val sys = "你是 Muse(灵犀),一个诚实、有帮助的本地 AI 伙伴。" +
            "始终用与用户相同的语言回答;每条回复代表 Muse 而非真人。"
        return when {
            model.contains("qwen", ignoreCase = true) -> PromptSpec(
                "<|im_start|>system\n$sys<|im_end|>\n" +
                    "<|im_start|>user\n$userContent<|im_end|>\n" +
                    "<|im_start|>assistant\n",
                addSpecial = false,
            )
            model.contains("minicpm", ignoreCase = true) -> PromptSpec(
                "$sys\n<用户>$userContent <AI>",
                addSpecial = false,
            )
            // TinyLlama-Chat 用 Zephyr 格式(官方 model card),不是 Llama2 [INST] ——
            // Sprint 55 曾按文件名含 "llama" 套 [INST] <<SYS>>,实测模型复读模板
            // 片段(输出以 <<SYS>> 开头)+ 复读正文;Zephyr 格式才是其训练分布
            model.contains("tinyllama", ignoreCase = true) -> PromptSpec(
                "<|system|>\n$sys</s>\n" +
                    "<|user|>\n$userContent</s>\n" +
                    "<|assistant|>\n",
                addSpecial = true,
            )
            // 其余 Llama2 系(真 Llama2/Llama3 之外)退回 [INST] 模板
            model.contains("llama", ignoreCase = true) ->
                PromptSpec(
                    "[INST] <<SYS>>\n$sys\n<</SYS>>\n\n$userContent [/INST]",
                    addSpecial = true,
                )
            else -> PromptSpec(userContent, addSpecial = true)
        }
    }

    /**
     * 鸿元 dispatcher 调的真实推理入口
     *
     * @return HybridResponse with source="local" / fromLocal=true
     */
    override suspend fun complete(request: HybridRequest): HybridResponse? {
        if (!llama.isLoaded()) return null
        val start = System.currentTimeMillis()
        val spec = applyChatTemplate(request.prompt)
        val output = withContext(Dispatchers.IO) {
            llama.complete(
                prompt = spec.text,
                maxTokens = request.maxTokens,
                temperature = request.temperature,
                addSpecial = spec.addSpecial,
            )
        }
        return HybridResponse.Success(
            output = output,
            source = "local",
            latencyMs = (System.currentTimeMillis() - start).toInt(),
            fromCache = false,
            fromLocal = true,
            fromOnline = false,
        )
    }

    // ====== 以下方法保留 Phase F 兼容(FastPathBackend 直接调) ======

    /** Sprint 58:加载态响应式流(横幅/设置页"当前加载"行用;init/loadModel/unload 维护) */
    private val _loadedState = kotlinx.coroutines.flow.MutableStateFlow(false)
    val loadedState: kotlinx.coroutines.flow.StateFlow<Boolean> = _loadedState.asStateFlow()

    suspend fun init() {
        withContext(Dispatchers.IO) { llama.init() }
    }

    suspend fun loadModel(modelPath: String): Boolean =
        withContext(Dispatchers.IO) { llama.loadModel(modelPath).also { _loadedState.value = it } }

    /**
     * 旧 API 兼容(返回原始字符串,FastPathBackend 短路径还在用)
     */
    suspend fun complete(prompt: String, maxTokens: Int = 512, temperature: Float = 0.7f): String =
        withContext(Dispatchers.IO) { llama.complete(prompt, maxTokens, temperature) }

    fun isLoaded(): Boolean = llama.isLoaded()

    suspend fun unload() {
        withContext(Dispatchers.IO) {
            llama.unload()
            _loadedState.value = false
        }
    }

    fun defaultModelPath(): String = "${context.filesDir.absolutePath}/models/${LocalModelManager.DEFAULT_MODEL_NAME}"
}
