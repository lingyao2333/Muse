// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// CapabilityDispatcherRegistryTest — Sprint 36+ capability dispatcher 抽象层验证
//
// 验证目标(per project/muse-sprint-38-handoff.md Task 4):
//   1. ✓ CapabilityDispatcher interface 定义清晰(SAM fun interface)
//   2. ✓ CapabilityNames 常量对象包含所有 11 个 capability
//   3. ✓ 每个具体 dispatcher(InferenceDispatcher / DecideDispatcher / KappaDispatcher / MemoryStoreDispatcher / etc.)
//      持有 invoke lambda + 独立错误处理
//   4. ✓ CapabilityDispatcherRegistry.registeredCapabilities() 包含全部 dispatcher
//   5. ✓ registry.get(unknown_cap) 返回 null(不抛)
//   6. ✓ registry.dispatch(unknown_cap) 抛 PluginException(INTERNAL_ERROR)
//   7. ✓ registry.dispatch(known_cap) 走 dispatcher → invoke lambda
//   8. ✓ invoke lambda 返回 null → dispatcher 抛 PluginException
//
// 注:这是 Sprint 36+ 抽象层的 v1 测试。后续 Sprint 36+ 后期会扩展:
//   - typed request/response(不再用 inputJson)
//   - 流式 dispatcher
//   - PluginManager.get(capName) → dispatcher 暴露
//   - 异步 dispatcher(suspend fun)

package com.muse.plugin.capability

