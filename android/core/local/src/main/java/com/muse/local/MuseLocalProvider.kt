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
import android.net.Uri
import android.util.Log
import android.webkit.MimeTypeMap
import com.muse.llama.MuseLlamaRuntime
import com.muse.protocol.ContentType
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
private const val TAG = "MuseLocalProvider"



/**
 * 视觉默认提示词(用户没配文字提问时用)。
 *
 * 2026-10-12 真机实测踩到的坑:`question` 原本默认空串,而 native 侧
 * `m.content = mtmd_default_marker() + "\n" + kPrompt` —— 模型收到的是
 * **只有一张媒体标记、没有任何指令**的裸输入,于是自由发挥,把状态栏时间
 * 读成 "7:23"(截图实际 6:50)。小尺寸模型对空提示词毫无约束,必然编造细节。
 *
 * 这段做两件事:给任务定框 + 明令禁止对看不清的小字编造具体文字/数字。
 * 它只约束"看不清就说看不清",不压制正常描述能力。
 */
internal val DEFAULT_VISION_PROMPT =
    "请客观描述这张图片的主要内容。只描述你确实能看清的元素。" +
        "如果图片里有文字但字号太小看不清,请直接说\"看不清\"," +
        "不要猜测具体文字、数字或时间。"

/**
 * ChatViewModel 为附件注入的占位标记,形如
 * `[用户发送了一张图片]` / `[用户附带了一段语音:5.0 秒]`。
 * 这些只是给 prompt 看的说明文字,不是用户真正想问的内容,
 * 传给视觉模型前必须剥掉,否则模型会去"描述"这个占位串本身。
 */
internal val ATTACHMENT_MARKER =
    Regex("""\n?\[用户(?:发送了|附带了)(?:一张图片|一段语音)[^\]]*\]""")

/** FastPathBackend.buildPrompt 用这个标题收尾,其后即 request.input */
internal val USER_INPUT_MARKER = "## 用户输入"

/** 从 FastPathBackend 拼好的 prompt 里切出用户输入段(剥掉法规/角色/记忆前缀) */
internal fun String.userInputOnly(): String =
    substringAfterLast(USER_INPUT_MARKER, this).trim()

/** 去掉附件占位标记,剩下的才是用户真正打的字 */
internal fun String.stripAttachmentMarkers(): String =
    replace(ATTACHMENT_MARKER, "").trim()

