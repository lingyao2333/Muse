// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Sprint285HostNetTest — Sprint 28.5 hostNet callback marshaling 测试
//
// 验证:
//   1. hostNet 成功 round-trip:NetPolicy + NetRequest → JSON → HostAPI.net → NetResponse → JSON
//   2. hostNet 失败返回 0:无效 handle / null policy / null req / 错 JSON
//   3. responseBuf 不够大:不写入,只返回字节数
//   4. hostNet 受 NetPolicy 限制:host-not-allowed 返回异常
//
// 注:ByteArray 在 JSON 中序列化为整数数组(默认 kotlin stdlib 行为),Sprint 28.6+
//   实装 example_plugin 时可考虑 base64 优化。

package com.muse.plugin.loader.jna

import com.muse.plugin.HostAPI
import com.muse.plugin.NetPolicy
import com.muse.plugin.NetRequest
import com.muse.plugin.NetResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

class Sprint285HostNetTest {

    /**
     * Mock HostAPI 可配置 NetPolicy / 响应
     */
    private class MockHostAPI(
        val allowedHosts: List<String> = listOf("example.com", "api.test.cn"),
        val responseStatus: Int = 200,
        val responseBody: String = "OK",
        val responseHeaders: Map<String, String> = mapOf("content-type" to "text/plain"),
        val throwOnNet: Boolean = false
    ) : HostAPI {
        var lastNetPolicy: NetPolicy? = null
        var lastNetRequest: NetRequest? = null

        override fun log(level: com.muse.plugin.LogLevel, msg: String, vararg kv: Pair<String, String>) {}
        override fun secureStore(key: String, value: ByteArray): Boolean = true
        override fun secureLoad(key: String): ByteArray? = null
        override fun secureDelete(key: String): Boolean = true

        override fun net(policy: NetPolicy, req: NetRequest): NetResponse {
            lastNetPolicy = policy
            lastNetRequest = req

            if (throwOnNet) throw RuntimeException("simulated net failure")
            // Sprint 28.5:模拟 Muse 端 NetPolicy 强制校验
            val host = req.url.substringAfter("://").substringBefore("/")
            if (allowedHosts.isNotEmpty() && host !in allowedHosts) {
                throw SecurityException("host '$host' not in policy allowed_hosts")
            }
            return NetResponse(
                statusCode = responseStatus,
                headers = responseHeaders,
                body = responseBody.toByteArray()
            )
        }

        override fun schedule(task: () -> Unit): Boolean = true
        // Sprint 28.7+ 桩
        override fun scheduleDelayed(taskDescriptor: String): Long = 0L
        // Sprint 35+ 新方法(测试不直接调用,但必须实现接口)
        override fun scheduleDelayedWithCallback(
            taskDescriptor: String,
            delayMs: Long,
            callback: com.muse.plugin.loader.jna.HostScheduleCallback?,
            userData: com.sun.jna.Pointer?
        ): Long = 0L
        override fun cancelScheduled(scheduleId: Long): Int = 0
        override fun pollScheduled(scheduleId: Long): String? = null
        override fun metrics(name: String, value: Double, vararg kv: Pair<String, String>) {}
        override fun now(): Long = 0
        override fun uuid(): String = "uuid"
        override fun personaInfo() =
            com.muse.plugin.PersonaInfo("p", "n", false, "u")
    }

    private val json = Json { ignoreUnknownKeys = true }

    private fun encodePolicy(policy: NetPolicy): String =
        json.encodeToString(NetPolicy.serializer(), policy)

    private fun encodeRequest(req: NetRequest): String =
        json.encodeToString(NetRequest.serializer(), req)

    private fun defaultPolicy(): NetPolicy =
        NetPolicy(
            allowedHosts = listOf("example.com", "api.test.cn"),
            allowedSchemes = listOf("https"),
            maxBytes = 1024,
            timeoutMs = 5000
        )

    private fun defaultRequest(url: String = "https://example.com/path"): String =
        encodeRequest(
            NetRequest(
                method = "GET",
                url = url,
                headers = mapOf("accept" to "application/json"),
                body = null
            )
        )

    @Test
    fun `hostNet round-trip returns NetResponse JSON bytes count`() {
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()

        val policyJson = encodePolicy(defaultPolicy())
        val reqJson = defaultRequest()
        val respBuf = ByteBuffer.allocate(2048)

        val written = adapter.hostNet(
            host_handle = h,
            policyJsonBytes = policyJson.toByteArray(),
            policyJsonLen = policyJson.length,
            reqJsonBytes = reqJson.toByteArray(),
            reqJsonLen = reqJson.length,
            responseBuf = respBuf,
            responseBufLen = 2048
        )

        // 验证:返回的字节数 = 写入 buffer 的字节数(都是 JSON 序列化大小)
        assertTrue("written must be > 0", written > 0)

        // 验证:HostAPI.net 被调用,policy + request 正确传入
        assertNotNull(mock.lastNetPolicy)
        assertNotNull(mock.lastNetRequest)
        assertEquals("example.com", mock.lastNetRequest!!.url.substringAfter("://").substringBefore("/"))

        // 验证:写入 buffer 的 JSON 可解析回 NetResponse
        val bytesWritten = respBuf.position()
        respBuf.flip()
        val written2 = ByteArray(bytesWritten)
        respBuf.get(written2)
        val resp = json.decodeFromString(NetResponse.serializer(), String(written2, StandardCharsets.UTF_8))
        assertEquals(200, resp.statusCode)
        assertEquals("OK", String(resp.body))
    }

