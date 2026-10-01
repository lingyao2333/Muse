// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// JnaHongyuanPluginEntryClientTest — Sprint 27.7+ PluginEntry envelope 单测
//
// 覆盖:
// - getPluginEntry 在 mock 返回 ok envelope 时 client 返 envelope 字符串
// - getPluginEntry 在 mock 返回 null 时 client 返 null(不抛异常,Sprint 27.7+ 分层策略)
// - getPluginEntry 在 mock 返回 ok=false error envelope 时 client 返 error envelope 原样
// - parseEnvelope 正确反序列化 ok=true / ok=false 两种 envelope
// - 真 JNA round-trip(emulator androidTest)在 RealJnaLoadTest.test13 验证

package com.hongyuan.sdk.v45

import com.sun.jna.Memory
import com.sun.jna.Pointer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class JnaHongyuanPluginEntryClientTest {

    @Before
    fun skipIfNoJna() {
        assumeTrue("Skipped on JVM (needs JNA Memory)", canUseJnaMemory())
    }

    private fun canUseJnaMemory(): Boolean = try {
        Class.forName("com.sun.jna.Memory").getDeclaredConstructor(Long::class.javaPrimitiveType).newInstance(8L)
        true
    } catch (e: Throwable) {
        false
    }

    @Test
    fun `getPluginEntry returns envelope JSON when mock returns ok envelope`() {
        // mock 返 ok envelope JSON — wrapper 应原样返 envelope(让 caller parse)
        val raw = """{"ok":true,"plugin":{"name":"grandsource-default","version":"v45.32","type":"builtin","status":"active","capabilities":["infer","memory"]},"error":""}"""
        val native = MockPluginEntryNative(cstringResponse = raw)
        val client = JnaHongyuanPluginEntryClient(native, handle = 1L)

        val envelope = client.getPluginEntry()

        assertNotNull("getPluginEntry must return non-null envelope string", envelope)
        assertTrue(
            "envelope should contain ok=true, got: $envelope",
            envelope!!.contains("\"ok\":true"),
        )
        assertTrue(
            "envelope should contain plugin name grandsource-default, got: $envelope",
            envelope.contains("grandsource-default"),
        )
    }

    @Test
    fun `getPluginEntry returns null when C-ABI returns null pointer`() {
        // mock 返 null(cstring 不存在)— Sprint 27.7+ wrapper 不抛异常,返 null
        val native = MockPluginEntryNative(cstringResponse = null)
        val client = JnaHongyuanPluginEntryClient(native, handle = 1L)

        val envelope = client.getPluginEntry()

        assertNull("getPluginEntry must return null when C-ABI fails", envelope)
    }

    @Test
    fun `getPluginEntry returns error envelope when C-ABI returns ok=false`() {
        // mock 返 ok=false error envelope — wrapper 原样返(由 caller 决定如何处理)
        val raw = """{"ok":false,"plugin":null,"error":"SDK initialization failed"}"""
        val native = MockPluginEntryNative(cstringResponse = raw)
        val client = JnaHongyuanPluginEntryClient(native, handle = 1L)

        val envelope = client.getPluginEntry()

        assertNotNull("wrapper must pass error envelope through (not throw)", envelope)
        assertTrue(
            "envelope should contain ok=false, got: $envelope",
            envelope!!.contains("\"ok\":false"),
        )
        assertTrue(
            "envelope should contain error message, got: $envelope",
            envelope.contains("SDK initialization failed"),
        )
    }

    @Test
    fun `parseEnvelope returns PluginEntryEnvelope for ok=true`() {
        val raw = """{"ok":true,"plugin":{"name":"grandsource-default","version":"v45.32","type":"builtin","status":"active","capabilities":["infer","memory","decide"]},"error":""}"""
        val native = MockPluginEntryNative()
        val client = JnaHongyuanPluginEntryClient(native, handle = 1L)

        val env = client.parseEnvelope(raw)

        assertNotNull("parseEnvelope must not return null for valid JSON", env)
        assertTrue("ok should be true, got: ${env!!.ok}", env.ok)
        assertEquals("", env.error)
        assertNotNull("plugin should not be null for ok envelope", env.plugin)
        assertEquals("grandsource-default", env.plugin!!.name)
        assertEquals("v45.32", env.plugin.version)
        assertEquals("builtin", env.plugin.type)
        assertEquals("active", env.plugin.status)
        assertEquals(3, env.plugin.capabilities.size)
        assertTrue(env.plugin.capabilities.contains("infer"))
    }

    @Test
    fun `parseEnvelope returns PluginEntryEnvelope for ok=false`() {
        val raw = """{"ok":false,"plugin":null,"error":"some failure"}"""
        val native = MockPluginEntryNative()
        val client = JnaHongyuanPluginEntryClient(native, handle = 1L)

        val env = client.parseEnvelope(raw)

        assertNotNull("parseEnvelope must not return null for valid error JSON", env)
        assertFalse("ok should be false, got: ${env!!.ok}", env.ok)
        assertNull("plugin should be null for ok=false, got: ${env.plugin}", env.plugin)
        assertEquals("some failure", env.error)
    }

    @Test
    fun `parseEnvelope returns null for invalid JSON`() {
        val native = MockPluginEntryNative()
        val client = JnaHongyuanPluginEntryClient(native, handle = 1L)

        val env = client.parseEnvelope("not valid json {{{")

        assertNull("parseEnvelope must return null for invalid JSON", env)
    }

    @Test
    fun `parseEnvelope returns null for blank input`() {
        val native = MockPluginEntryNative()
        val client = JnaHongyuanPluginEntryClient(native, handle = 1L)

        assertNull("parseEnvelope must return null for null input", client.parseEnvelope(null))
        assertNull("parseEnvelope must return null for empty input", client.parseEnvelope(""))
        assertNull("parseEnvelope must return null for blank input", client.parseEnvelope("   "))
    }
}

