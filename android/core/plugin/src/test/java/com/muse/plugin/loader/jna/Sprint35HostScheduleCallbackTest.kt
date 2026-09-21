// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Sprint35HostScheduleCallbackTest — Sprint 35+ JnaHostAPIAdapter host_schedule callback 接入
//
// 验证 plugin → Muse 异步调度的完整 C-ABI 签名(per Plugin-SPI-Protocol-Spec.md §3.5):
//   int64_t host_schedule(handle, delay_ms, task_json, task_json_len, user_data, callback)
//
// 覆盖路径:
//   1. 返回 schedule_id > 0(plugin 拿到 id 可后续 cancel/poll)
//   2. handle 无效 / descriptor null 返 0(不 invoke callback)
//   3. callback 在 task 完成时同步 invoke 一次(result_json 含 status + durationMs)
//   4. cancel 后 callback 也 invoke 一次(status=cancelled)— 不必再 poll
//   5. user_data 原样回传到 callback(plugin 用作 closure state)
//   6. 多调度并发去重(schedule_id 唯一)— 不会重复 invoke 同一 callback
//
// 配套:
//   - Sprint 35+ HostScheduleCallback JNA Callback interface
//   - HostAPI.scheduleDelayedWithCallback(对齐 C-ABI 完整签名)
//   - ScheduledTaskRegistry.scheduleWithCallback(完成后 invoke callback)
//   - JnaHostAPIAdapter.hostScheduleWithCallback(C-ABI marshal)

package com.muse.plugin.loader.jna

