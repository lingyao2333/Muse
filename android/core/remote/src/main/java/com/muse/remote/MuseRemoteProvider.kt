// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseRemoteProvider — 鸿元 HybridDispatcher remote Provider 占位(Sprint 42 重写)
//
// 设计意图:
//   - Muse 用户**无感知**地使用云端 LLM:登录 Muse 后,access_token 由 AuthSession
//     管理;MuseRemoteProvider 自动用 token 调 MuseCloud `/api/v1/chat/completions`
//   - 用户**不填**任何 BYO(BaseURL/模型名/API key),这些都由 MuseCloud 后端
//     持有 OpenAI/DeepSeek 等第三方 key
//   - 当前 MuseCloud 服务端还没实现 chat endpoint,所以今天调用会返回 404,
//     MuseRemoteProvider 返回 null → dispatcher 降级到 local provider
//   - MuseCloud 端补上 chat endpoint 后,Muse 端无需任何改动自动可用
//
// 防御双层:
//   - FastPathBackend 拼 HybridRequest.isPrivate=true 当 personaType=PRIVATE
//   - MuseRemoteProvider 第一行显式检查 → 保证 PRIVATE 永远不发出 HTTP 请求
//
// 法规约束:
//   - API key 不在 Muse 端出现(由 MuseCloud 持有)
//   - PRIVATE persona 强制本地(Sprint 27.13 PrivacyHint 铁律)
//   - HTTPS only(Bearer access_token 永不泄明文)
//
// Sprint 42 撤销 BYO 化路径说明:
//   - ApiKeyStore.kt / PrivacySettingsStore.kt / ByoConfig 已删除
//   - ModelSettingsScreen 不再暴露 BaseURL/模型名/API Key 输入字段
//   - ApiKeyStore 测试依赖(mockk-test) 全部删除
//   - 后续 instrumented 验证走 emulator 真后端 + MuseCloud

package com.muse.remote

import com.muse.protocol.HybridResponse
import com.muse.protocol.hongyuan.HongyuanHybridProvider
import com.muse.protocol.hongyuan.HybridRequest
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Muse 端 cloud tier Provider — 透明代理 MuseCloud LLM endpoint
 *
 * 调用契约(对齐鸿元 v40 hybrid dispatcher 三层架构):
 *   - cache(本地查询, 零延迟)→ 命中即返回
 *   - 本地 distill 模型(端侧, ~100ms)→ 命中返回
 *   - **MuseRemoteProvider**(本类,MuseCloud 透明代理, 1-3s)— fallback
 *
 * 失败降级:
 *   - PRIVATE persona → return null(永远不走 cloud)
 *   - token 为空(未登录 / token 过期)→ return null(dispatcher 继续本地)
 *   - HTTP 401 / 404 / 5xx → return null(dispatcher 继续本地)
 */
@Singleton
class MuseRemoteProvider @Inject constructor(
    /**
     * MuseCloud access_token 提供者(Sprint 42)
     *
     * :app/CryptoModule.provide MuseCloudTokenSource 提供:
     * `MuseCloudTokenSource { authSession.state.value.accessToken }`(空则 null)。
     *
     * 设计选型:用具体接口而非注入 AuthSession 是为了切断 :core:remote →
     * :feature:sync 依赖(后者带 libsodium + WorkManager,体积大);接口契约
     * 留在 :core:remote 内部自然用,无反向依赖。
     */
    private val tokenSource: MuseCloudTokenSource,
    @Named("museCloudBaseUrl") private val baseUrl: String,
) : HongyuanHybridProvider {

    override fun name(): String = "muse-remote-musecloud"

    /**
     * 仅当 MuseCloud token 已就绪时可用
     */
    override fun available(): Boolean = !tokenSource.currentToken().isNullOrBlank()

    /**
     * POST {baseUrl}/api/v1/chat/completions(Bearer access_token)
     *
     * - PRIVATE persona:return null(防御双层,绝不发 HTTP)
     * - token 为空:return null
     * - HTTP 4xx/5xx:return null(dispatcher 降级)
     * - 200 + 合法 JSON:HybridResponse.Success(source="remote-musecloud", fromOnline=true)
     */
    override suspend fun complete(request: HybridRequest): HybridResponse? {
        // 防御双层第一关:PRIVATE persona 永远不走 cloud
        if (request.isPrivate) return null

        val token = tokenSource.currentToken()?.takeIf { it.isNotBlank() } ?: return null

        val start = System.currentTimeMillis()
        val endpoint = baseUrl.trimEnd('/')
        val body = json.encodeToString(
            ChatRequest.serializer(),
            ChatRequest(
                model = "muse-default",  // MuseCloud 端按 access_token 路由到对应模型
                messages = listOf(ChatMessage(role = "user", content = request.prompt)),
                maxTokens = request.maxTokens,
                temperature = request.temperature.toDouble(),
            ),
        ).toRequestBody("application/json".toMediaType())

        val httpReq = Request.Builder()
            .url("$endpoint/api/v1/chat/completions")
            .header("Authorization", "Bearer $token")
            .header("Content-Type", "application/json")
            .post(body)
            .build()

        return runCatching {
            httpClient.newCall(httpReq).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val text = resp.body?.string() ?: return@use null
                val parsed = json.decodeFromString(ChatResponse.serializer(), text)
                val content = parsed.choices.firstOrNull()?.message?.content
                    ?: return@use null
                HybridResponse.Success(
                    output = content,
                    source = "remote-musecloud",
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