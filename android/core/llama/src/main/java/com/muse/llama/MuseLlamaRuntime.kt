// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseLlamaRuntime — Kotlin 高级 API 包装 Phase F JNI 桥
// Phase F 实装:llama.cpp v0.4.0 本地推理
//
// 设计:
//   - init: 进程一次,加载 CPU backend + llama_backend_init
//   - loadModel(path): 加载 GGUF 模型到内存
//   - complete(prompt): 同步阻塞推理(调用方应在 IO 线程)
//   - unload: 释放 context + model
//   - shutdown: 释放 backend

package com.muse.llama

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Muse 本地推理引擎(llama.cpp v0.4.0 JNI 桥)
 *
 * 重要:必须先 [init],然后 [loadModel],最后才能 [complete]。
 * [unload] 和 [shutdown] 释放资源。
 */
class MuseLlamaRuntime {

    @Volatile
    private var loaded: Boolean = false

    /** 已加载模型的文件名(如 qwen2.5-1.5b-instruct-q4_k_m.gguf;chat template 选择用) */
    @Volatile
    var modelName: String? = null
        private set

    /**
     * 进程级初始化(可重复调用,nativeInit 内部对已初始化的情况是 no-op)
     *
     * 加载 CPU backend + llama_backend_init
     */
    suspend fun init() {
        withContext(Dispatchers.IO) {
            nativeInit()
            backendReady = true
        }
    }

    /**
     * native 侧后端是否已初始化。
     *
     * 必须跟 [unload] 一起维护:nativeUnload 会 `llama_backend_free()` 并把
     * native 的 g_inited 置 false,而 nativeLoadModel 开头就是
     * `if (!g_inited) return -1`。不跟踪这个状态,"卸载后再加载"会静默失败。
     */
    @Volatile
    private var backendReady = false

    /**
     * 加载 GGUF 模型
     *
     * @param modelPath 绝对路径(如 /data/data/com.muse.app/files/models/tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf)
     * @param nCtx 上下文长度(默认 2048;4096 占用更多 RAM)
     * @param nThreads CPU 线程数(默认 4;arm64 设备 2-4 核建议 4)
     * @return true=成功 false=失败
     */
    suspend fun loadModel(
        modelPath: String,
        nCtx: Int = 2048,
        nThreads: Int = 4,
    ): Boolean = withContext(Dispatchers.IO) {
        // 换模型 = 换 template + 换投影器,两样都要重新探测
        thinkingTagsCache = null
        projectorName = null
        // ⚠️ unload() 会连后端一起拆(llama_backend_free + g_inited=false),
        // 而 nativeLoadModel 开头是 `if (!g_inited) return -1`。原来只在进程启动时
        // init 一次,单次卸载只发生在退出,所以这个洞一直没人碰到;
        // 单槽换入换出(语音时把 ASR 换进来)第一次让"卸载后再加载"成为常规路径,
        // 不补这一下会直接拿到 -1、表现为"ASR 模型加载失败"。
        if (!backendReady) nativeInit()
        val result = nativeLoadModel(modelPath, nCtx, nThreads)
        loaded = (result == 0)
        if (loaded) modelName = modelPath.substringAfterLast('/')
        loaded
    }

    /**
     * 同步生成
     *
     * @param prompt 完整 prompt(含 chat template 后的内容)
     * @param maxTokens 最大生成 token 数(默认 512)
     * @param temperature 温度 0.0~2.0(默认 0.7)
     * @return 生成的文本(空字符串 = 错误)
     */
    suspend fun complete(
        prompt: String,
        maxTokens: Int = 512,
        temperature: Float = 0.7f,
        addSpecial: Boolean = true,
    ): String = withContext(Dispatchers.IO) {
        if (!loaded) {
            throw IllegalStateException("MuseLlamaRuntime: 模型未加载,请先调 loadModel()")
        }
        nativeComplete(prompt, maxTokens, temperature, addSpecial)
    }

    /**
     * 释放模型 + context **以及后端**
     *
     * ⚠️ 这里曾经写着"不释放 backend(可再次 loadModel)"——与实现相反。
     * nativeUnload 会 `llama_backend_free()` 并把 g_inited 置 false,而
     * nativeLoadModel 开头是 `if (!g_inited) return -1`。
     * 原来只在进程退出时 unload 一次,所以这条错误注释一直没造成后果;
     * 单槽换入换出让"卸载后再加载"成了常规路径,必须由 [loadModel] 自己补 init。
     * 现在 backendReady 会在此置 false,loadModel 见到 false 会重新 nativeInit。
     */
    suspend fun unload() {
        withContext(Dispatchers.IO) {
            nativeUnload()
            thinkingTagsCache = null
            projectorName = null
        }
        loaded = false
        modelName = null
        backendReady = false
    }

    /**
     * 检查模型是否已加载
     */
    fun isLoaded(): Boolean = loaded

    // === 通用 chat template(与模型家族无关) ===

    /** 思考标签缓存;换模型后必须失效(见 [loadModel]) */
    @Volatile
    private var thinkingTagsCache: List<String>? = null

    /** 已载入的投影器文件名;null = 还没装 */
    @Volatile
    var projectorName: String? = null
        private set

    /**
     * 模型自带的 template 是否声明了"思考"开关(如 Qwen3.5 的 enable_thinking)。
     * 由 native 侧渲染对比探测,不靠模型文件名判断。
     */
    fun supportsThinking(): Boolean = loaded && nativeSupportsThinking()

