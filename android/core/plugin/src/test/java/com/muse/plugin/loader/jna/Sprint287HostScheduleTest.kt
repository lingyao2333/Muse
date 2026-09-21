// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Sprint287HostScheduleTest — Sprint28_7_ hostSchedule callback marshaling
//
// 验证:
//   1. hostSchedule 返回 >0 schedule_id(taskDescriptor 合法)
//   2. hostSchedule 返回 0(handle 无效 / descriptor null)
//   3. hostCancelSchedule 返 1(取消中态)或 0(已完成/未找到)
//   4. hostPollSchedule 写入 statusBuf;buf 不够大时只返字节数
//   5. scheduleDelayed/cancelScheduled/pollScheduled 三方法对接 HostAPI

package com.muse.plugin.loader.jna

import com.muse.plugin.HostAPI
import com.muse.plugin.LogLevel
import com.muse.plugin.NetPolicy
import com.muse.plugin.NetRequest
import com.muse.plugin.NetResponse
import com.muse.plugin.PersonaInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong

class Sprint287HostScheduleTest {

    /**
     * MockHostAPI — 完整实装 Sprint28_7_ scheduleDelayed/cancelScheduled/pollScheduled
     */
    private class MockHostAPI : HostAPI {
        val scheduleCalls = ConcurrentLinkedQueue<String>()
        val cancelCalls = ConcurrentLinkedQueue<Long>()
        val pollCalls = ConcurrentLinkedQueue<Long>()
        private val scheduleIds = AtomicLong(0)
        private val scheduleStatuses = ConcurrentHashMap<Long, String>()

        override fun log(level: LogLevel, msg: String, vararg kv: Pair<String, String>) {}
        override fun secureStore(key: String, value: ByteArray): Boolean = true
        override fun secureLoad(key: String): ByteArray? = null
        override fun secureDelete(key: String): Boolean = true
        override fun net(policy: NetPolicy, req: NetRequest): NetResponse =
            NetResponse(200, emptyMap(), ByteArray(0))
        override fun schedule(task: () -> Unit): Boolean { task(); return true }

        override fun scheduleDelayed(taskDescriptor: String): Long {
            scheduleCalls.add(taskDescriptor)
            val id = scheduleIds.incrementAndGet()
            scheduleStatuses[id] = "pending"
            return id
        }

        override fun scheduleDelayedWithCallback(
            taskDescriptor: String,
            delayMs: Long,
            callback: com.muse.plugin.loader.jna.HostScheduleCallback?,
            userData: com.sun.jna.Pointer?
        ): Long {
            // Sprint 35+:为向后兼容旧 Sprint287 测试,仅记录原 descriptor 到 scheduleCalls(不附加 metadata)
            scheduleCalls.add(taskDescriptor)
            val id = scheduleIds.incrementAndGet()
            scheduleStatuses[id] = "pending"
            return id
        }

        override fun cancelScheduled(scheduleId: Long): Int {
            cancelCalls.add(scheduleId)
            val current = scheduleStatuses[scheduleId] ?: return 0
            if (current == "pending" || current == "running") {
                scheduleStatuses[scheduleId] = "cancelled"
                return 1
            }
            return 0
        }

        override fun pollScheduled(scheduleId: Long): String? {
            pollCalls.add(scheduleId)
            return scheduleStatuses[scheduleId]
        }

        override fun metrics(name: String, value: Double, vararg kv: Pair<String, String>) {}
        override fun now(): Long = 0L
        override fun uuid(): String = "uuid"
        override fun personaInfo(): PersonaInfo = PersonaInfo("p", "n", false, "u")
    }

    @Test
    fun `hostSchedule with valid descriptor returns schedule_id gt 0`() {
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()

        val descriptor = """{"cap_name":"infer","input_json":"{}","delay_ms":1000}"""
        val id = adapter.hostSchedule(
            host_handle = h,
            taskDescriptorBytes = descriptor.toByteArray(),
            taskDescriptorLen = descriptor.length
        )

        assertTrue("schedule_id must be > 0, got $id", id > 0)
        // 验证:descriptor 真的传到了 HostAPI
        assertEquals(1, mock.scheduleCalls.size)
        assertEquals(descriptor, mock.scheduleCalls.poll())
    }

    @Test
    fun `hostSchedule with invalid handle returns 0`() {
        val adapter = JnaHostAPIAdapter(MockHostAPI())
        val id = adapter.hostSchedule(
            host_handle = 999L,  // invalid
            taskDescriptorBytes = "{}".toByteArray(),
            taskDescriptorLen = 2
        )
        assertEquals("invalid handle should return 0", 0L, id)
    }

    @Test
    fun `hostSchedule with null descriptor returns 0`() {
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()
        val id = adapter.hostSchedule(
            host_handle = h,
            taskDescriptorBytes = null,
            taskDescriptorLen = 0
        )
        assertEquals("null descriptor should return 0", 0L, id)
    }

