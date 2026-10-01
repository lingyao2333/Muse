// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// JnaHongyuanAutoTuneClientTest — Sprint 26.5/27 AutoTune 三件套单测
//
// 覆盖:
// - GetAutoTuneSuggestions:JSON 请求 → JSON 响应(JNA 接口对齐)
// - AcceptSuggestion:JSON 请求 → JSON 响应
// - TriggerAutoTune:JSON 请求 → trigger envelope 响应(Sprint 27 P0-1)
// - 入参被记录到 mockInputs,允许后续断言 JSON 字段
//
// 不依赖 JNA native lib(JVM mock,assumeTrue canUseJnaMemory 跳过)

package com.hongyuan.sdk.v45

import com.sun.jna.Pointer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class JnaHongyuanAutoTuneClientTest {

    @Before
    fun skipIfNoJna() {
        // 与 MemoryBackend 一致:JVM 单测需要 jnidispatch.dll,整个 class 跳过
        // 真实 JNA 验证在 emulator androidTest(RealJnaLoadTest.kt)
        assumeTrue("Skipped on JVM (needs JNA Memory)", canUseJnaMemory())
    }

    private fun canUseJnaMemory(): Boolean = try {
        Class.forName("com.sun.jna.Memory").getDeclaredConstructor(Long::class.javaPrimitiveType).newInstance(8L)
        true
    } catch (e: Throwable) {
        false
    }

    @Test
    fun `getAutoTuneSuggestions records JSON input to C-ABI`() {
        val native = MockAutoTuneNative()
        val client = JnaHongyuanAutoTuneClient(native, handle = 1L)

        val request = """{"since_ms":1700000000000,"status_filter":"pending"}"""
        client.getAutoTuneSuggestions(request)

        assertEquals(listOf(request), native.suggestionsInputs)
    }

    @Test
    fun `acceptSuggestion records JSON input to C-ABI`() {
        val native = MockAutoTuneNative()
        val client = JnaHongyuanAutoTuneClient(native, handle = 1L)

        val request = """{"suggestion_id":"s1","actor":"localrsi","scope":"device"}"""
        client.acceptSuggestion(request)

        assertEquals(listOf(request), native.acceptInputs)
    }

    @Test
    fun `triggerAutoTune on_demand mode records JSON input to C-ABI`() {
        val native = MockAutoTuneNative()
        val client = JnaHongyuanAutoTuneClient(native, handle = 1L)

        val request = """{"mode":"on_demand"}"""
        client.triggerAutoTune(request)

        assertEquals(listOf(request), native.triggerInputs)
    }

    @Test
    fun `triggerAutoTune daily mode records different JSON input`() {
        val native = MockAutoTuneNative()
        val client = JnaHongyuanAutoTuneClient(native, handle = 1L)

        client.triggerAutoTune("""{"mode":"daily"}""")
        client.triggerAutoTune("""{"mode":"on_feedback"}""")

        assertEquals(
            listOf("""{"mode":"daily"}""", """{"mode":"on_feedback"}"""),
            native.triggerInputs,
        )
    }

    @Test
    fun `triggerAutoTune null pointer from mock returns null gracefully`() {
        val native = MockAutoTuneNative()
        val client = JnaHongyuanAutoTuneClient(native, handle = 0L)

        val result = client.triggerAutoTune("""{"mode":"on_demand"}""")

        assertTrue("null cstring should yield null gracefully", result == null)
    }
}

/**
 * AutoTune 三件套 mock(JVM 单元测试用,不依赖 jnidispatch.dll)
 */
internal class MockAutoTuneNative(
    val suggestionsInputs: MutableList<String> = mutableListOf(),
    val acceptInputs: MutableList<String> = mutableListOf(),
    val triggerInputs: MutableList<String> = mutableListOf(),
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

    override fun HongyuanSDK_GetAutoTuneSuggestions(handle: Long, requestJSON: String): Pointer? {
        suggestionsInputs.add(requestJSON)
        return null  // JVM mock 不返回 Pointer
    }

    override fun HongyuanSDK_AcceptSuggestion(handle: Long, requestJSON: String): Pointer? {
        acceptInputs.add(requestJSON)
        return null
    }

    override fun HongyuanSDK_TriggerAutoTune(handle: Long, requestJSON: String): Pointer? {
        triggerInputs.add(requestJSON)
        return null
    }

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
    override fun HongyuanSDK_DualModelConfigure(handle: Long, configJSON: String): Pointer? = null
    override fun HongyuanSDK_DualModelStream(handle: Long, inputJSON: String): Pointer? = null
    // Hybrid 2 个
    override fun HongyuanSDK_GetHybridDispatcherStats(handle: Long): Pointer? = null
    override fun HongyuanSDK_UnregisterHybridDispatcher(handle: Long): Int = 0
    // Memory 1 个
    override fun HongyuanSDK_MemoryGetByID(handle: Long, entryID: String): Pointer? = null
    override fun HongyuanSDK_GetPluginEntry(handle: Long): Pointer? = null

    override fun HongyuanSDK_CStringIsOwned(p: Pointer): Int = 0
    override fun HongyuanSDK_FreeCString(p: Pointer) { /* no-op */ }
}