    @Test
    fun `hostNet returns byte count even when responseBuf is too small`() {
        // 验证:responseBuf 不够大时不写入,只返回字节数(让 caller 重新分配)
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()

        val policyJson = encodePolicy(defaultPolicy())
        val reqJson = defaultRequest()
        val respBuf = ByteBuffer.allocate(16)  // too small

        val written = adapter.hostNet(
            host_handle = h,
            policyJsonBytes = policyJson.toByteArray(),
            policyJsonLen = policyJson.length,
            reqJsonBytes = reqJson.toByteArray(),
            reqJsonLen = reqJson.length,
            responseBuf = respBuf,
            responseBufLen = 16
        )

        assertTrue("written bytes > 16 (response is larger)", written > 16)
        assertEquals("buf position unchanged (no write)", 0, respBuf.position())
    }

    @Test
    fun `hostNet returns 0 for invalid handle`() {
        val adapter = JnaHostAPIAdapter(MockHostAPI())
        val respBuf = ByteBuffer.allocate(1024)
        val written = adapter.hostNet(
            host_handle = 999L,  // invalid
            policyJsonBytes = "{\"allowedHosts\":[]}".toByteArray(),
            policyJsonLen = 18,
            reqJsonBytes = "{}".toByteArray(),
            reqJsonLen = 2,
            responseBuf = respBuf,
            responseBufLen = 1024
        )
        assertEquals("invalid handle should return 0", 0, written)
    }

    @Test
    fun `hostNet returns 0 for null policy JSON`() {
        val adapter = JnaHostAPIAdapter(MockHostAPI())
        val h = adapter.allocateHandle()
        val written = adapter.hostNet(
            host_handle = h,
            policyJsonBytes = null,
            policyJsonLen = 0,
            reqJsonBytes = "{}".toByteArray(),
            reqJsonLen = 2,
            responseBuf = null,
            responseBufLen = 0
        )
        assertEquals(0, written)
    }

    @Test
    fun `hostNet returns 0 for null request JSON`() {
        val adapter = JnaHostAPIAdapter(MockHostAPI())
        val h = adapter.allocateHandle()
        val written = adapter.hostNet(
            host_handle = h,
            policyJsonBytes = "{\"allowedHosts\":[]}".toByteArray(),
            policyJsonLen = 18,
            reqJsonBytes = null,
            reqJsonLen = 0,
            responseBuf = null,
            responseBufLen = 0
        )
        assertEquals(0, written)
    }

    @Test
    fun `hostNet returns 0 for malformed policy JSON`() {
        val adapter = JnaHostAPIAdapter(MockHostAPI())
        val h = adapter.allocateHandle()
        val written = adapter.hostNet(
            host_handle = h,
            policyJsonBytes = "not-json".toByteArray(),
            policyJsonLen = 8,
            reqJsonBytes = "{}".toByteArray(),
            reqJsonLen = 2,
            responseBuf = null,
            responseBufLen = 0
        )
        assertEquals(0, written)
    }

    @Test
    fun `hostNet returns 0 when HostAPI net throws`() {
        // 模拟:HostAPI.net() 抛异常(网络错误 / timeout)
        val mock = MockHostAPI(throwOnNet = true)
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()
        val written = adapter.hostNet(
            host_handle = h,
            policyJsonBytes = encodePolicy(defaultPolicy()).toByteArray(),
            policyJsonLen = encodePolicy(defaultPolicy()).length,
            reqJsonBytes = defaultRequest().toByteArray(),
            reqJsonLen = defaultRequest().length,
            responseBuf = null,
            responseBufLen = 0
        )
        assertEquals("net failure should return 0", 0, written)
    }

    @Test
    fun `hostNet blocks disallowed host via NetPolicy validation`() {
        // 模拟 Muse 端强制校验 — request 目标是 disallowed.com,不在 policy allowedHosts 内
        // 期望:HostAPI.net 抛 SecurityException → adapter 返回 0
        val mock = MockHostAPI(allowedHosts = listOf("allowed.com"))
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()
        val policyJson = encodePolicy(
            NetPolicy(allowedHosts = listOf("allowed.com"))
        )
        val reqJson = defaultRequest(url = "https://disallowed.com/x")

        val written = adapter.hostNet(
            host_handle = h,
            policyJsonBytes = policyJson.toByteArray(),
            policyJsonLen = policyJson.length,
            reqJsonBytes = reqJson.toByteArray(),
            reqJsonLen = reqJson.length,
            responseBuf = null,
            responseBufLen = 0
        )
        assertEquals("disallowed host should return 0 (policy violation)", 0, written)
    }

    @Test
    fun `hostNet with responseBuf null still returns byte count`() {
        // 用途:plugin 可能不需要立即读取响应,只关心调用是否成功 + 字节数
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()
        val policyJson = encodePolicy(defaultPolicy())
        val reqJson = defaultRequest()
        val written = adapter.hostNet(
            host_handle = h,
            policyJsonBytes = policyJson.toByteArray(),
            policyJsonLen = policyJson.length,
            reqJsonBytes = reqJson.toByteArray(),
            reqJsonLen = reqJson.length,
            responseBuf = null,  // null
            responseBufLen = 0
        )
        assertTrue("written should be > 0 even with null buffer", written > 0)
    }
}