/**
 * PluginEntry mock(Sprint 27.7+ 支持返自定义 cstring)
 *
 * 默认返 null(模拟 C-ABI 失败);可传 cstringResponse 注入 envelope JSON。
 */
internal class MockPluginEntryNative(
    private val cstringResponse: String? = null,
) : HongyuanV45Native {
    // Sprint 59 GAP-1.6 流式接口 stub
    override fun HongyuanSDK_HybridCompleteStreamStart(prefix: String, input: String, mode: Int): Int = -2
    override fun HongyuanSDK_HybridCompleteStreamNext(id: Int): Pointer? = null
    override fun HongyuanSDK_HybridCompleteStreamEnd(id: Int): Int = 0

    // Sprint 57/58 接口扩容 stub(GAP-1.5 remote BYO 直连)
    override fun HongyuanSDK_New(apiKey: String, baseURL: String): Long = 0L
    override fun HongyuanSDK_HybridComplete(prefix: String, input: String, mode: Int): Pointer? = null

    override fun HongyuanSDK_RegisterHybridDispatcher(handle: Long, configJSON: String): Int = 0
    override fun HongyuanSDK_MemoryStoreEntry(handle: Long, entryJSON: String): Pointer? = null
    override fun HongyuanSDK_MemoryRetrieveByQuery(handle: Long, queryJSON: String): Pointer? = null
    override fun HongyuanSDK_DualModelDecide(handle: Long, inputJSON: String): Pointer? = null
    override fun HongyuanSDK_MemoryEvolve(handle: Long, threshold: Int): Pointer? = null
    override fun HongyuanSDK_MemoryReverseChainGet(handle: Long, inputJSON: String): Pointer? = null
    override fun HongyuanSDK_MemoryAdaptiveRank(handle: Long, inputJSON: String): Pointer? = null
    override fun HongyuanSDK_PredicateCacheConfigure(handle: Long, configJSON: String): Pointer? = null
    override fun HongyuanSDK_PredicateCacheStats(handle: Long): Pointer? = null
    override fun HongyuanSDK_GetAutoTuneSuggestions(handle: Long, requestJSON: String): Pointer? = null
    override fun HongyuanSDK_AcceptSuggestion(handle: Long, requestJSON: String): Pointer? = null
    override fun HongyuanSDK_TriggerAutoTune(handle: Long, requestJSON: String): Pointer? = null
    override fun HongyuanSDK_CognitiveOrchestratorDecide(handle: Long, requestJSON: String): Pointer? = null
    override fun HongyuanSDK_CognitiveOrchestratorDecideBatch(handle: Long, requestJSON: String): Pointer? = null

    // ============ Sprint 22 v45.13 memory_links.go 4 个 ============
    override fun HongyuanSDK_MemoryAddLink(handle: Long, linkJSON: String): Pointer? = null
    override fun HongyuanSDK_MemoryGetLinks(handle: Long, entryID: String): Pointer? = null
    override fun HongyuanSDK_MemoryGetReverseLinks(handle: Long, entryID: String): Pointer? = null
    override fun HongyuanSDK_MemoryRemoveLink(handle: Long, sourceID: String, targetID: String, linkType: String): Pointer? = null

    // ============ Sprint 22 v45.13 memory_decay.go 4 个 ============
    override fun HongyuanSDK_DecayConfigure(handle: Long, configJSON: String): Pointer? = null
    override fun HongyuanSDK_DecayApply(handle: Long): Pointer? = null
    override fun HongyuanSDK_DecaySweep(handle: Long, sweepJSON: String): Pointer? = null
    override fun HongyuanSDK_DecayStats(handle: Long): Pointer? = null

    // ============ Sprint 22 v45.15 quota.go 2 个 ============
    override fun HongyuanSDK_QuotaGet(tenantID: String): Pointer? = null
    override fun HongyuanSDK_QuotaCharge(tenantID: String): Int = 0

    // ============ Sprint 22 v45.15 tenant.go 6 个 ============
    override fun HongyuanSDK_TenantProvision(tenantID: String, planJSON: String): Int = 0
    override fun HongyuanSDK_TenantSuspend(tenantID: String): Int = 0
    override fun HongyuanSDK_TenantResume(tenantID: String): Int = 0
    override fun HongyuanSDK_TenantDelete(tenantID: String): Int = 0
    override fun HongyuanSDK_TenantGet(tenantID: String): Pointer? = null
    override fun HongyuanSDK_TenantList(): Pointer? = null

    // ============ Sprint 22 v45.15 audit.go 1 个 ============
    override fun HongyuanSDK_AuditQuery(tenantID: String, actor: String, sinceISO: String, untilISO: String, limit: Int): Pointer? = null

    // ============ Sprint 21 v45.24 GAP-13 cognitive_orchestrator.go 剩 2 个 ============
    override fun HongyuanSDK_CognitiveOrchestratorChargeTask(handle: Long, requestJSON: String): Pointer? = null
    override fun HongyuanSDK_CognitiveOrchestratorState(handle: Long): Pointer? = null

    // ============ Sprint 23 v45.16 agent_run_with_tools.go 1 个 ============
    override fun HongyuanSDK_AgentRunWithTools(handle: Long, requestJSON: String): Pointer? = null

    // ============ Sprint 23 v45.16 memory_multimodal.go 2 个 ============
    override fun HongyuanSDK_MemoryStoreMultimodal(handle: Long, multimodalJSON: String): Pointer? = null
    override fun HongyuanSDK_MemoryGetMultimodal(handle: Long, entryID: String): Pointer? = null

    // ============ Sprint 24 v45.17 memory_edit.go 2 个 ============
    override fun HongyuanSDK_MemoryDelete(key: String): Int = 0
    override fun HongyuanSDK_MemoryEdit(key: String, value: String, provenanceJSON: String): Int = 0

    // ============ Sprint 25 v45.18 memory_predicate.go 1 个 ============
    override fun HongyuanSDK_PredicateEvaluate(handle: Long, predicatesJSON: String, ruleJSON: String): Pointer? = null

    // ============ Sprint 22-23 补 8 个 binding (Sprint 27 黄金契约 100% 对接) ============
    // DualModel 5 个
    override fun HongyuanSDK_DualModelDelegateWithStrategy(handle: Long, inputJSON: String): Pointer? = null
    override fun HongyuanSDK_DualModelGetHandoffStrategyMetrics(handle: Long): Pointer? = null
    override fun HongyuanSDK_DualModelResetHandoffStrategyMetrics(handle: Long): Pointer? = null
    override fun HongyuanSDK_DualModelConfigure(handle: Long, inputJSON: String): Pointer? = null
    override fun HongyuanSDK_DualModelStream(handle: Long, inputJSON: String): Pointer? = null
    // Hybrid 2 个
    override fun HongyuanSDK_GetHybridDispatcherStats(handle: Long): Pointer? = null
    override fun HongyuanSDK_UnregisterHybridDispatcher(handle: Long): Int = 0
    // Memory 1 个
    override fun HongyuanSDK_MemoryGetByID(handle: Long, entryID: String): Pointer? = null
    override fun HongyuanSDK_GetPluginEntry(handle: Long): Pointer? = cstringResponse?.let { raw ->
            // 把 raw string 写入 JNA Memory,模拟 C-ABI 返 owned cstring
            val bytes = raw.toByteArray(Charsets.UTF_8)
            val mem = Memory((bytes.size + 1).toLong())
            mem.write(0, bytes, 0, bytes.size)
            mem.setByte(bytes.size.toLong(), 0)
            mem.share(0)
        }
    override fun HongyuanSDK_CStringIsOwned(p: Pointer): Int = 1
    override fun HongyuanSDK_FreeCString(p: Pointer) { /* no-op */ }
}