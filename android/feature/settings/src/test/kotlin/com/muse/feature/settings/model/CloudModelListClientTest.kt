// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// CloudModelListClientTest — 对齐 Ghost Job「获取模型列表」的解析与请求验证

package com.muse.feature.settings.model

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudModelListClientTest {

    @Test
    fun `normalizeBaseUrl strips trailing slash and chat completions suffix`() {
        assertEquals("https://api.openai.com/v1", CloudModelListClient.normalizeBaseUrl("https://api.openai.com/v1/"))
        assertEquals("https://api.deepseek.com/v1", CloudModelListClient.normalizeBaseUrl("https://api.deepseek.com/v1/chat/completions"))
        assertEquals("http://127.0.0.1:11434/v1", CloudModelListClient.normalizeBaseUrl(" http://127.0.0.1:11434/v1 "))
    }

    @Test
    fun `parseModelIds extracts sorted distinct ids`() {
        val body = """{"object":"list","data":[{"id":"qwen3:8b"},{"id":"deepseek-chat"},{"id":"qwen3:8b"}]}"""
        assertEquals(listOf("deepseek-chat", "qwen3:8b"), CloudModelListClient.parseModelIds(body))
    }

    @Test
    fun `fetchModels calls models endpoint with bearer token`() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"data":[{"id":"model-b"},{"id":"model-a"}]}"""),
        )
        server.start()
        try {
            val base = server.url("/v1").toString().trimEnd('/')
            val ids = CloudModelListClient().fetchModels(base, "sk-test")
            assertEquals(listOf("model-a", "model-b"), ids)
            val recorded = server.takeRequest()
            assertEquals("/v1/models", recorded.path)
            assertEquals("Bearer sk-test", recorded.getHeader("Authorization"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `fetchModels surfaces http error`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(401).setBody("unauthorized"))
        server.start()
        try {
            val base = server.url("/v1").toString().trimEnd('/')
            val result = runCatching { CloudModelListClient().fetchModels(base, "bad") }
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()?.message?.contains("HTTP 401") == true)
        } finally {
            server.shutdown()
        }
    }
}