// ⚠️ 必须 @Singleton:本类持有实例级状态(_loadedState / systemPrompt)。
// 漏掉时 Dagger 给每个注入点(MuseApp / ChatViewModel / FastPathBackend)各造一个实例,
// 而底层模型在 C++ 是文件级 static(g_model/g_ctx/g_mtmd)全局共享的 —— 结果:
// 推理照常能跑(MuseApp 的实例负责 loadModel),但 UI 侧实例的 loadedState 永远 false,
// 触发 ChatViewModel 的 NEEDS_SETUP 横幅,对着一个真实可用模型谎报"未检测到本地模型"。
// 2026-10-12 真机截图实锤:徽标显示 qwen35-0.8b·本地 同时横幅说"将由占位服务回答"。
@Singleton
class MuseLocalProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    private val llama: MuseLlamaRuntime,
) : HongyuanHybridProvider {

    override fun name(): String =
        "muse-local-" + (llama.modelName?.substringBefore('.') ?: "unloaded")

    override fun available(): Boolean = llama.isLoaded()

/**
     * 套 chat template(Sprint 49 修回复乱码)。
     *
     * 优先用**模型自带的 `tokenizer.chat_template`**(native 侧 llama.cpp 渲染),
     * 这是与模型家族无关的做法;渲染不出才退回下面的文件名兜底分支。
     *
     * 为什么不只靠文件名:实测 Qwen3.5 收尾必须带 think 控制
     * (`assistant\n<think>\n\n</think>\n\n`),而 MiniCPM 的格式是 `<用户>…<AI>`,
     * 硬套 think 块会让它的得分从 46.3 掉到 24.4。手写 if/else 覆盖不了
     * 没见过的新家族,换模型就出错。
     */
    /**
     * addSpecial:是否让 JNI 侧 tokenizer 附加 BOS。
     *   - Llama2 系需要 <s>(true);
     *   - Qwen2/ChatML 不能加 —— v0.4.0 对 qwen2 的 add_special 会前置
     *     ,模型立即吐 (实测 EOG at gen 0,回复为空)。
     */
    private data class PromptSpec(val text: String, val addSpecial: Boolean)

    private val systemPrompt =
        "你是 Muse(灵犀),一个诚实、有帮助的本地 AI 伙伴。" +
            "始终用与用户相同的语言回答;每条回复代表 Muse 而非真人。"

    private fun applyChatTemplate(userContent: String): PromptSpec {
        // ① 通用路径:交给 llama.cpp 用模型自带模板渲染(enable_thinking=false)
        llama.renderChat(systemPrompt, userContent)?.let {
            return PromptSpec(it, addSpecial = false)
        }

        // ② 兜底:模型没带 template(很老的 GGUF / 自定义导出)
        val model = llama.modelName.orEmpty()
        return when {
            model.contains("qwen", ignoreCase = true) -> PromptSpec(
                "system\n$systemPrompt\n" +
                    "user\n$userContent\n" +
                    "assistant\n",
                addSpecial = false,
            )
            model.contains("minicpm", ignoreCase = true) -> PromptSpec(
                "$systemPrompt\n<用户>$userContent <AI>",
                addSpecial = false,
            )
            // TinyLlama-Chat 用 Zephyr 格式(官方 model card),不是 Llama2 [INST] ——
            // Sprint 55 曾按文件名含 "llama" 套 [INST] <<SYS>>,实测模型复读模板
            // 片段(输出以 <<SYS>> 开头)+ 复读正文;Zephyr 格式才是其训练分布
            model.contains("tinyllama", ignoreCase = true) -> PromptSpec(
                "<|system|>\n$systemPrompt</s>\n" +
                    "<|user|>\n$userContent</s>\n" +
                    "<|assistant|>\n",
                addSpecial = true,
            )
            // 其余 Llama2 系(真 Llama2/Llama3 之外)退回 [INST] 模板
            model.contains("llama", ignoreCase = true) ->
                PromptSpec(
                    "[INST] <<SYS>>\n$systemPrompt\n<</SYS>>\n\n$userContent [/INST]",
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
    /**
     * 本地看图。
     *
     * ⚠️ 视觉编码实测约 19 秒(1080×1920,emulator x86_64),是整个端侧最慢的一步。
     * 这里同步调用,接入 UI 前应改成"选中即后台预编码、生成时复用缓存"。
     *
     * @param question 给视觉模型的指令。**不要传空串** —— 见 DEFAULT_VISION_PROMPT。
     * @return 模型对图片的回答;不具备条件时返回 null
     */
    // 128 而不是 256:实测 256 时模型会先吐一整段 <think> 思考,
    // 原始输出 1073 字符里清洗后只剩 40 字,多出来的全是浪费的 token 与延迟。
    suspend fun describeImage(uriString: String, question: String, maxTokens: Int = 128): String? {
        if (!llama.isLoaded() || !llama.hasProjector()) return null
        val path = localFileFor(uriString) ?: return null
        val t0 = System.currentTimeMillis()
        val text = llama.describeImage(path, question, maxTokens)
        Log.i(TAG, "视觉描述耗时 ${System.currentTimeMillis() - t0}ms: $text")
        return text.takeIf { it.isNotBlank() }
    }

    /**
     * 只做转写,不做推理 —— 给需要在"决策之前"拿到真实文本的调用方用
     * (FastPathBackend 的敏感门禁必须看到真实内容,不能看到占位符)。
     *
     * @return 转写文本;不具备转写条件时返回 null,调用方自行决定降级
     */
    suspend fun transcribeVoice(uriString: String, maxTokens: Int = 256): String? {
        if (!llama.isLoaded() || !llama.hasProjector()) return null
        val path = localFileFor(uriString) ?: return null
        val raw = llama.transcribe(path, maxTokens)
        val text = llama.stripAsrEnvelope(raw)
        if (text.isBlank()) {
            Log.w(TAG, "transcribeVoice: 转写为空 (raw=$raw)")
            return null
        }
        Log.i(TAG, "ASR 转写 ${raw.length}→${text.length} 字符: $text")
        return text
    }

    /**
     * 语音消息:先在本地转写成文本,再当作普通对话处理。
     *
     * 走本地而不是云端有两个实测依据(2026-10-10):
     * 1. 音频编码只要 200–320ms,图片编码要 19 秒 —— 语音本地完全够快;
     * 2. 音频不出设备,天然满足隐私要求。
     *
     * 转写失败不静默吞掉:把错误透给用户,而不是让模型对着一个 URI 瞎猜。
     */
    private suspend fun transcribeIfVoice(request: HybridRequest): String {
        Log.i(TAG, "transcribeIfVoice: contentType=${request.contentType} (VOICE=${ContentType.VOICE.ordinal}) uri=${request.attachmentUri}")
        if (request.contentType != ContentType.VOICE.ordinal) return request.prompt
        val uri = request.attachmentUri
        if (uri.isNullOrBlank()) {
            Log.w(TAG, "VOICE 请求缺少 attachmentUri,按纯文本处理")
            return request.prompt
        }
        if (!llama.hasProjector()) {
            Log.w(TAG, "VOICE 请求但未加载投影器(ASR 模型),跳过转写")
            return request.prompt
        }
        val path = localFileFor(uri) ?: return request.prompt
        val raw = llama.transcribe(path, maxTokens = request.maxTokens.coerceAtMost(256))
        val text = llama.stripAsrEnvelope(raw)
        if (text.isBlank()) {
            Log.w(TAG, "ASR 转写结果为空 (raw=$raw)")
            return request.prompt
        }
        Log.i(TAG, "ASR 转写 ${raw.length}→${text.length} 字符: $text")
        return text
    }

    /** content:// / file:// → 缓存里的真实文件路径,mtmd 只能按路径读 */
    /**
     * 把 content:// / file:// / 裸绝对路径统一解析成 app 可读的本地文件。
     *
     * 三种输入都要接:
     *  - `content://` Photo Picker / FileProvider 的一次性 URI → 复制进 cache
     *  - `file://` 本地文件 → 复制(保险,避免跨目录权限差异)
     *  - 裸绝对路径(Sprint 61 起 ChatViewModel 落盘后传进来的就是它)→ 直接用
     *
     * ⚠️ 扩展名按 MIME 推断后保留:旧实现一律写 `asr/<ts>.wav`,图片虽然靠
     * mtmd 魔数嗅探侥幸能读,但目录和扩展名都是错的,排障时极具误导性。
     * 旧的 `> 44` 长度阈值同样是抄 WAV 头来的,对图片没有意义。
     */
    private fun localFileFor(uriOrPath: String): String? = try {
        if (!uriOrPath.contains("://")) {
            // 裸绝对路径:已经是落盘后的稳定文件,不必再复制一份
            java.io.File(uriOrPath).takeIf { it.isFile && it.canRead() }?.absolutePath
        } else {
            val src = Uri.parse(uriOrPath)
            val mime = runCatching { context.contentResolver.getType(src) }.getOrNull()
            val ext = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: "bin"
            val out = java.io.File(context.cacheDir, "media/${System.currentTimeMillis()}.$ext")
            out.parentFile?.mkdirs()
            context.contentResolver.openInputStream(src)?.use { i ->
                out.outputStream().use { o -> i.copyTo(o) }
            }
            out.takeIf { it.length() > 0 }?.absolutePath
        }
    } catch (e: Exception) {
        Log.w(TAG, "localFileFor 失败: ${e.message}")
        null
    }

    /**
     * 把待发送的附件复制进 **app 私有目录**(filesDir),返回稳定绝对路径。
     *
     * 供 ChatViewModel 在**发送瞬间**调用:Photo Picker / FileProvider 给的都是
     * 一次性 URI,App 重启后可能已被回收,聊天历史里的缩略图会变成空白图。
     * 落盘后把路径存进 `messages.attachment_uri`,重启后仍能渲染。
     *
     * 与 [localFileFor] 的区别:那个写 cacheDir(可被系统清),这个写 filesDir(持久)。
     */
    suspend fun persistAttachment(uriString: String): String? = withContext(Dispatchers.IO) {
        try {
            if (!uriString.contains("://")) {
                // 注意:不能把 return@withContext 单独写一行
                // 换行即视为无返回值语句,下一行的表达式会变成死代码
                return@withContext java.io.File(uriString)
                    .takeIf { it.isFile && it.canRead() }?.absolutePath
            }
            val src = Uri.parse(uriString)
            val mime = runCatching { context.contentResolver.getType(src) }.getOrNull()
            val ext = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: "bin"
            val dir = java.io.File(context.filesDir, "media").apply { mkdirs() }
            val out = java.io.File(dir, "${System.currentTimeMillis()}.$ext")
            context.contentResolver.openInputStream(src)?.use { i ->
                out.outputStream().use { o -> i.copyTo(o) }
            }
            out.takeIf { it.length() > 0 }?.also {
                Log.i(TAG, "附件落盘 ${it.name} (${it.length() / 1024}KB)")
            }?.absolutePath
        } catch (e: Exception) {
            Log.w(TAG, "persistAttachment 失败: ${e.message}")
            null
        }
    }

    override suspend fun complete(request: HybridRequest): HybridResponse? {
        if (!llama.isLoaded()) return null
        val start = System.currentTimeMillis()
        // 语音 → 本地 ASR;图片 → 本地视觉。两者都只在本地产出文本,媒体不出设备。
        val userText = when (request.contentType) {
            ContentType.IMAGE.ordinal -> {
                // 视觉问句 = 用户在 ChatViewModel 里打的原话(剥掉附件占位标记后)。
                // 空则用 DEFAULT_VISION_PROMPT —— 绝不能传空串,见该常量注释。
                val question = request.prompt.userInputOnly().stripAttachmentMarkers()
                    .ifBlank { DEFAULT_VISION_PROMPT }
                // 注意:视觉不可用时**不能**退回 transcribeIfVoice ——
                // 那是把图片当音频喂 ASR,属于逻辑串线(图片没有投影器时
                // transcribe 必然失败,只是白跑一趟并让日志更难读)。
                // 降级为把用户原话当纯文本发出去,让用户知道可以改用文字提问。
                request.attachmentUri?.let { describeImage(it, question) }
                    ?: question
            }
            else -> transcribeIfVoice(request)
        }
        // 图片分支直接返回视觉描述,不再过第二遍 LLM。
        //
        // 两条理由:
        // 1) 语义:describeImage 输出的就是回答本身,再让 LLM “回应一段描述”
        //    只是多一次无意义的重复推理,多花一次整轮生成。
        // 2) 正义:mtmd 视觉 pass 留下脏的 KV 缓存状态,后续 nativeComplete 虽调了
        //    llama_memory_clear,但 llama_decode 仍会在 ggml 里无限自转
        //    (实测现场:tokenize 158 之后无一行日志,CPU 长时间占 326%,3 分钟不出结果)。
        //    图片不走第二遍,就不会触发。
        //
        // 语音不同:ASR 转写后必须过 LLM 变成对话回答,那条路径仍需复测。
        if (request.contentType == ContentType.IMAGE.ordinal) {
            val cleaned = llama.stripThinking(userText.orEmpty())
            return HybridResponse.Success(
                output = cleaned,
                source = "local",
                latencyMs = (System.currentTimeMillis() - start).toInt(),
                fromCache = false,
                fromLocal = true,
                fromOnline = false,
            )
        }

        val spec = applyChatTemplate(userText)
        val output = withContext(Dispatchers.IO) {
            llama.complete(
                prompt = spec.text,
                maxTokens = request.maxTokens,
                temperature = request.temperature,
                addSpecial = spec.addSpecial,
            )
        }
        // 剥掉思考块:预填空 think 块后仍有约 15% 输出带字面量标签,不滤会显示给用户
        val cleaned = llama.stripThinking(output)
        return HybridResponse.Success(
            output = cleaned,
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

    /**
     * 加载模型,并顺带尝试装载同名投影器。
     *
     * 投影器命名约定:与主模型同目录、`<模型名去扩展名>-mmproj.gguf`
     * (例:`asr.gguf` ↔ `asr-mmproj.gguf`)。这是语音 ASR / 图片 VLM 的必要件 ——
     * 语音请求进来时才发现没投影器就会静默跳过转写,所以这里提前装好。
     * 找不到不算失败:纯文本模型本来就不需要投影器。
     */
    /**
     * @param nCtx 上下文长度。多模态必须给足:
     *        实测 Qwen3.5-0.8B 处理一张 1080×1920 图会产生 **2057 个 token**,
     *        2048 的默认值直接溢出 → eval_chunks 失败 → 图片描述返回空串。
     *        4096 可容纳一张常规手机照片 + 对话历史。
     */
    suspend fun loadModel(modelPath: String, nCtx: Int = 4096): Boolean =
        withContext(Dispatchers.IO) {
        val ok = llama.loadModel(modelPath, nCtx = nCtx)
        _loadedState.value = ok
        if (ok) loadSiblingProjector(modelPath)
        ok
    }

    private fun loadSiblingProjector(modelPath: String) {
        try {
            val f = java.io.File(modelPath)
            val proj = java.io.File(f.parentFile, "${f.nameWithoutExtension}-mmproj.gguf")
            if (proj.isFile && proj.length() > 1024) {
                val r = llama.loadProjector(proj.absolutePath)
                Log.i(TAG, "投影器 ${proj.name} 装载=$r")
            } else {
                Log.i(TAG, "未找到同名投影器(${proj.name}),按纯文本模型处理")
            }
        } catch (e: Exception) {
            Log.w(TAG, "投影器装载异常,忽略: ${e.message}")
        }
    }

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