import com.muse.plugin.ErrorCode
import com.muse.plugin.PluginException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class CapabilityDispatcherRegistryTest {

    /**
     * Test helper:用 lambda 模拟 invoke
     * 返回 (calls, lambda) — calls 记录 (capName, inputJson) 元组
     */
    private data class InvokeStub(
        val calls: MutableList<Pair<String, String>>,
        val mockOutput: () -> String?,
        val invoke: (String, String) -> String?
    )

    private fun makeStub(output: String? = "{\"mock\":true}"): InvokeStub {
        val calls = mutableListOf<Pair<String, String>>()
        return InvokeStub(
            calls = calls,
            mockOutput = { output },
            invoke = { capName, inputJson ->
                calls.add(capName to inputJson)
                output
            }
        )
    }

    private lateinit var stub: InvokeStub
    private lateinit var registry: CapabilityDispatcherRegistry

    @Before
    fun setUp() {
        stub = makeStub()
        registry = CapabilityDispatcherRegistry(stub.invoke)
    }

    /**
     * Test 1: CapabilityNames 包含全部 11 个 capability
     */
    @Test
    fun `CapabilityNames ALL contains all 11 capabilities`() {
        val all = CapabilityNames.ALL
        assertEquals("ALL should have 11 entries", 11, all.size)
        assertTrue("INFER in ALL", CapabilityNames.INFER in all)
        assertTrue("INFER_STREAM in ALL", CapabilityNames.INFER_STREAM in all)
        assertTrue("CANCEL in ALL", CapabilityNames.CANCEL in all)
        assertTrue("MEMORY_STORE in ALL", CapabilityNames.MEMORY_STORE in all)
        assertTrue("MEMORY_RETRIEVE in ALL", CapabilityNames.MEMORY_RETRIEVE in all)
        assertTrue("MEMORY_EVOLVE in ALL", CapabilityNames.MEMORY_EVOLVE in all)
        assertTrue("DECIDE in ALL", CapabilityNames.DECIDE in all)
        assertTrue("KAPPA_COMPUTE in ALL", CapabilityNames.KAPPA_COMPUTE in all)
        assertTrue("RSIL1_ITERATE in ALL", CapabilityNames.RSIL1_ITERATE in all)
        assertTrue("LORA_TRAIN in ALL", CapabilityNames.LORA_TRAIN in all)
        assertTrue("LORA_APPLY in ALL", CapabilityNames.LORA_APPLY in all)
    }

    /**
     * Test 2: registry 含全部已注册 capability(9 个 dispatcher,不含 INFER_STREAM/CANCEL —
     *   因为它们在 RealJnaSdkBridge 走特殊路径)
     */
    @Test
    fun `registry registeredCapabilities returns all 9 dispatchers`() {
        val registered = registry.registeredCapabilities()
        assertEquals(
            "registry should have 9 dispatchers (no INFER_STREAM, no CANCEL)",
            9, registered.size
        )
        assertTrue("INFER registered", CapabilityNames.INFER in registered)
        assertTrue("DECIDE registered", CapabilityNames.DECIDE in registered)
        assertTrue("KAPPA_COMPUTE registered", CapabilityNames.KAPPA_COMPUTE in registered)
        assertTrue("MEMORY_STORE registered", CapabilityNames.MEMORY_STORE in registered)
        assertTrue("MEMORY_RETRIEVE registered", CapabilityNames.MEMORY_RETRIEVE in registered)
        assertTrue("MEMORY_EVOLVE registered", CapabilityNames.MEMORY_EVOLVE in registered)
        assertTrue("RSIL1_ITERATE registered", CapabilityNames.RSIL1_ITERATE in registered)
        assertTrue("LORA_TRAIN registered", CapabilityNames.LORA_TRAIN in registered)
        assertTrue("LORA_APPLY registered", CapabilityNames.LORA_APPLY in registered)
    }

    /**
     * Test 3: registry.get(known_cap) 返回非 null dispatcher
     */
    @Test
    fun `registry get returns dispatcher for known capability`() {
        val dispatcher = registry.get(CapabilityNames.INFER)
        assertNotNull("infer dispatcher should not be null", dispatcher)
        assertTrue(
            "dispatcher should be InferenceDispatcher",
            dispatcher is InferenceDispatcher
        )
    }

    /**
     * Test 4: registry.get(unknown_cap) 返回 null(不抛)
     */
    @Test
    fun `registry get returns null for unknown capability`() {
        val dispatcher = registry.get("unknown_cap")
        assertNull("unknown dispatcher should be null", dispatcher)
    }

    /**
     * Test 5: registry.dispatch(known_cap) 走 dispatcher → invoke lambda
     */
    @Test
    fun `registry dispatch routes through dispatcher to invoke`() {
        val output = registry.dispatch(CapabilityNames.INFER, """{"id":"test-1"}""")

        assertEquals("output should match mock invoke", "{\"mock\":true}", output)
        assertEquals(
            "invoke should be called once",
            1, stub.calls.size
        )
        assertEquals(
            "call should use infer cap name",
            CapabilityNames.INFER, stub.calls[0].first
        )
        assertEquals(
            "call should pass through inputJson",
            """{"id":"test-1"}""", stub.calls[0].second
        )
    }

    /**
     * Test 6: registry.dispatch(unknown_cap) 抛 PluginException(INTERNAL_ERROR)
     */
    @Test
    fun `registry dispatch throws PluginException for unknown capability`() {
            try {
            registry.dispatch("unknown_cap", "{}")
            fail("should throw PluginException for unknown capability")
        } catch (e: PluginException) {
            assertEquals(
                "error code should be INTERNAL_ERROR",
                ErrorCode.INTERNAL_ERROR, e.errorCode
            )
            assertTrue(
                "error message should mention 'no dispatcher'",
                e.message!!.contains("no dispatcher")
            )
        }
    }

    /**
     * Test 7: invoke lambda 返回 null → dispatcher 抛 PluginException(INTERNAL_ERROR)
     */
    @Test
    fun `dispatcher throws PluginException when invoke returns null`() {
        // 用 null-returning invoke 重建 registry
        val nullRegistry = CapabilityDispatcherRegistry { _, _ -> null }

        try {
            nullRegistry.dispatch(CapabilityNames.INFER, "{}")
            fail("should throw PluginException when invoke returns null")
        } catch (e: PluginException) {
            assertEquals(
                "error code should be INTERNAL_ERROR",
                ErrorCode.INTERNAL_ERROR, e.errorCode
            )
            assertTrue(
                "error message should mention 'returned null'",
                e.message!!.contains("returned null")
            )
        }
    }

    /**
     * Test 8: 所有 dispatcher 都覆盖完整 round-trip
     */
    @Test
    fun `all dispatchers correctly route through invoke`() {
        val testInput = """{"k":"v"}"""
        val expectedOutput = "{\"mock\":true}"

        // 每个 dispatcher dispatch 1 次,验证 stub.calls 累积 9 个不同 cap_name
        listOf(
            CapabilityNames.INFER,
            CapabilityNames.DECIDE,
            CapabilityNames.KAPPA_COMPUTE,
            CapabilityNames.MEMORY_STORE,
            CapabilityNames.MEMORY_RETRIEVE,
            CapabilityNames.MEMORY_EVOLVE,
            CapabilityNames.RSIL1_ITERATE,
            CapabilityNames.LORA_TRAIN,
            CapabilityNames.LORA_APPLY
        ).forEach { cap ->
            val output = registry.dispatch(cap, testInput)
            assertEquals(
                "dispatcher for '$cap' should return mock output",
                expectedOutput, output
            )
        }

        assertEquals(
            "invoke should receive 9 calls (one per dispatcher)",
            9, stub.calls.size
        )
        val calledCaps = stub.calls.map { it.first }.toSet()
        assertEquals(
            "all 9 caps should be called",
            9, calledCaps.size
        )
    }

    /**
     * Test 9: CapabilityDispatcher 是 SAM interface(可用 lambda 构造)
     */
    @Test
    fun `CapabilityDispatcher supports SAM lambda construction`() {
        val customDispatcher = CapabilityDispatcher { input ->
            """{"echo":${input.length}}"""
        }

        val output = customDispatcher.dispatch("""{"hello":"world"}""")
        assertEquals("lambda dispatcher should echo input length", """{"echo":17}""", output)
    }

    /**
     * Test 10: invoke lambda 抛异常 → dispatcher 包装为 PluginException(INTERNAL_ERROR)
     */
    @Test
    fun `dispatcher wraps invoke exception as PluginException`() {
        val errorRegistry = CapabilityDispatcherRegistry { _, _ ->
            throw RuntimeException("plugin-side bug")
        }

        try {
            errorRegistry.dispatch(CapabilityNames.INFER, "{}")
            fail("should wrap invoke exception")
        } catch (e: PluginException) {
            assertEquals(
                "error code should be INTERNAL_ERROR",
                ErrorCode.INTERNAL_ERROR, e.errorCode
            )
            assertTrue(
                "error message should mention dispatch error",
                e.message!!.contains("dispatch error")
            )
            assertTrue(
                "error message should mention original cause",
                e.message!!.contains("plugin-side bug")
            )
        }
    }
}