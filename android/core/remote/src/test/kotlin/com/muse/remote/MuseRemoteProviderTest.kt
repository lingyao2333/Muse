// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseRemoteProviderTest — Sprint 42 GAP-1 鸿元 dispatcher 接入
//
// 跑法(在 Muse/android): ./gradlew :core:remote:testDebugUnitTest --tests MuseRemoteProviderTest
//
// 验证 7 件核心事(MockWebServer 模拟 OpenAI 兼容端点 + mockk PrivacySettingsStore + ApiKeyStore):
//   1. available(): BYO 配置 + API key 都就绪 → true
//   2. available(): 缺 baseUrl 或 modelName → false
//   3. available(): 无 API key → false
//   4. complete(): BYO 走通 HTTP → 解析 JSON → HybridResponse.Success(fromOnline=true)
//   5. complete(): HTTP 401 → return null(dispatcher 降级)
//   6. complete(): request.isPrivate=true → 立即 return null(PRIVATE 铁律)
//   7. complete(): 缺 baseUrl/modelName/apiKey → return null

package com.muse.remote

import com.muse.protocol.HybridResponse
import com.muse.protocol.hongyuan.HybridRequest
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MuseRemoteProviderTest {

    private lateinit var server: MockWebServer
    private lateinit var privacyStore: PrivacySettingsStore
    private lateinit var apiKeyStore: ApiKeyStore
    private lateinit var provider: MuseRemoteProvider

    private val baseUrl: String get() = server.url("/").toString().trimEnd('/')

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()

        privacyStore = mockk()
        apiKeyStore = mockk()

        every { apiKeyStore.hasKey() } returns true
        every { apiKeyStore.load() } returns "sk-test-1234"

        provider = MuseRemoteProvider(privacyStore, apiKeyStore)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun stubByoConfig(baseUrl: String, modelName: String) {
        coEvery { privacyStore.config } returns flowOf(ByoConfig(baseUrl, modelName))
    }

    /** 测试 1:available() 三件齐全 → true */
    @Test
    fun available_returns_true_when_byo_config_and_api_key_ready() {
        stubByoConfig(baseUrl, "gpt-4o-mini")
        every { apiKeyStore.hasKey() } returns true

        assertTrue(
            "BYO 配置 + API key 都就绪 → available()=true",
            provider.available(),
        )
    }

    /** 测试 2:available() 缺 baseUrl → false */
    @Test
    fun available_returns_false_when_baseUrl_blank() {
        stubByoConfig("", "gpt-4o-mini")

        assertFalse(
            "缺 baseUrl → available()=false(dispatcher 跳过 remote)",
            provider.available(),
        )
    }

    /** 测试 3:available() 缺 API key → false */
    @Test
    fun available_returns_false_when_no_api_key() {
        stubByoConfig(baseUrl, "gpt-4o-mini")
        every { apiKeyStore.hasKey() } returns false

        assertFalse(
            "无 API key → available()=false",
            provider.available(),
        )
    }

    /** 测试 4:complete() 走通真 HTTP → 解析 OpenAI JSON → Success(fromOnline=true) */
    @Test
    fun complete_round_trip_through_mock_openai_endpoint() = runBlocking {
        stubByoConfig(baseUrl, "gpt-4o-mini")
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """{"choices":[{"index":0,"message":{"role":"assistant","content":"hello from BYO"}}]}""",
                ),
        )

        val resp = provider.complete(
            HybridRequest(
                prefix = "muse:fastpath",
                prompt = "say hello",
                mode = 1,
                personaId = "MASTER",
                isPrivate = false,
            ),
        )

        assertNotNull("HTTP 200 + 合法 JSON → Success 不为 null", resp)
        val success = resp as HybridResponse.Success
        assertEquals("hello from BYO", success.output)
        assertEquals("remote-byo", success.source)
        assertTrue("fromOnline 必须为 true", success.fromOnline)
        assertFalse("fromCache 必须为 false", success.fromCache)
        assertFalse("fromLocal 必须为 false", success.fromLocal)
        assertTrue("latencyMs >= 0", success.latencyMs >= 0)
    }

    /** 测试 5:complete() HTTP 401 → return null(dispatcher 降级) */
    @Test
    fun complete_returns_null_on_http_401() = runBlocking {
        stubByoConfig(baseUrl, "gpt-4o-mini")
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"unauthorized"}"""))

        val resp = provider.complete(
            HybridRequest(
                prefix = "muse:fastpath",
                prompt = "test",
                mode = 1,
                personaId = "MASTER",
            ),
        )

        assertNull("HTTP 401 → return null(dispatcher 降级到下一 provider)", resp)
    }

    /** 测试 6:PRIVATE persona 永远不走 remote — 立即 return null(PrivacyHint 铁律) */
    @Test
    fun complete_returns_null_when_request_is_private() = runBlocking {
        stubByoConfig(baseUrl, "gpt-4o-mini")
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"choices":[{"index":0,"message":{"role":"assistant","content":"should not reach"}}]}"""),
        )

        val resp = provider.complete(
            HybridRequest(
                prefix = "muse:fastpath",
                prompt = "private secret",
                mode = 1,
                personaId = "PRIVATE-uuid",
                isPrivate = true,
            ),
        )

        assertNull("PRIVATE persona → 立即 return null,不发 HTTP", resp)
        // 验证:由于 PRIVATE 检查在前面,根本没发出请求(MockWebServer 没收到任何请求)
        assertEquals("MockWebServer 应该 0 个请求", 0, server.requestCount)
    }

    /** 测试 7:缺 baseUrl → complete() return null(不发请求) */
    @Test
    fun complete_returns_null_when_baseUrl_blank() = runBlocking {
        stubByoConfig("", "gpt-4o-mini")

        val resp = provider.complete(
            HybridRequest(
                prefix = "muse:fastpath",
                prompt = "test",
                mode = 1,
                personaId = "MASTER",
            ),
        )

        assertNull("缺 baseUrl → return null", resp)
        assertEquals("不该发 HTTP 请求", 0, server.requestCount)
    }

    /** 测试 8:无 API key → complete() return null(不发请求) */
    @Test
    fun complete_returns_null_when_apiKey_missing() = runBlocking {
        stubByoConfig(baseUrl, "gpt-4o-mini")
        every { apiKeyStore.load() } returns null

        val resp = provider.complete(
            HybridRequest(
                prefix = "muse:fastpath",
                prompt = "test",
                mode = 1,
                personaId = "MASTER",
            ),
        )

        assertNull("无 API key → return null", resp)
        assertEquals("不该发 HTTP 请求", 0, server.requestCount)
    }

    /** 测试 9:HTTP Authorization Bearer header 必须带上 API key */
    @Test
    fun complete_sends_bearer_authorization_header() = runBlocking {
        stubByoConfig(baseUrl, "deepseek-chat")
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"index":0,"message":{"role":"assistant","content":"ok"}}]}""",
            ),
        )

        provider.complete(
            HybridRequest(
                prefix = "muse:fastpath",
                prompt = "test",
                mode = 1,
                personaId = "MASTER",
            ),
        )

        val recorded = server.takeRequest()
        val authHeader = recorded.getHeader("Authorization")
        assertNotNull("Authorization header 必须存在", authHeader)
        assertEquals(
            "Bearer sk-test-1234 — API key 直传给用户配置的 BYO 端点,Muse 不经中转",
            "Bearer sk-test-1234",
            authHeader,
        )
    }

    /** 测试 10:HTTP 请求体包含模型名 + prompt */
    @Test
    fun complete_sends_model_name_and_prompt_in_body() = runBlocking {
        stubByoConfig(baseUrl, "qwen2.5-7b")
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"index":0,"message":{"role":"assistant","content":"ok"}}]}""",
            ),
        )

        provider.complete(
            HybridRequest(
                prefix = "muse:fastpath",
                prompt = "translate hello to chinese",
                mode = 1,
                personaId = "MASTER",
                maxTokens = 256,
                temperature = 0.3f,
            ),
        )

        val recorded = server.takeRequest()
        val body = recorded.body.readUtf8()
        assertTrue("body 必须包含 model 字段", body.contains("\"model\":\"qwen2.5-7b\""))
        assertTrue("body 必须包含 prompt", body.contains("translate hello to chinese"))
        assertTrue("body 必须包含 max_tokens", body.contains("\"maxTokens\":256"))
        // 验证也走了 /v1/chat/completions
        assertEquals(
            "OpenAI 兼容端点 path",
            "/v1/chat/completions",
            recorded.path,
        )
    }
}