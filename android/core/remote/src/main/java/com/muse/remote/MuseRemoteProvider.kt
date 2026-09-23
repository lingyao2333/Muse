// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseRemoteProvider — 鸿元 HybridDispatcher remote Provider 实现(Sprint 41)
//
// 单 BYO 模式:用户自带第三方 OpenAI 兼容端点(OpenAI/DeepSeek/月之暗面
// /Ollama/vLLM/LM Studio 等)。Muse 不持有 key,不当 MuseCloud 中转。
//
// 调用契约:
//   - 鸿元 dispatcher 看到 HybridMode.Online 且 cache miss + local miss 时调
//   - 失败 → return null → 鸿元 dispatcher 走降级(若还有下一级)
//
// 法规约束:
//   - PRIVATE persona 永远不走 remote(Sprint 42 鸿元 dispatcher 会按 mode=Offline 短路)
//   - 这里再做一次防御:HybridRequest.isPrivate=true → 立即 return null
//   - API key 走 ApiKeyStore(Keystore AES-256-GCM),不在此方法内出现明文

package com.muse.remote

import com.muse.protocol.HybridResponse
import com.muse.protocol.hongyuan.HongyuanHybridProvider
import com.muse.protocol.hongyuan.HybridRequest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@Singleton
class MuseRemoteProvider @Inject constructor(
    private val privacyStore: PrivacySettingsStore,
    private val apiKeyStore: ApiKeyStore,
) : HongyuanHybridProvider {

    override fun name(): String = "muse-remote-byo"

    /**
     * 仅当 BYO 配置 + API key 都就绪时返回 true。
     * interface 签名是同步的 → runBlocking 短读 DataStore snapshot(只在 dispatcher
     * 调度时偶发调用,亚毫秒延迟,可接受)。
     */
    override fun available(): Boolean {
        val cfg = runCatching {
            kotlinx.coroutines.runBlocking { privacyStore.config.first() }
        }.getOrDefault(com.muse.remote.ByoConfig())
        return cfg.baseUrl.isNotBlank() && cfg.modelName.isNotBlank() && apiKeyStore.hasKey()
    }

    override suspend fun complete(request: HybridRequest): HybridResponse? {
        // Sprint 42 GAP-1 防御双层:PRIVATE persona 永远不走 remote(PrivacyHint 铁律)
        if (request.isPrivate) return null

        val start = System.currentTimeMillis()
        val cfg = privacyStore.config.first()
        val baseUrl = cfg.baseUrl.trim().trimEnd('/')
        val modelName = cfg.modelName.trim()
        val apiKey = apiKeyStore.load() ?: return null
        if (baseUrl.isBlank() || modelName.isBlank()) return null

        val requestJson = ChatRequest(
            model = modelName,
            messages = listOf(ChatMessage(role = "user", content = request.prompt)),
            maxTokens = request.maxTokens,
            temperature = request.temperature.toDouble(),
        )
        val body = json.encodeToString(ChatRequest.serializer(), requestJson)
            .toRequestBody("application/json".toMediaType())

        val httpReq = Request.Builder()
            .url("$baseUrl/v1/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(body)
            .build()

        return runCatching {
            httpClient.newCall(httpReq).execute().use { resp ->
                check(resp.isSuccessful) { "HTTP ${resp.code}: ${resp.message}" }
                val text = resp.body?.string() ?: error("空响应")
                val parsed = json.decodeFromString(ChatResponse.serializer(), text)
                val content = parsed.choices.firstOrNull()?.message?.content
                    ?: error("响应无 choices")
                HybridResponse.Success(
                    output = content,
                    source = "remote-byo",
                    latencyMs = (System.currentTimeMillis() - start).toInt(),
                    fromCache = false,
                    fromLocal = false,
                    fromOnline = true,
                )
            }
        }.getOrNull()
    }

    @Serializable
    private data class ChatMessage(val role: String, val content: String)

    @Serializable
    private data class ChatRequest(
        val model: String,
        val messages: List<ChatMessage>,
        val maxTokens: Int = 512,
        val temperature: Double = 0.7,
        val stream: Boolean = false,
    )

    @Serializable
    private data class ChatChoice(val index: Int = 0, val message: ChatMessage)

    @Serializable
    private data class ChatResponse(val choices: List<ChatChoice>)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val httpClient = OkHttpClient.Builder()
            .callTimeout(java.time.Duration.ofSeconds(60))
            .readTimeout(java.time.Duration.ofSeconds(60))
            .build()
    }
}
