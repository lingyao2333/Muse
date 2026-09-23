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

    override fun name(): String = "muse-local-tinyllama"

    override fun available(): Boolean = llama.isLoaded()

    /**
     * 鸿元 dispatcher 调的真实推理入口
     *
     * @return HybridResponse with source="local" / fromLocal=true
     */
    override suspend fun complete(request: HybridRequest): HybridResponse? {
        if (!llama.isLoaded()) return null
        val start = System.currentTimeMillis()
        val output = withContext(Dispatchers.IO) {
            llama.complete(
                prompt = request.prompt,
                maxTokens = request.maxTokens,
                temperature = request.temperature,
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

    suspend fun init() {
        withContext(Dispatchers.IO) { llama.init() }
    }

    suspend fun loadModel(modelPath: String): Boolean =
        withContext(Dispatchers.IO) { llama.loadModel(modelPath) }

    /**
     * 旧 API 兼容(返回原始字符串,FastPathBackend 短路径还在用)
     */
    suspend fun complete(prompt: String, maxTokens: Int = 512, temperature: Float = 0.7f): String =
        withContext(Dispatchers.IO) { llama.complete(prompt, maxTokens, temperature) }

    fun isLoaded(): Boolean = llama.isLoaded()

    suspend fun unload() {
        withContext(Dispatchers.IO) { llama.unload() }
    }

    fun defaultModelPath(): String = "${context.filesDir.absolutePath}/models/qwen3.8-1.5b-q4_k_m.gguf"
}