    @Test
    fun `hostCancelSchedule cancels pending task returns 1`() {
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()

        // 1. schedule 一个 task
        val descriptor = """{"cap_name":"infer","input_json":"{}","delay_ms":0}"""
        val id = adapter.hostSchedule(h, descriptor.toByteArray(), descriptor.length)
        assertTrue("id > 0", id > 0)

        // 2. poll 应该是 pending
        var statusBuf = ByteBuffer.allocate(64)
        val pollBytes = adapter.hostPollSchedule(h, id, statusBuf, 64)
        assertTrue("poll should write status bytes", pollBytes > 0)
        statusBuf.flip()
        val statusStr = ByteArray(statusBuf.limit()).also { statusBuf.get(it) }
            .toString(StandardCharsets.UTF_8)
        assertEquals("status should be pending", "pending", statusStr)

        // 3. cancel pending task
        val cancelled = adapter.hostCancelSchedule(h, id)
        assertEquals("cancelling pending task returns 1", 1, cancelled)

        // 4. 后续 poll 应是 cancelled
        statusBuf = ByteBuffer.allocate(64)
        adapter.hostPollSchedule(h, id, statusBuf, 64)
        statusBuf.flip()
        val statusStr2 = ByteArray(statusBuf.limit()).also { statusBuf.get(it) }
            .toString(StandardCharsets.UTF_8)
        assertEquals("status should be cancelled", "cancelled", statusStr2)
    }

    @Test
    fun `hostCancelSchedule on unknown id returns 0`() {
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()
        val rc = adapter.hostCancelSchedule(h, 999L)
        assertEquals("unknown id should return 0", 0, rc)
    }

    @Test
    fun `hostPollSchedule writes status to buffer returns byte count`() {
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()
        val descriptor = """{"cap_name":"infer","input_json":"{}","delay_ms":0}"""
        val id = adapter.hostSchedule(h, descriptor.toByteArray(), descriptor.length)

        val buf = ByteBuffer.allocate(64)
        val written = adapter.hostPollSchedule(h, id, buf, 64)
        assertTrue("should write > 0 bytes", written > 0)
        assertEquals("buf position should match written", written.toLong(), buf.position().toLong())
        buf.flip()
        val str = String(ByteArray(buf.limit()).also { buf.get(it) }, StandardCharsets.UTF_8)
        assertEquals("status should be 'pending'", "pending", str)
    }

    @Test
    fun `hostPollSchedule with too small buffer returns byte count without writing`() {
        // buf 不够大时不写入,只返回字节数(让 plugin 重新分配)
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()
        val descriptor = """{"cap_name":"infer","input_json":"{}","delay_ms":0}"""
        val id = adapter.hostSchedule(h, descriptor.toByteArray(), descriptor.length)

        val buf = ByteBuffer.allocate(4)  // too small for "pending" (7 chars)
        val written = adapter.hostPollSchedule(h, id, buf, 4)
        assertTrue("written should be > buf size (status='pending' is 7 chars)", written > 4)
        assertEquals("buf position should be 0 (no write)", 0, buf.position())
    }

    @Test
    fun `hostPollSchedule on unknown id returns 0`() {
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()
        val buf = ByteBuffer.allocate(64)
        val written = adapter.hostPollSchedule(h, 999L, buf, 64)
        assertEquals("unknown id should return 0 bytes", 0, written)
    }

    @Test
    fun `hostSchedule + multiple tasks get unique ids`() {
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()
        val descriptor = """{"cap_name":"infer","input_json":"{}","delay_ms":0}"""

        val id1 = adapter.hostSchedule(h, descriptor.toByteArray(), descriptor.length)
        val id2 = adapter.hostSchedule(h, descriptor.toByteArray(), descriptor.length)
        val id3 = adapter.hostSchedule(h, descriptor.toByteArray(), descriptor.length)

        assertTrue("id1 > 0", id1 > 0)
        assertTrue("id2 > 0", id2 > 0)
        assertTrue("id3 > 0", id3 > 0)
        assertNotEquals("ids must be unique", id1, id2)
        assertNotEquals("ids must be unique", id2, id3)
        assertNotEquals("ids must be unique", id1, id3)
    }

    @Test
    fun `hostSchedule descriptor bytes len must match (UTF-8 safety)`() {
        // Sprint 28.4 调试发现:String(byteArray, offset, count, charset) 中
        // count 必须 = byteArray.length
        val mock = MockHostAPI()
        val adapter = JnaHostAPIAdapter(mock)
        val h = adapter.allocateHandle()
        val descriptor = "test descriptor"
        val bytes = descriptor.toByteArray()  // "test descriptor" = 15 ASCII bytes
        assertEquals(15, bytes.size)

        val id = adapter.hostSchedule(
            host_handle = h,
            taskDescriptorBytes = bytes,
            taskDescriptorLen = bytes.size  // 重要:必须 == bytes.size
        )
        assertTrue("schedule_id > 0", id > 0)
        assertEquals(descriptor, mock.scheduleCalls.poll())
    }

    @Test
    fun `JnaHostAPIAdapter package cohesion for Sprint28_7_`() {
        // 验证 3 个新函数都在 JnaHostAPIAdapter 里
        val cls = JnaHostAPIAdapter::class.java
        assertNotNull(cls.getDeclaredMethod(
            "hostSchedule", java.lang.Long.TYPE,
            ByteArray::class.java, java.lang.Integer.TYPE
        ))
        assertNotNull(cls.getDeclaredMethod(
            "hostCancelSchedule", java.lang.Long.TYPE, java.lang.Long.TYPE
        ))
        assertNotNull(cls.getDeclaredMethod(
            "hostPollSchedule", java.lang.Long.TYPE, java.lang.Long.TYPE,
            ByteBuffer::class.java, java.lang.Integer.TYPE
        ))
    }
}