import com.muse.plugin.HostAPI
import com.muse.plugin.LogLevel
import com.muse.plugin.NetPolicy
import com.muse.plugin.NetRequest
import com.muse.plugin.NetResponse
import com.muse.plugin.PersonaInfo
import com.sun.jna.Pointer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class Sprint35HostScheduleCallbackTest {

    /**
     * MockHostAPI — 完整实装 Sprint 35+ scheduleDelayedWithCallback
     *
     * 用 ScheduledTaskRegistry 实装真异步调度(callback invoke 路径),
     * 让测试能验证"完成 → callback 触发"全链路。
     */
    private class MockHostAPI : HostAPI {
        val scheduleWithCallbackCalls = ConcurrentLinkedQueue<ScheduleCallbackCall>()
        val cancelCalls = java.util.Collections.synchronizedList(java.util.ArrayList<Long>())
        val pollCalls = ConcurrentLinkedQueue<Long>()

        override fun log(level: LogLevel, msg: String, vararg kv: Pair<String, String>) {}
        override fun secureStore(key: String, value: ByteArray): Boolean = true
        override fun secureLoad(key: String): ByteArray? = null
        override fun secureDelete(key: String): Boolean = true
        override fun net(policy: NetPolicy, req: NetRequest): NetResponse =
            NetResponse(200, emptyMap(), ByteArray(0))
        override fun schedule(task: () -> Unit): Boolean { task(); return true }
        override fun scheduleDelayed(taskDescriptor: String): Long = 0L

        /**
         * Sprint 35+:用 ScheduledTaskRegistry 实装 callback invoke
         */
        override fun scheduleDelayedWithCallback(
            taskDescriptor: String,
            delayMs: Long,
            callback: HostScheduleCallback?,
            userData: Pointer?
        ): Long {
            scheduleWithCallbackCalls.add(
                ScheduleCallbackCall(taskDescriptor, delayMs, callback, userData)
            )
            return ScheduledTaskRegistry.scheduleWithCallback(
                descriptor = taskDescriptor,
                delayMs = delayMs,
                callback = callback,
                userData = userData,
                dispatcher = { desc ->
                    // 简化 dispatcher:返固定 result JSON
                    """{"demo":"ok","descriptor_len":${desc.length}}"""
                }
            )
        }

        override fun cancelScheduled(scheduleId: Long): Int {
            cancelCalls.add(scheduleId)
            return ScheduledTaskRegistry.cancel(scheduleId)
        }

        override fun pollScheduled(scheduleId: Long): String? {
            pollCalls.add(scheduleId)
            return ScheduledTaskRegistry.poll(scheduleId)
        }

        override fun metrics(name: String, value: Double, vararg kv: Pair<String, String>) {}
        override fun now(): Long = System.nanoTime()
        override fun uuid(): String = "test-uuid"
        override fun personaInfo(): PersonaInfo = PersonaInfo("p", "n", false, "u")
    }

    data class ScheduleCallbackCall(
        val descriptor: String,
        val delayMs: Long,
        val callback: HostScheduleCallback?,
        val userData: Pointer?
    )

    private lateinit var mock: MockHostAPI
    private lateinit var adapter: JnaHostAPIAdapter

    @Before
    fun setUp() {
        mock = MockHostAPI()
        adapter = JnaHostAPIAdapter(mock)
    }

    @After
    fun tearDown() {
        ScheduledTaskRegistry.shutdown()
    }

    @Test
    fun `hostScheduleWithCallback returns schedule_id greater than zero`() {
        val h = adapter.allocateHandle()
        val descriptor = """{"taskId":"test-1","type":"custom","payload":{}}"""
        val cb = HostScheduleCallback { _, _, _ -> }
        val id = adapter.hostScheduleWithCallback(
            host_handle = h,
            delayMs = 10,
            taskDescriptorBytes = descriptor.toByteArray(),
            taskDescriptorLen = descriptor.length,
            userData = null,
            callback = cb
        )
        assertTrue("schedule_id must be > 0, got $id", id > 0)
        assertEquals(1, mock.scheduleWithCallbackCalls.size)
    }

    @Test
    fun `hostScheduleWithCallback with invalid handle returns 0`() {
        val cb = HostScheduleCallback { _, _, _ -> }
        val id = adapter.hostScheduleWithCallback(
            host_handle = 999L,
            delayMs = 0,
            taskDescriptorBytes = "{}".toByteArray(),
            taskDescriptorLen = 2,
            userData = null,
            callback = cb
        )
        assertEquals("invalid handle should return 0", 0L, id)
    }

    @Test
    fun `hostScheduleWithCallback with null descriptor returns 0`() {
        val h = adapter.allocateHandle()
        val cb = HostScheduleCallback { _, _, _ -> }
        val id = adapter.hostScheduleWithCallback(
            host_handle = h,
            delayMs = 0,
            taskDescriptorBytes = null,
            taskDescriptorLen = 0,
            userData = null,
            callback = cb
        )
        assertEquals("null descriptor should return 0", 0L, id)
    }

    @Test
    fun `callback invoked synchronously after task completes with status completed`() {
        val h = adapter.allocateHandle()
        val descriptor = """{"taskId":"inv-1","type":"custom"}"""

        val invokedCount = AtomicLong(0)
        var resultJson = ""
        val latch = CountDownLatch(1)
        val cb = HostScheduleCallback { _, result, _ ->
            invokedCount.incrementAndGet()
            resultJson = result ?: ""
            latch.countDown()
        }

        val id = adapter.hostScheduleWithCallback(
            host_handle = h,
            delayMs = 10,
            taskDescriptorBytes = descriptor.toByteArray(),
            taskDescriptorLen = descriptor.length,
            userData = null,
            callback = cb
        )
        assertTrue("id > 0", id > 0)

        // 等待 callback invoke(executor 单线程异步,给 1s timeout)
        assertTrue("callback should be invoked within 1s", latch.await(1, TimeUnit.SECONDS))

        // 验证:callback invoke 1 次 + result_json 含 status="completed"
        assertEquals("callback should be invoked exactly once", 1L, invokedCount.get())
        assertTrue(
            "result_json should contain 'completed', got: $resultJson",
            resultJson.contains("\"status\":\"completed\"")
        )
        assertTrue(
            "result_json should contain scheduleId=$id, got: $resultJson",
            resultJson.contains("\"scheduleId\":$id")
        )
    }

    @Test
    fun `callback invoked synchronously after cancel with status cancelled`() {
        val h = adapter.allocateHandle()
        val descriptor = """{"taskId":"cancel-1","type":"custom","delay_ms":10000}"""  // 10s 延迟

        var invokedCount = 0
        var resultJson = ""
        val latch = CountDownLatch(1)
        val cb = HostScheduleCallback { _, result, _ ->
            invokedCount++
            resultJson = result ?: ""
            latch.countDown()
        }

        val id = adapter.hostScheduleWithCallback(
            host_handle = h,
            delayMs = 10000,  // 长延迟,确保 task 还在 pending
            taskDescriptorBytes = descriptor.toByteArray(),
            taskDescriptorLen = descriptor.length,
            userData = null,
            callback = cb
        )
        assertTrue("id > 0", id > 0)

        // cancel 后 callback 应被 invoke 一次(status=cancelled)
        val cancelRc = adapter.hostCancelSchedule(h, id)
        assertEquals("cancel pending task should return 1", 1, cancelRc)

        // 等待 cancel 后的 callback invoke
        assertTrue("cancel-callback should be invoked within 1s", latch.await(1, TimeUnit.SECONDS))

        assertEquals("callback should be invoked exactly once (cancel)", 1, invokedCount)
        assertTrue(
            "result_json should contain 'cancelled', got: $resultJson",
            resultJson.contains("\"status\":\"cancelled\"")
        )
    }

    @Test
    fun `user_data pointer passes through to callback unchanged`() {
        val h = adapter.allocateHandle()
        val descriptor = """{"taskId":"ud-1","type":"custom"}"""

        // 用 Pointer.createConstant 模拟 plugin 端的 opaque pointer
        // 真实生产 plugin 可能 malloc 一段内存;这里用 createConstant 安全(不需 free)
        val sentinelAddr = 0xDEADBEEFL
        val userData = Pointer.createConstant(sentinelAddr)

        var receivedUserData: Pointer? = null
        val latch = CountDownLatch(1)
        val cb = HostScheduleCallback { ud, _, _ ->
            receivedUserData = ud
            latch.countDown()
        }

        val id = adapter.hostScheduleWithCallback(
            host_handle = h,
            delayMs = 10,
            taskDescriptorBytes = descriptor.toByteArray(),
            taskDescriptorLen = descriptor.length,
            userData = userData,
            callback = cb
        )
        assertTrue("id > 0", id > 0)

        assertTrue("callback should be invoked within 1s", latch.await(1, TimeUnit.SECONDS))

        // 验证:user_data 原样回传(同一个 Pointer 实例)
        assertNotNull("user_data should be passed through", receivedUserData)
        assertEquals(
            "user_data address should match (0xDEADBEEF)",
            0xDEADBEEFL,
            Pointer.nativeValue(receivedUserData!!)
        )
    }

    @Test
    fun `multiple concurrent schedules produce unique schedule_ids`() {
        val h = adapter.allocateHandle()
        val descriptor = """{"taskId":"multi-1","type":"custom"}"""
        val cb = HostScheduleCallback { _, _, _ -> }

        val ids = (1..5).map {
            adapter.hostScheduleWithCallback(
                host_handle = h,
                delayMs = 10,
                taskDescriptorBytes = descriptor.toByteArray(),
                taskDescriptorLen = descriptor.length,
                userData = null,
                callback = cb
            )
        }
        // 验证:全部 > 0 且唯一
        ids.forEach { assertTrue("each id must be > 0, got $it", it > 0) }
        assertEquals("all ids must be unique", ids.size, ids.toSet().size)
    }

    @Test
    fun `callback exception does not crash Muse`() {
        val h = adapter.allocateHandle()
        val descriptor = """{"taskId":"throw-1","type":"custom"}"""

        val cb = HostScheduleCallback { _, _, _ ->
            throw RuntimeException("plugin-side bug")
        }

        val id = adapter.hostScheduleWithCallback(
            host_handle = h,
            delayMs = 10,
            taskDescriptorBytes = descriptor.toByteArray(),
            taskDescriptorLen = descriptor.length,
            userData = null,
            callback = cb
        )
        assertTrue("id > 0 even when callback will throw", id > 0)

        // 等待 callback invoke(异常会被 ScheduledTaskRegistry 吞掉)
        Thread.sleep(200)

        // 验证:task 状态仍是 completed(executor 没崩)— 用 mock 的 pollScheduled 直查
        val status = mock.pollScheduled(id)
        assertNotNull("status should be set even after callback throws", status)
        assertTrue(
            "status should contain 'completed' (callback throw swallowed), got: $status",
            status!!.startsWith("completed:")
        )
    }

    @Test
    fun `JnaHostAPIAdapter exposes hostScheduleWithCallback reflection method`() {
        val cls = JnaHostAPIAdapter::class.java
        val method = cls.getDeclaredMethod(
            "hostScheduleWithCallback",
            java.lang.Long.TYPE,
            java.lang.Integer.TYPE,
            ByteArray::class.java,
            java.lang.Integer.TYPE,
            Pointer::class.java,
            HostScheduleCallback::class.java
        )
        assertNotNull("hostScheduleWithCallback must be declared", method)
        assertEquals("return type must be long", java.lang.Long.TYPE, method.returnType)
    }
}