    /**
     * 用模型自带的 `tokenizer.chat_template` 渲染 prompt。
     *
     * 这是**与模型无关**的做法:各家族的对话格式与 generation prompt 都不同
     * (Qwen3.5 收尾 `assistant\n<think>…`,MiniCPM 是 `<用户>…<AI>`),
     * 手写 if/else 只能覆盖见过的家族,换模型就错。
     *
     * @return 渲染后的 prompt;模型无 template 或渲染失败返回 null,
     *         调用方应退回兜底模板
     */
    fun renderChat(systemMsg: String?, userMsg: String): String? {
        if (!loaded) return null
        val out = nativeRenderChat(systemMsg ?: "", userMsg)
        return out.ifEmpty { null }
    }

    /** 思考块标签(如 `<think>` / `</think>`),供 [stripThinking] 使用 */
    fun thinkingTags(): List<String> {
        if (!loaded) return emptyList()
        return thinkingTagsCache ?: nativeThinkingTags().toList().also {
            thinkingTagsCache = it
        }
    }

    /**
     * 从生成结果里剥掉思考块。
     *
     * 即便 prompt 预填了空 think 块,实测仍有 15% 的输出带字面量 think 标签,
     * 不过滤会直接显示给用户。
     */
    fun stripThinking(text: String): String {
        if (text.isEmpty()) return text
        val tags = thinkingTags()
        if (tags.isEmpty()) return text
        var s = text
        for (tag in tags.reversed()) s = s.replace(tag, "")
        return s.replace(Regex("\n{3,}"), "\n\n").trimStart('\n')
    }

    /**
     * 载入多模态投影器(mmproj)。
     *
     * 语音 ASR 与图片 VLM 都是"主模型 + 投影器"两个独立 GGUF:
     * 主模型换成 Qwen3-ASR-0.6B,投影器用同系列的 mmproj。
     * 换模型时投影器必须跟着换,否则 embedding 维度对不上。
     */
    fun loadProjector(projectorPath: String): Boolean {
        if (!loaded) return false
        val ok = nativeLoadProjector(projectorPath) == 0
        if (ok) projectorName = projectorPath.substringAfterLast('/')
        return ok
    }

    /** 投影器是否已就绪 */
    fun hasProjector(): Boolean = projectorName != null

    /**
     * 本地把音频转写成文字。
     *
     * 走本地而不是云端有两个实测依据:
     * 1. 音频编码只要 200–320ms,而图片编码要 19 秒 —— 语音本地完全够快;
     * 2. 音频不出设备,天然满足隐私要求。
     *
     * @param audioPath WAV 路径。**必须 PCM WAV** —— mtmd 音频路径不解 AAC,
     *        MediaRecorder 出的 m4a 会直接报 "failed to decode buffer"。
     * @return 转写文本;失败返回空串
     */
    fun transcribe(audioPath: String, maxTokens: Int = 256): String {
        if (!loaded || !hasProjector()) return ""
        return nativeTranscribe(audioPath, maxTokens)
    }

    /**
     * 本地看图并回答问题。
     *
     * 与 [transcribe] 共用同一条 mtmd 通路 —— mtmd 按 magic bytes 自动识别
     * 图片还是音频,所以这里只是换一个用户指令。
     *
     * ⚠️ 实测:视觉编码是整个端侧链路最贵的一步(1080×1920 图约 19 秒,emulator
     * x86_64 软渲染下实测),比文本生成慢两个数量级。**必须异步预编码,不能同步等。**
     *
     * @param imagePath 本地图片路径(JPEG/PNG 等 mtmd 支持的格式)
     * @param question  给视觉模型的指令。**不要传空串**:2026-10-12 实测传空串会让
     *                 模型自由发挥编造细节(把状态栏时间读成 7:23,实际 6:50)。
     *                 没有默认值是刻意的 —— 让编译器逼调用方显式决定用哪条指令。
     */
    fun describeImage(imagePath: String, question: String, maxTokens: Int = 128): String {
        if (!loaded || !hasProjector()) return ""
        val raw = nativeDescribeImage(imagePath, question, maxTokens)
        // 视觉生成同样会吐 <think> 块(实测首字符就是),不过滤会直接显示给用户
        val cleaned = stripThinking(raw)
        return cleaned.takeIf { it.isNotBlank() } ?: stripThinking(raw)
    }

    /**
     * 剥离 ASR 模型输出的结构化前缀。
     *
     * Qwen3-ASR 的原始输出形如 `language Chinese<asr_text>你好`,
     * 前缀必须去掉才能拿去当 prompt 用。
     */
    fun stripAsrEnvelope(raw: String): String {
        if (raw.isEmpty()) return ""
        var s = raw.trim()
        val m = Regex("""^language\s+\S+\s*<asr_text>""").find(s)
        if (m != null) s = s.removeRange(m.range)
        return s.replace("</asr_text>", "").trim()
    }

    // === JNI 桥 ===
    private external fun nativeInit()
    private external fun nativeLoadModel(modelPath: String, nCtx: Int, nThreads: Int): Int
    private external fun nativeComplete(prompt: String, maxTokens: Int, temperature: Float, addSpecial: Boolean): String
    private external fun nativeUnload()
    private external fun nativeSupportsThinking(): Boolean
    private external fun nativeRenderChat(systemMsg: String, userMsg: String): String
    private external fun nativeThinkingTags(): Array<String>
    private external fun nativeLoadProjector(path: String): Int
    private external fun nativeTranscribe(audioPath: String, maxTokens: Int): String
    private external fun nativeDescribeImage(imagePath: String, prompt: String, maxTokens: Int): String

    companion object {
        init {
            System.loadLibrary("muse_llama")
        }
    }
}
