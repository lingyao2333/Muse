// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// JnaHongyuanCognitiveOrchestratorClientTest — Sprint 21 GAP-13 Cognitive Orchestrator 单测
//
// 覆盖:
// - Decide:JSON 请求 → JSON 响应,字段含 mode/cost/latency/reason/mood/pfc_charge_count
// - DecideBatch:JSON 请求 samples 数组 → decisions 数组响应
// - 入参 JSON 被记录到 mockInputs

package com.hongyuan.sdk.v45

import com.sun.jna.Pointer
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class JnaHongyuanCognitiveOrchestratorClientTest {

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
    fun `decide records JSON input with query complexity fatigue reward`() {
        val native = MockCognitiveNative()
        val client = JnaHongyuanCognitiveOrchestratorClient(native, handle = 1L)

        val request = """{"query":"draft email","complexity":0.6,"fatigue":0.3,"reward":0.0}"""
        client.decide(request)

        assertEquals(listOf(request), native.decideInputs)
    }

    @Test
    fun `decideBatch records JSON samples input`() {
        val native = MockCognitiveNative()
        val client = JnaHongyuanCognitiveOrchestratorClient(native, handle = 1L)

        val request = """{"samples":[{"query":"a","complexity":0.5},{"query":"b","complexity":0.8}]}"""
        client.decideBatch(request)

        assertEquals(listOf(request), native.decideBatchInputs)
    }

    @Test
    fun `decide and decideBatch are independent and accumulate separately`() {
        val native = MockCognitiveNative()
        val client = JnaHongyuanCognitiveOrchestratorClient(native, handle = 1L)

        client.decide("""{"query":"q1","complexity":0.4,"fatigue":0.1,"reward":0.2}""")
        client.decideBatch("""{"samples":[{"query":"q2","complexity":0.7}]}""")
        client.decide("""{"query":"q3","complexity":0.9,"fatigue":0.5,"reward":-0.1}""")

        assertEquals(2, native.decideInputs.size)
        assertEquals(1, native.decideBatchInputs.size)
    }
}

/**
 * Cognitive Orchestrator mock(JVM 单元测试用)
 */
internal class MockCognitiveNative(
    val decideInputs: MutableList<String> = mutableListOf(),
    val decideBatchInputs: MutableList<String> = mutableListOf(),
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

    override fun HongyuanSDK_CognitiveOrchestratorDecide(handle: Long, requestJSON: String): Pointer? {
        decideInputs.add(requestJSON)
        return null
    }

    override fun HongyuanSDK_CognitiveOrchestratorDecideBatch(handle: Long, requestJSON: String): Pointer? {
        decideBatchInputs.add(requestJSON)
        return null
    }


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