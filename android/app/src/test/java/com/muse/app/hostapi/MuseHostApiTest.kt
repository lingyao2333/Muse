// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseHostApiTest — Sprint 39 生产 HostAPI 单元测试(JVM)
//
// 覆盖:net NetPolicy 校验 / PRIVATE 禁网 / MockWebServer 回环 / maxBytes 截断 /
//      secureStore round-trip / schedule / scheduleDelayed / cancel / callback /
//      personaInfo / now / uuid / metrics
//
// 注:android.util.Log 走 testOptions.returnDefaultValues=true(app/build.gradle.kts)

package com.muse.app.hostapi

import com.muse.plugin.NetPolicy
import com.muse.plugin.NetRequest
import com.muse.plugin.PersonaInfo
import com.muse.plugin.loader.jna.ScheduledTaskRegistry
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MuseHostApiTest {

    private val masterPersona = PersonaInfo(
        personaId = "p-master",
        personaName = "主人格",
        isPrivate = false,
        userId = "user-1"
    )

    private fun newApi(
        persona: PersonaInfo = masterPersona,
        dispatcher: PluginTaskDispatcher = PluginTaskDispatcher()
    ): MuseHostApi = MuseHostApi(
        secureKV = InMemorySecureKVStore(),
        httpClient = OkHttpClient(),
        personaInfoProvider = PersonaInfoProvider { persona },
        taskDispatcher = dispatcher
    )

    @After
    fun tearDown() {
        ScheduledTaskRegistry.shutdown()
    }

    // ===== net policy =====

    @Test
    fun `net rejects disallowed host`() {
        val api = newApi()
        try {
            api.net(
                NetPolicy(allowedHosts = listOf("example.com")),
                NetRequest(method = "GET", url = "https://disallowed.com/x")
            )
            fail("expected SecurityException")
        } catch (e: SecurityException) {
            assertTrue(e.message!!.contains("disallowed.com"))
        }
    }

    @Test
    fun `net rejects disallowed scheme`() {
        val api = newApi()
        try {
            api.net(
                NetPolicy(allowedHosts = listOf("example.com"), allowedSchemes = listOf("https")),
                NetRequest(method = "GET", url = "http://example.com/x")
            )
            fail("expected SecurityException")
        } catch (e: SecurityException) {
            assertTrue(e.message!!.contains("http"))
        }
    }

    @Test
    fun `net rejects PRIVATE persona (SPEC P2)`() {
        val api = newApi(persona = masterPersona.copy(isPrivate = true))
        try {
            api.net(
                NetPolicy(allowedHosts = listOf("example.com")),
                NetRequest(method = "GET", url = "https://example.com/x")
            )
            fail("expected SecurityException")
        } catch (e: SecurityException) {
            assertTrue(e.message!!.contains("PRIVATE"))
        }
    }

    @Test
    fun `net allows subdomain of allowed host`() {
        // 仅校验通过策略检查;目标不可达应抛 IOException 而非 SecurityException
        val api = newApi()
        try {
            api.net(
                NetPolicy(allowedHosts = listOf("example.com"), timeoutMs = 500),
                NetRequest(method = "GET", url = "https://api.example.com/x")
            )
            fail("expected IOException(unreachable host)")
        } catch (e: SecurityException) {
            fail("subdomain of allowed host must pass policy: ${e.message}")
        } catch (e: IOException) {
            // expected:策略放行,网络不可达
        }
    }

    @Test
    fun `net round-trip via MockWebServer`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("hello-plugin"))
        server.start()
        try {
            val api = newApi()
            // 动态取 MockWebServer 实际 host(本机 localhost 可能解析到 kubernetes.docker.internal)
            val url = server.url("/echo")
            val resp = api.net(
                NetPolicy(
                    allowedHosts = listOf(url.host),
                    allowedSchemes = listOf("http")
                ),
                NetRequest(method = "GET", url = url.toString())
            )
            assertEquals(200, resp.statusCode)
            assertEquals("hello-plugin", String(resp.body))
            assertNotNull(server.takeRequest(1, TimeUnit.SECONDS))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `net rejects response larger than maxBytes`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("x".repeat(4096)))
        server.start()
        try {
            val url = server.url("/big")
            newApi().net(
                NetPolicy(
                    allowedHosts = listOf(url.host),
                    allowedSchemes = listOf("http"),
                    maxBytes = 1024
                ),
                NetRequest(method = "GET", url = url.toString())
            )
            fail("expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("maxBytes"))
        } finally {
            server.shutdown()
        }
    }


    // ===== secure store =====

    @Test
    fun `secureStore round-trip`() {
        val api = newApi()
        val payload = "plugin-secret-值".toByteArray()
        assertTrue(api.secureStore("k1", payload))
        assertArrayEquals(payload, api.secureLoad("k1"))
        assertTrue(api.secureDelete("k1"))
        assertNull(api.secureLoad("k1"))
    }

    @Test
    fun `secureLoad missing key returns null`() {
        assertNull(newApi().secureLoad("nope"))
    }

    // ===== schedule =====

    @Test
    fun `schedule executes task`() {
        val api = newApi()
        val latch = CountDownLatch(1)
        assertTrue(api.schedule { latch.countDown() })
        assertTrue(latch.await(2, TimeUnit.SECONDS))
    }

    @Test
    fun `scheduleDelayed completes via dispatcher`() {
        val dispatcher = PluginTaskDispatcher().apply {
            delegate = { capName, _ -> "{\"echo\":\"$capName\"}" }
        }
        val api = newApi(dispatcher = dispatcher)
        val id = api.scheduleDelayed("{\"cap_name\":\"infer\",\"input_json\":\"{}\",\"delay_ms\":50}")
        assertTrue("schedule id must be > 0", id > 0)

        val deadline = System.currentTimeMillis() + 3000
        var status: String? = null
        while (System.currentTimeMillis() < deadline) {
            status = api.pollScheduled(id)
            if (status?.startsWith("completed") == true) break
            Thread.sleep(20)
        }
        assertNotNull(status)
        assertTrue("expected completed, got $status", status!!.startsWith("completed"))
        assertTrue(status!!.contains("infer"))
    }

    @Test
    fun `cancelScheduled pending task returns 1`() {
        val api = newApi()
        val id = api.scheduleDelayed("{\"cap_name\":\"infer\",\"delay_ms\":60000}")
        assertTrue(id > 0)
        assertEquals(1, api.cancelScheduled(id))
        assertEquals("cancelled", api.pollScheduled(id))
    }

    @Test
    fun `scheduleDelayedWithCallback invokes callback on completion`() {
        val dispatcher = PluginTaskDispatcher().apply {
            delegate = { _, _ -> "{\"ok\":true}" }
        }
        val api = newApi(dispatcher = dispatcher)
        val latch = CountDownLatch(1)
        val resultHolder = arrayOfNulls<String>(1)

        val callback = com.muse.plugin.loader.jna.HostScheduleCallback { _, resultJson, _ ->
            resultHolder[0] = resultJson
            latch.countDown()
        }
        val id = api.scheduleDelayedWithCallback(
            "{\"cap_name\":\"decide\",\"input_json\":\"{}\"}", 0, callback, null
        )
        assertTrue(id > 0)
        assertTrue("callback must fire within 3s", latch.await(3, TimeUnit.SECONDS))
        assertNotNull(resultHolder[0])
        assertTrue(resultHolder[0]!!.contains("\"status\":\"completed\""))
    }

    // ===== persona / now / uuid / metrics =====

    @Test
    fun `personaInfo returns provider snapshot`() {
        val info = newApi().personaInfo()
        assertEquals("p-master", info.personaId)
        assertEquals("user-1", info.userId)
        assertEquals(false, info.isPrivate)
    }

    @Test
    fun `now returns unix nanos`() {
        val nowMs = System.currentTimeMillis()
        val nanos = newApi().now()
        assertTrue(nanos > (nowMs - 5000) * 1_000_000L)
        assertTrue(nanos < (nowMs + 5000) * 1_000_000L)
    }

    @Test
    fun `uuid returns v4 format`() {
        assertTrue(newApi().uuid().matches(Regex("[0-9a-f-]{36}")))
    }

    @Test
    fun `metrics does not throw`() {
        newApi().metrics("plugin_infer", 1.0, "plugin" to "example")
    }
}
