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
     * 进程级初始化(只调一次)
     *
     * 加载 CPU backend + llama_backend_init
     */
    suspend fun init() {
        withContext(Dispatchers.IO) {
            nativeInit()
        }
    }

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
     * 释放模型 + context
     *
     * 不释放 backend(可再次 loadModel)
     */
    suspend fun unload() {
        withContext(Dispatchers.IO) {
            nativeUnload()
        }
        loaded = false
        modelName = null
    }

    /**
     * 检查模型是否已加载
     */
    fun isLoaded(): Boolean = loaded

    // === JNI 桥 ===
    private external fun nativeInit()
    private external fun nativeLoadModel(modelPath: String, nCtx: Int, nThreads: Int): Int
    private external fun nativeComplete(prompt: String, maxTokens: Int, temperature: Float, addSpecial: Boolean): String
    private external fun nativeUnload()

    companion object {
        init {
            System.loadLibrary("muse_llama")
        }
    }
}
