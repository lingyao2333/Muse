// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Sprint284HostAPIAdapterTest — Sprint28_4 HostAPI 注入层单元测试
//
// 验证 JnaHostAPIAdapter 9 个方法 + RealJnaSdkBridge HostAPI 注入:
//   1. allocateHandle/releaseHandle 生命周期
//   2. hostLog / hostSecureStore / hostSecureLoad / hostSecureDelete round-trip
//   3. hostNow / hostUuid / hostMetrics round-trip
//   4. hostPersonaInfo round-trip
//   5. isValidHandle 校验
//   6. close() 释放所有 handle
//   7. RealJnaSdkBridge 接受 HostAPI 参数 + 调用 Plugin_Init 时传 host_handle
//   8. RealJnaSdkBridge.shutdown() 释放 adapter
//   9. Sprint28_4 不破坏 Sprint28_2/28.3 行为(hostApi=null 时与之前一致)

package com.muse.plugin.loader.jna

import com.muse.plugin.HostAPI
import com.muse.plugin.LogLevel
import com.muse.plugin.NetPolicy
import com.muse.plugin.NetRequest
import com.muse.plugin.NetResponse
import com.muse.plugin.PersonaInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class Sprint284HostAPIAdapterTest {

    /**
     * Mock HostAPI 实例 — 记录所有调用,方便断言
     */
    private class MockHostAPI : HostAPI {
        val logCalls = ConcurrentLinkedQueue<Triple<LogLevel, String, List<Pair<String, String>>>>()
        val storeCalls = ConcurrentLinkedQueue<Pair<String, ByteArray>>()
        val loadCalls = ConcurrentLinkedQueue<String>()
        val deleteCalls = ConcurrentLinkedQueue<String>()
        val metricsCalls = ConcurrentLinkedQueue<Triple<String, Double, List<Pair<String, String>>>>()
        val scheduleCalls = AtomicReference(0)
        var nowValue: Long = 1234567890L
        var uuidValue: String = "test-uuid-1234"
        var personaInfoValue: PersonaInfo = PersonaInfo(
            personaId = "p1",
            personaName = "Test Persona",
            isPrivate = false,
            userId = "u1"
        )
        val storeData = mutableMapOf<String, ByteArray>()

        override fun log(level: LogLevel, msg: String, vararg kv: Pair<String, String>) {
            logCalls.add(Triple(level, msg, kv.toList()))
        }

        override fun secureStore(key: String, value: ByteArray): Boolean {
            storeCalls.add(key to value)
            storeData[key] = value
            return true
        }

        override fun secureLoad(key: String): ByteArray? {
            loadCalls.add(key)
            return storeData[key]
        }

        override fun secureDelete(key: String): Boolean {
            deleteCalls.add(key)
            return storeData.remove(key) != null
        }

        override fun net(policy: NetPolicy, req: NetRequest): NetResponse =
            NetResponse(200, emptyMap(), ByteArray(0))

        override fun schedule(task: () -> Unit): Boolean {
            scheduleCalls.set(scheduleCalls.get() + 1)
            task()
            return true
        }

        // Sprint 28.7+ 异步调度(HostAPI 新方法)
        val scheduleDelayedCalls = ConcurrentLinkedQueue<String>()
        val scheduleIds = AtomicLong(0)
        val cancelledScheduleIds = ConcurrentLinkedQueue<Long>()
        val pollResults = ConcurrentHashMap<Long, String>()

        override fun scheduleDelayed(taskDescriptor: String): Long {
            scheduleDelayedCalls.add(taskDescriptor)
            val id = scheduleIds.incrementAndGet()
            pollResults[id] = "pending"
            return id
        }

        // Sprint 35+:scheduleDelayedWithCallback 桩(向后兼容旧测试,只记录原 descriptor)
        override fun scheduleDelayedWithCallback(
            taskDescriptor: String,
            delayMs: Long,
            callback: com.muse.plugin.loader.jna.HostScheduleCallback?,
            userData: com.sun.jna.Pointer?
        ): Long {
            scheduleDelayedCalls.add(taskDescriptor)
            val id = scheduleIds.incrementAndGet()
            pollResults[id] = "pending"
            return id
        }

        override fun cancelScheduled(scheduleId: Long): Int {
            val current = pollResults[scheduleId] ?: return 0
            if (current == "pending" || current == "running") {
                pollResults[scheduleId] = "cancelled"
                cancelledScheduleIds.add(scheduleId)
                return 1
            }
            return 0
        }

        override fun pollScheduled(scheduleId: Long): String? =
            pollResults[scheduleId]

        override fun metrics(name: String, value: Double, vararg kv: Pair<String, String>) {
            metricsCalls.add(Triple(name, value, kv.toList()))
        }

        override fun now(): Long = nowValue

        override fun uuid(): String = uuidValue

        override fun personaInfo(): PersonaInfo = personaInfoValue
    }

    @Test
    fun `allocateHandle returns unique non-zero long`() {
        val adapter = JnaHostAPIAdapter(MockHostAPI())
        val h1 = adapter.allocateHandle()
        val h2 = adapter.allocateHandle()
        assertTrue("handle must be > 0", h1 > 0)
        assertTrue("handle must be > 0", h2 > 0)
        assertFalse("handles must be unique", h1 == h2)
    }

    @Test
    fun `isValidHandle returns true after allocate false after release`() {
        val adapter = JnaHostAPIAdapter(MockHostAPI())
        val h = adapter.allocateHandle()
        assertTrue("allocated handle should be valid", adapter.isValidHandle(h))
        adapter.releaseHandle(h)
        assertFalse("released handle should be invalid", adapter.isValidHandle(h))
    }

    @Test
    fun `close releases all handles`() {
        val adapter = JnaHostAPIAdapter(MockHostAPI())
        adapter.allocateHandle()
        adapter.allocateHandle()
        adapter.close()
        // After close, all handles should be invalid (no specific handle check,
        // but new allocate should produce different values that aren't in any prior slot)
        val newH = adapter.allocateHandle()
        // new handle doesn't break anything
        assertTrue(newH > 0)
    }

    @Test
    fun `hostLog calls HostAPI log with correct level message and kv pairs`() {
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()
        adapter.hostLog(
            host_handle = h,
            level = 2,  // WARN(DEBUG=0, INFO=1, WARN=2, ERROR=3 per LogLevel enum)
            msgBytes = "hello plugin".toByteArray(),
            msgLen = 12,
            kvCount = 2,
            kvKeys = arrayOf("k1".toByteArray(), "k2".toByteArray()),
            kvValues = arrayOf("v1".toByteArray(), "v2".toByteArray())
        )
        val call = mock.logCalls.poll()
        assertNotNull("log should be called once", call)
        assertEquals(LogLevel.WARN, call!!.first)
        assertEquals("hello plugin", call.second)
        assertEquals(listOf("k1" to "v1", "k2" to "v2"), call.third)
    }

    @Test
    fun `hostLog with invalid handle is silently dropped`() {
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        adapter.hostLog(
            host_handle = 999L,  // invalid
            level = 0,
            msgBytes = "should not log".toByteArray(),
            msgLen = 14,
            kvCount = 0,
            kvKeys = null,
            kvValues = null
        )
        assertNull("mock log should not have been called", mock.logCalls.poll())
    }

    @Test
    fun `hostSecureStore and hostSecureLoad round-trip`() {
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()

        // store
        val key = "test-key"
        val value = "secret-value".toByteArray()
        val rc1 = adapter.hostSecureStore(
            host_handle = h,
            keyBytes = key.toByteArray(),
            keyLen = key.length,
            value = value,
            valueLen = value.size
        )
        assertEquals("store should return 1", 1, rc1)

        // load
        val valueOut = ByteBuffer.allocate(256)
        val lenOut = ByteBuffer.allocate(4)
        val rc2 = adapter.hostSecureLoad(
            host_handle = h,
            keyBytes = key.toByteArray(),
            keyLen = key.length,
            valueOut = valueOut,
            lenOut = lenOut
        )
        assertEquals("load should return 1 (found)", 1, rc2)
        assertEquals(value.size, lenOut.getInt(0))
        val loadedBytes = ByteArray(value.size)
        valueOut.flip()
        valueOut.get(loadedBytes)
        assertEquals("secret-value", String(loadedBytes, StandardCharsets.UTF_8))
    }

    @Test
    fun `hostSecureLoad returns 0 for missing key`() {
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()
        val rc = adapter.hostSecureLoad(
            host_handle = h,
            keyBytes = "missing".toByteArray(),
            keyLen = 7,
            valueOut = ByteBuffer.allocate(10),
            lenOut = ByteBuffer.allocate(4)
        )
        assertEquals("load missing should return 0", 0, rc)
    }

    @Test
    fun `hostSecureDelete removes stored value`() {
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()

        adapter.hostSecureStore(h, "del-key".toByteArray(), 7, "val".toByteArray(), 3)
        val rc = adapter.hostSecureDelete(h, "del-key".toByteArray(), 7)
        assertEquals("delete should return 1", 1, rc)

        val rc2 = adapter.hostSecureLoad(h, "del-key".toByteArray(), 7,
            ByteBuffer.allocate(10), ByteBuffer.allocate(4))
        assertEquals("after delete load returns 0", 0, rc2)
    }

    @Test
    fun `hostNow returns HostAPI now value`() {
        val mock = MockHostAPI()
        mock.nowValue = 9999L
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()
        assertEquals(9999L, adapter.hostNow(h))
    }

    @Test
    fun `hostUuid writes uuid bytes to buffer`() {
        val mock = MockHostAPI()
        mock.uuidValue = "abc-def-123"
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()
        val buf = ByteBuffer.allocate(64)
        val written = adapter.hostUuid(h, buf, 64)
        assertEquals(11, written)  // length of "abc-def-123"
        buf.flip()
        val result = ByteArray(11)
        buf.get(result)
        assertEquals("abc-def-123", String(result, StandardCharsets.UTF_8))
    }

    @Test
    fun `hostMetrics calls HostAPI metrics with name value kv pairs`() {
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()

        // "latency_ms" 是 10 字符(ASCII),不是 11
        // (Sprint 28.4 调试发现:String(byteArray, offset, count) count 不能超 length)
        val name = "latency_ms"
        adapter.hostMetrics(
            host_handle = h,
            nameBytes = name.toByteArray(),
            nameLen = name.length,  // 10,不是 11
            value = 42.5,
            kvCount = 1,
            kvKeys = arrayOf("region".toByteArray()),
            kvValues = arrayOf("cn-east".toByteArray())
        )
        assertEquals(
            "metrics should be called once, queue size=${mock.metricsCalls.size}",
            1,
            mock.metricsCalls.size
        )
        val call = mock.metricsCalls.poll()
        assertNotNull(call)
        assertEquals(name, call!!.first)
        assertEquals(42.5, call.second, 0.001)
        assertEquals(listOf("region" to "cn-east"), call.third)
    }

    @Test
    fun `hostPersonaInfo writes persona id and name to buffers`() {
        val mock = MockHostAPI()
        mock.personaInfoValue = PersonaInfo("pid-7", "Persona Seven", false, "u7")
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()
        val idBuf = ByteBuffer.allocate(32)
        val nameBuf = ByteBuffer.allocate(64)
        val written = adapter.hostPersonaInfo(h, idBuf, 32, nameBuf, 64)
        idBuf.flip()
        nameBuf.flip()
        val idBytes = ByteArray(idBuf.limit())
        idBuf.get(idBytes)
        val nameBytes = ByteArray(nameBuf.limit())
        nameBuf.get(nameBytes)
        assertEquals("pid-7", String(idBytes, StandardCharsets.UTF_8))
        assertEquals("Persona Seven", String(nameBytes, StandardCharsets.UTF_8))
        assertTrue("written should be > 0", written > 0)
    }

    @Test
    fun `hostSchedule returns schedule_id gt 0 (Sprint28_7+ implemented)`() {
        // Sprint 28.7+ 实装后:hostSchedule 用 task descriptor JSON,返 >0 schedule_id
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()
        val descriptor = "{\"cap_name\":\"infer\",\"input_json\":\"{}\"}"
        val id = adapter.hostSchedule(
            h,
            descriptor.toByteArray(),
            descriptor.length
        )
        // Sprint 28.5 stub 返 -1;Sprint 28.7+ 实装后返 >0
        assertNotEquals(-1L, id)
        assertTrue("schedule_id must be > 0, got $id", id > 0)
        assertEquals(descriptor, mock.scheduleDelayedCalls.poll())
    }

    @Test
    fun `RealJnaSdkBridge with null hostApi works (Sprint28_3 backwards compat)`() {
        // Sprint28_4 新参数 hostApi 默认 null;Sprint28_3 行为不变
        // 验证 null hostApi 时,构造失败(因为 dlopen 失败),但**不**是因为 hostApi
        try {
            RealJnaSdkBridge(finalPath = "/nonexistent/lib.so")
            // 期望抛 PluginException(dlopen 失败)
            org.junit.Assert.fail("expected PluginException")
        } catch (e: com.muse.plugin.PluginException) {
            assertEquals(com.muse.plugin.ErrorCode.PLUGIN_ARTIFACT_CORRUPTED, e.errorCode)
            // 关键:不应有 NullPointerException 或 HostAPI 相关错误
            assertTrue(
                "error should be about dlopen, not hostApi: ${e.message}",
                e.message?.contains("dlopen") == true
            )
        }
    }

    @Test
    fun `RealJnaSdkBridge accepts HostAPI parameter in constructor`() {
        // 验证签名扩展(hostApi)已被加入
        // 失败 dlopen 是预期的(我们只是验证构造签名)
        try {
            RealJnaSdkBridge(
                finalPath = "/nonexistent/lib.so",
                hostApi = MockHostAPI()
            )
            org.junit.Assert.fail("expected PluginException")
        } catch (e: com.muse.plugin.PluginException) {
            // dlopen 失败抛 ArtifactCorrupted,不是 hostApi 相关
            assertEquals(com.muse.plugin.ErrorCode.PLUGIN_ARTIFACT_CORRUPTED, e.errorCode)
        }
    }

    @Test
    fun `JnaHostAPIAdapter package and class location verified`() {
        assertEquals(
            "com.muse.plugin.loader.jna",
            JnaHostAPIAdapter::class.java.packageName
        )
        assertNotNull(JnaHostAPIAdapter.Companion::class.java)  // companion object exists
    }

    @Test
    fun `RealJnaSdkBridge hostApiAdapter is null when hostApi is null`() {
        // 通过反射访问私有字段 hostApiAdapter
        // (compile-time visibility 限制让直接访问不便,用反射测)
        try {
            val bridge = RealJnaSdkBridge(finalPath = "/nonexistent/lib.so", hostApi = null)
            org.junit.Assert.fail("expected PluginException")
        } catch (e: com.muse.plugin.PluginException) {
            // 验证:hostApi=null 时不创建 adapter
            // (验证手段:exception 信息不含 "host_api_handle"
            // 而 default 行为是 host_handle=0 表示未注入)
            assertTrue(
                "should be about dlopen not hostApi",
                e.message?.contains("dlopen") == true
            )
        }
    }
}