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

        // 优先走单槽换入:当前挂的是聊天模型 + 视觉投影器,而 Qwen3.5 的 mmproj
        // 只吃图片不吃音频,拿它转写必然失败。必须把 ASR 那对文件换进来。
        val modelsDir = currentModelPath?.let { java.io.File(it).parentFile }
        val pack = AsrModelCatalog.DEFAULT
        if (modelsDir != null && pack.isInstalled(modelsDir)) {
            transcribeWithSwap(pack, uri, request.maxTokens.coerceAtMost(256))
                ?.let { return it }
            Log.w(TAG, "换入转写失败,退回下方原路径")
        }

        // 原路径:当前模型自带的投影器已经能吃音频(比如直接把 ASR 设成了常驻聊天模型)
        if (!llama.hasProjector()) {
            Log.w(TAG, "VOICE 请求但既无 ASR 包也无当前投影器,跳过转写")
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
        if (ok) {
            currentModelPath = modelPath
            loadSiblingProjector(modelPath)
        }
        ok
    }

    /** 当前已加载的主模型绝对路径;ASR 换入时需要它才知道该换回谁 */
    @Volatile
    private var currentModelPath: String? = null

    /**
     * 装载投影器。
     *
     * 查找顺序见顶层函数 [resolveProjectorFile]。
     */
    private fun loadSiblingProjector(modelPath: String, explicitProjectorName: String? = null) {
        try {
            val f = java.io.File(modelPath)
            val proj = resolveProjectorFile(f, explicitProjectorName)
            if (proj != null) {
                val r = llama.loadProjector(proj.absolutePath)
                Log.i(TAG, "投影器 ${proj.name} 装载=$r")
            } else {
                Log.i(TAG, "未找到投影器(${f.nameWithoutExtension}),按纯文本模型处理")
            }
        } catch (e: Exception) {
            Log.w(TAG, "投影器装载异常,忽略: ${e.message}")
        }
    }

    /** 内部:指定投影器名加载模型(换入路径用) */
    private suspend fun loadModelInternal(
        modelPath: String,
        nCtx: Int = 4096,
        projectorName: String? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        val ok = llama.loadModel(modelPath, nCtx = nCtx)
        _loadedState.value = ok
        if (ok) {
            currentModelPath = modelPath
            loadSiblingProjector(modelPath, projectorName)
        }
        ok
    }

    private suspend fun unloadInternal() = withContext(Dispatchers.IO) {
        llama.unload()
        _loadedState.value = false
    }

    /**
     * 找回聊天模型配对的投影器文件名,供换回时精确恢复。
     *
     * 与 [resolveProjectorFile] 同一套规则 —— ASR 换出后要能把视觉投影器装回去,
     * 若这里只认 `<stem>-mmproj.gguf`,按 URL 下载来的 `mmproj-<model>.gguf`
     * 就会在换回时丢掉,表现为"第一次能看图,发一次语音之后再也看不到图"。
     */
    private fun projectorNameFor(modelPath: String): String? =
        resolveProjectorFile(java.io.File(modelPath), explicitProjectorName = null)?.name

    private suspend fun restoreChatModel(chatPath: String, projectorName: String?): Boolean {
        // ⚠️ 必须先卸载再加载:nativeLoadModel 开头是 `if (g_model) return -2`。
        // 漏掉这次卸载就会拿 -2,表现为"换回耗时 49ms 且恢复=false"。
        unloadInternal()
        val ok = loadModelInternal(chatPath, nCtx = 4096, projectorName = projectorName)
        if (!ok) Log.e(TAG, "聊天模型恢复失败! 下次对话会走占位服务")
        return ok
    }

    /**
     * 语音路径的换入换出:单槽架构下把 ASR 模型换进来转写,写完再换回聊天模型。
     *
     * 为什么不做成"双模型常驻":常驻要 0.53 + 0.20 + 0.80 = **1.53GB**,
     * 超 owner 定的 1GB 红线;换入换出只多付几秒而常驻不变。
     * 实测一轮 0.8B 换入换出约 4.5 秒(emulator),真机 ARM 待复测。
     *
     * @return 转写文本;任一环节失败返回 null(调用方降级为纯文本回复)
     */
    suspend fun transcribeWithSwap(pack: AsrModelPack, uriString: String, maxTokens: Int = 256): String? {
        val path = localFileFor(uriString) ?: run {
            Log.w(TAG, "transcribeWithSwap: 音频文件解析失败")
            return null
        }
        val chatPath = currentModelPath
        if (chatPath == null) {
            Log.w(TAG, "transcribeWithSwap: 聊天模型未加载,无法在换出后恢复")
            return null
        }
        val modelsDir = java.io.File(chatPath).parentFile
        val asrModel = pack.modelPath(modelsDir)
        val asrProjPath = pack.projectorPath(modelsDir)
        if (asrProjPath == null || !java.io.File(asrProjPath).isFile) {
            Log.w(TAG, "ASR 投影器缺失:${pack.projectorFileName},语音不可用")
            return null
        }
        val chatProj = projectorNameFor(chatPath)

        // 换出聊天模型
        val tSwapOut = System.currentTimeMillis()
        unloadInternal()
        val swapOutMs = System.currentTimeMillis() - tSwapOut

        // 换入 ASR
        val tSwapIn = System.currentTimeMillis()
        val ok = loadModelInternal(asrModel, nCtx = 4096, projectorName = java.io.File(asrProjPath).name)
        if (!ok) {
            Log.e(TAG, "ASR 模型加载失败,尝试恢复聊天模型")
            restoreChatModel(chatPath, chatProj)
            return null
        }
        val swapInMs = System.currentTimeMillis() - tSwapIn

        // 转写
        val tAsr = System.currentTimeMillis()
        val raw = llama.transcribe(path, maxTokens)
        val asrMs = System.currentTimeMillis() - tAsr

        // 换回聊天模型(推理继续要用它,不能留着 ASR)
        val tBack = System.currentTimeMillis()
        val backOk = restoreChatModel(chatPath, chatProj)
        val backMs = System.currentTimeMillis() - tBack

        val text = llama.stripAsrEnvelope(raw)
        Log.i(
            TAG,
            "ASR 换出=${swapOutMs}ms 换入=${swapInMs}ms 转写=${asrMs}ms 换回=${backMs}ms 恢复=$backOk | " +
                "转写 ${raw.length}→${text.length} 字符: $text",
        )
        if (text.isBlank()) {
            Log.w(TAG, "ASR 转写为空 (raw=${raw.take(80)})")
            return null
        }
        return text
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

/**
 * 解析某个主模型该配哪个投影器文件;找不到返回 null。
 *
 * 查找顺序:
 *  ① [explicitProjectorName] 显式指定 —— ASR 包走这条。它发布名是
 *     `qwen3-asr-0.6b-q8_0.gguf` + `qwen3-asr-0.6b-mmproj.gguf`,
 *     去掉量化后缀才对得上,靠字符串约定猜早晚出错,所以由 AsrModelCatalog 声明。
 *  ② 本地约定 `<模型名去扩展名>-mmproj.gguf`。
 *  ③ 兜底:同目录里**唯一一个**非语音包的 mmproj 文件。
 *
 * ③ 是为"按 URL 下载投影器"准备的:上游发布名并不统一 —— lmstudio-community /
 * bartowski 发的是 `mmproj-<model>.gguf`(实测 197.7MiB 那个就是),而按 URL 下载后
 * 文件名由 URL 末段决定,拿不到 `<stem>-mmproj.gguf`。只在"恰好一个候选"时才用,
 * 避免和语音包投影器配错(两个候选时宁可不配,退化成纯文本模型)。
 *
 * 放在顶层且为 internal:纯文件规则,不碰 Android/llama,便于 JVM 单测直接覆盖
 * (见 ProjectorPairingTest)。
 */
internal fun resolveProjectorFile(
    modelFile: java.io.File,
    explicitProjectorName: String?,
): java.io.File? {
    val dir = modelFile.parentFile ?: return null
    fun usable(f: java.io.File): java.io.File? =
        f.takeIf { it.isFile && it.length() > 1024 }

    // ① 显式指定(ASR 包)
    if (explicitProjectorName != null) {
        return usable(java.io.File(dir, explicitProjectorName))
    }
    // ② 本地命名约定
    usable(java.io.File(dir, "${modelFile.nameWithoutExtension}-mmproj.gguf"))
        ?.let { return it }
    // ③ 同目录唯一一个非语音包的投影器
    val asrProjectors = AsrModelCatalog.list().mapNotNull { it.projectorFileName }.toSet()
    val candidates = dir.listFiles { f ->
        f.isFile && f.length() > 1024 &&
            f.name.contains("mmproj", ignoreCase = true) &&
            f.name !in asrProjectors
    }
    return candidates?.singleOrNull()
}
