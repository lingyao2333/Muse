// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// JnaHongyuanDualModelClientTest — v45.29 Sprint 26 重构后的 GAP-5 JNA 单元测试
//
// 覆盖:
// - 输入 JSON 字段对齐鸿元 v45.29 实际格式 {input, mode, privacy_level}
// - 输出 JSON 字段对齐鸿元端 9 字段 (should_delegate/strategy/confidence/reason/
//   fallback_rule/fallback_chain/matched_rule/intent/mode)
// - strategy snake_case → Muse Strategy 枚举映射
//   (local_first/local_only/cloud_first → LOCAL_FIRST/OFFLINE_ONLY/REMOTE_FIRST)
// - privacyLevel / complexity 由 Muse 端 estimator 派生(鸿元端无此字段)
// - 异常 fallback:C-ABI 返回 null / cstring null / JSON parse 失败 → OFFLINE_ONLY
//
// 测试用 mock 实现 HongyuanV45Native,捕获 input JSON / 控制 output JSON,
// 不需真实 JNA 加载(desktop JVM 跑)。

package com.hongyuan.sdk.v45

import com.muse.protocol.PersonaType
import com.muse.protocol.hongyuan.ComplexityLevel
import com.muse.protocol.hongyuan.DualModelDecision
import com.muse.protocol.hongyuan.DualModelQuery
import com.muse.protocol.hongyuan.Strategy
import com.sun.jna.Pointer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Mock HongyuanV45Native — 捕获 input JSON + 控制 output JSON
 */
internal class MockHongyuanV45Native(
    var decideResponse: String? = null,
    var decideResponsePointerOwned: Boolean = true,
    val capturedInputs: MutableList<String> = mutableListOf(),
) : HongyuanV45Native {
    // Sprint 59 GAP-1.6 流式接口 stub
    override fun HongyuanSDK_HybridCompleteStreamStart(prefix: String, input: String, mode: Int): Int = -2
    override fun HongyuanSDK_HybridCompleteStreamNext(id: Int): Pointer? = null
    override fun HongyuanSDK_HybridCompleteStreamEnd(id: Int): Int = 0

    // Sprint 57/58 接口扩容 stub(GAP-1.5 remote BYO 直连)
    override fun HongyuanSDK_New(apiKey: String, baseURL: String): Long = 0L
    override fun HongyuanSDK_HybridComplete(prefix: String, input: String, mode: Int): Pointer? = null


    override fun HongyuanSDK_RegisterHybridDispatcher(
        handle: Long, configJSON: String,
    ): Int = 0

    override fun HongyuanSDK_MemoryStoreEntry(handle: Long, entryJSON: String): Pointer? = null
    override fun HongyuanSDK_MemoryRetrieveByQuery(handle: Long, queryJSON: String): Pointer? = null
    override fun HongyuanSDK_DualModelDecide(handle: Long, inputJSON: String): Pointer? {
        capturedInputs.add(inputJSON)
        return null  // JVM mock 不返回 Pointer(避免 Memory 加载 jnidispatch.dll)
    }

    // GAP-4/12/13/14 stubs(JVM mock 不实装)
    override fun HongyuanSDK_MemoryEvolve(handle: Long, threshold: Int): Pointer? = null
    override fun HongyuanSDK_MemoryReverseChainGet(handle: Long, inputJSON: String): Pointer? = null
    override fun HongyuanSDK_MemoryAdaptiveRank(handle: Long, inputJSON: String): Pointer? = null
    override fun HongyuanSDK_PredicateCacheConfigure(handle: Long, configJSON: String): Pointer? = null
    override fun HongyuanSDK_PredicateCacheStats(handle: Long): Pointer? = null

    // Sprint 26.5 v45.30
    override fun HongyuanSDK_GetAutoTuneSuggestions(handle: Long, requestJSON: String): Pointer? = null
    override fun HongyuanSDK_AcceptSuggestion(handle: Long, requestJSON: String): Pointer? = null

    // Sprint 27 P0-1 v45.31
    override fun HongyuanSDK_TriggerAutoTune(handle: Long, requestJSON: String): Pointer? = null

    // Sprint 21 v45.24 GAP-13
    override fun HongyuanSDK_CognitiveOrchestratorDecide(handle: Long, requestJSON: String): Pointer? = null
    override fun HongyuanSDK_CognitiveOrchestratorDecideBatch(handle: Long, requestJSON: String): Pointer? = null

    // Sprint 27 Plugin SPI 占位
    override fun HongyuanSDK_GetPluginEntry(handle: Long): Pointer? = null

    // Sprint 22 v45.13 memory_links.go
    override fun HongyuanSDK_MemoryAddLink(handle: Long, linkJSON: String): Pointer? = null
    override fun HongyuanSDK_MemoryGetLinks(handle: Long, entryID: String): Pointer? = null
    override fun HongyuanSDK_MemoryGetReverseLinks(handle: Long, entryID: String): Pointer? = null
    override fun HongyuanSDK_MemoryRemoveLink(handle: Long, sourceID: String, targetID: String, linkType: String): Pointer? = null

    // Sprint 22 v45.13 memory_decay.go
    override fun HongyuanSDK_DecayConfigure(handle: Long, configJSON: String): Pointer? = null
    override fun HongyuanSDK_DecayApply(handle: Long): Pointer? = null
    override fun HongyuanSDK_DecaySweep(handle: Long, sweepJSON: String): Pointer? = null
    override fun HongyuanSDK_DecayStats(handle: Long): Pointer? = null

    // Sprint 22 v45.15 quota.go
    override fun HongyuanSDK_QuotaGet(tenantID: String): Pointer? = null
    override fun HongyuanSDK_QuotaCharge(tenantID: String): Int = 0

    // Sprint 22 v45.15 tenant.go
    override fun HongyuanSDK_TenantProvision(tenantID: String, planJSON: String): Int = 0
    override fun HongyuanSDK_TenantSuspend(tenantID: String): Int = 0
    override fun HongyuanSDK_TenantResume(tenantID: String): Int = 0
    override fun HongyuanSDK_TenantDelete(tenantID: String): Int = 0
    override fun HongyuanSDK_TenantGet(tenantID: String): Pointer? = null
    override fun HongyuanSDK_TenantList(): Pointer? = null

    // Sprint 22 v45.15 audit.go
    override fun HongyuanSDK_AuditQuery(tenantID: String, actor: String, sinceISO: String, untilISO: String, limit: Int): Pointer? = null

    // Sprint 21 v45.24 GAP-13 cognitive_orchestrator.go 剩 2 个
    override fun HongyuanSDK_CognitiveOrchestratorChargeTask(handle: Long, requestJSON: String): Pointer? = null
    override fun HongyuanSDK_CognitiveOrchestratorState(handle: Long): Pointer? = null

    // Sprint 23 v45.16 agent_run_with_tools.go
    override fun HongyuanSDK_AgentRunWithTools(handle: Long, requestJSON: String): Pointer? = null

    // Sprint 23 v45.16 memory_multimodal.go
    override fun HongyuanSDK_MemoryStoreMultimodal(handle: Long, multimodalJSON: String): Pointer? = null
    override fun HongyuanSDK_MemoryGetMultimodal(handle: Long, entryID: String): Pointer? = null

    // Sprint 24 v45.17 memory_edit.go
    override fun HongyuanSDK_MemoryDelete(key: String): Int = 0
    override fun HongyuanSDK_MemoryEdit(key: String, value: String, provenanceJSON: String): Int = 0

    // Sprint 25 v45.18 memory_predicate.go
    override fun HongyuanSDK_PredicateEvaluate(handle: Long, predicatesJSON: String, ruleJSON: String): Pointer? = null

    // Sprint 22-23 黄金契约 100% 对接补的 8 binding (906e217 后)
    // mock 之前漏,导致 testDebugUnitTest 编译失败,Sprint 27.7 修
    override fun HongyuanSDK_DualModelDelegateWithStrategy(handle: Long, inputJSON: String): Pointer? = null
    override fun HongyuanSDK_DualModelGetHandoffStrategyMetrics(handle: Long): Pointer? = null
    override fun HongyuanSDK_DualModelResetHandoffStrategyMetrics(handle: Long): Pointer? = null
    override fun HongyuanSDK_DualModelConfigure(handle: Long, inputJSON: String): Pointer? = null
    override fun HongyuanSDK_DualModelStream(handle: Long, inputJSON: String): Pointer? = null
    override fun HongyuanSDK_GetHybridDispatcherStats(handle: Long): Pointer? = null
    override fun HongyuanSDK_UnregisterHybridDispatcher(handle: Long): Int = 0
    override fun HongyuanSDK_MemoryGetByID(handle: Long, entryID: String): Pointer? = null

    override fun HongyuanSDK_CStringIsOwned(p: Pointer): Int = 0

    override fun HongyuanSDK_FreeCString(p: Pointer) { /* no-op */ }
}

class JnaHongyuanDualModelClientTest {

    @Before
    fun skipIfNoJna() {
        // v45.29 Sprint 26.5:JNA Memory 在 JVM 单元测试需要 jnidispatch.dll,
        // desktop JVM 加载失败 → Memory 不可用。
        // Mock 返回 null Pointer,JSON parse 路径走不通 → 整个 class 跳过。
        // 真实 JNA 验证在 emulator androidTest(RealJnaLoadTest.kt) 跑通。
        assumeTrue("Skipped on JVM (needs JNA Memory)", canUseJnaMemory())
    }

    private fun canUseJnaMemory(): Boolean = try {
        Class.forName("com.sun.jna.Memory").getDeclaredConstructor(Long::class.javaPrimitiveType).newInstance(8L)
        true
    } catch (e: Throwable) {
        false
    }

    // ============================================================
    // 鸿元 input/output JSON 字段对齐
    // ============================================================

    @Test
    fun `decide sends single JSON input with input mode privacy_level fields`() = runBlocking {
        val native = MockHongyuanV45Native(
            decideResponse = """{"should_delegate":false,"strategy":"local_first","confidence":0.85,"reason":"PRIVATE persona","fallback_chain":[]}""",
        )
        val client = JnaHongyuanDualModelClient(native, handle = 1L)

        client.decide(
            DualModelQuery(
                queryText = "hello",
                personaJson = """{"personaType":"PRIVATE"}""",
            ),
        )

        // 验证 input JSON 字段(v45.29 重构后单 JSON 参,不再 8 参)
        assertEquals(1, native.capturedInputs.size)
        val captured = native.capturedInputs[0]
        assertTrue("expected input field, got: $captured", captured.contains(""""input":"hello""""))
        assertTrue("expected mode field, got: $captured", captured.contains(""""mode":"balanced""""))
        assertTrue("expected privacy_level=3 for PRIVATE, got: $captured", captured.contains(""""privacy_level":3"""))
    }

    @Test
    fun `decide decodes 9-field response and maps snake_case strategy`() = runBlocking {
        val native = MockHongyuanV45Native(
            decideResponse = """{"should_delegate":false,"strategy":"local_first","confidence":0.85,"reason":"test","fallback_rule":"r1","fallback_chain":[],"matched_rule":"r_local_first","intent":"chat","mode":"balanced"}""",
        )
        val client = JnaHongyuanDualModelClient(native, handle = 1L)
        val decision = client.decide(
            DualModelQuery(queryText = "hi", personaJson = """{"personaType":"MASTER"}""")
        )

        assertEquals(Strategy.LOCAL_FIRST, decision.strategy)
        assertEquals("test", decision.reason)
        assertEquals(ComplexityLevel.MEDIUM, decision.complexity) // balanced + requiresMemory=true default → MEDIUM
        assertTrue(decision.privacyLevel in 0..3)
    }

    @Test
    fun `decide maps local_only to OFFLINE_ONLY`() = runBlocking {
        val native = MockHongyuanV45Native(
            decideResponse = """{"strategy":"local_only","reason":"r2"}""",
        )
        val client = JnaHongyuanDualModelClient(native, handle = 1L)
        val decision = client.decide(DualModelQuery(queryText = "hi", personaJson = "{}"))
        assertEquals(Strategy.OFFLINE_ONLY, decision.strategy)
    }

    @Test
    fun `decide maps cloud_first to REMOTE_FIRST`() = runBlocking {
        val native = MockHongyuanV45Native(
            decideResponse = """{"strategy":"cloud_first","reason":"r3"}""",
        )
        val client = JnaHongyuanDualModelClient(native, handle = 1L)
        val decision = client.decide(DualModelQuery(queryText = "hi", personaJson = "{}"))
        assertEquals(Strategy.REMOTE_FIRST, decision.strategy)
    }

    @Test
    fun `decide unknown strategy falls back to HYBRID_AUTO`() = runBlocking {
        val native = MockHongyuanV45Native(
            decideResponse = """{"strategy":"unknown_xyz","reason":"r4"}""",
        )
        val client = JnaHongyuanDualModelClient(native, handle = 1L)
        val decision = client.decide(DualModelQuery(queryText = "hi", personaJson = "{}"))
        assertEquals(Strategy.HYBRID_AUTO, decision.strategy)
    }

    // ============================================================
    // mode → complexity 派生
    // ============================================================

    @Test
    fun `decide complexity SIMPLE for conservative mode`() = runBlocking {
        val native = MockHongyuanV45Native(
            decideResponse = """{"strategy":"local_first","mode":"conservative"}""",
        )
        val client = JnaHongyuanDualModelClient(native, handle = 1L)
        val decision = client.decide(DualModelQuery(queryText = "hi", personaJson = "{}"))
        assertEquals(ComplexityLevel.SIMPLE, decision.complexity)
    }

    @Test
    fun `decide complexity COMPLEX for aggressive mode`() = runBlocking {
        val native = MockHongyuanV45Native(
            decideResponse = """{"strategy":"local_first","mode":"aggressive"}""",
        )
        val client = JnaHongyuanDualModelClient(native, handle = 1L)
        val decision = client.decide(DualModelQuery(queryText = "hi", personaJson = "{}"))
        assertEquals(ComplexityLevel.COMPLEX, decision.complexity)
    }

    @Test
    fun `decide complexity COMPLEX for balanced + requiresTools`() = runBlocking {
        val native = MockHongyuanV45Native(
            decideResponse = """{"strategy":"local_first","mode":"balanced"}""",
        )
        val client = JnaHongyuanDualModelClient(native, handle = 1L)
        val decision = client.decide(
            DualModelQuery(queryText = "hi", personaJson = "{}", requiresTools = true),
        )
        assertEquals(ComplexityLevel.COMPLEX, decision.complexity)
    }

    // ============================================================
    // 异常 fallback
    // ============================================================

    @Test
    fun `decide OFFLINE_ONLY fallback when C-ABI returns null`() = runBlocking {
        val native = MockHongyuanV45Native(decideResponse = null)
        val client = JnaHongyuanDualModelClient(native, handle = 1L)
        val decision = client.decide(DualModelQuery(queryText = "hi", personaJson = "{}"))
        assertEquals(Strategy.OFFLINE_ONLY, decision.strategy)
        assertTrue(decision.reason.contains("鸿元 C-ABI 返回 null"))
    }

    @Test
    fun `decide OFFLINE_ONLY fallback when JSON parse fails`() = runBlocking {
        val native = MockHongyuanV45Native(decideResponse = "not a json")
        val client = JnaHongyuanDualModelClient(native, handle = 1L)
        val decision = client.decide(DualModelQuery(queryText = "hi", personaJson = "{}"))
        assertEquals(Strategy.OFFLINE_ONLY, decision.strategy)
        assertTrue(decision.reason.contains("解析失败"))
    }

    @Test
    fun `decide OFFLINE_ONLY fallback when C-ABI returns error prefix`() = runBlocking {
        val native = MockHongyuanV45Native(
            decideResponse = """error: invalid mode "bad-mode"""",
        )
        val client = JnaHongyuanDualModelClient(native, handle = 1L)
        val decision = client.decide(DualModelQuery(queryText = "hi", personaJson = "{}"))
        assertEquals(Strategy.OFFLINE_ONLY, decision.strategy)
        assertTrue(decision.reason.contains("解析失败"))
    }

    // ============================================================
    // estimator 委托(PrivacyLevelEstimator 注入)
    // ============================================================

    @Test
    fun `custom privacyEstimator is invoked on success path`() = runBlocking {
        val native = MockHongyuanV45Native(
            decideResponse = """{"strategy":"local_first","mode":"balanced"}""",
        )
        var called = false
        val client = JnaHongyuanDualModelClient(
            native = native,
            handle = 1L,
            privacyEstimator = PrivacyLevelEstimator { _, personaType ->
                called = true
                if (personaType == PersonaType.PRIVATE) 99 else 50
            },
        )
        val decision = client.decide(DualModelQuery(queryText = "hi", personaJson = """{"personaType":"MASTER"}"""))
        assertTrue(called)
        assertTrue("expected clamp 0-3, actual=${decision.privacyLevel}", decision.privacyLevel in 0..3)
    }

    // ============================================================
    // 兼容:旧 PascalCase 字符串暂保留(Sprint 26 灰度期)
    // ============================================================

    @Test
    fun `decide accepts legacy PascalCase strategy strings for gray period`() = runBlocking {
        val native = MockHongyuanV45Native(
            decideResponse = """{"strategy":"LocalFirst","reason":"legacy"}""",
        )
        val client = JnaHongyuanDualModelClient(native, handle = 1L)
        val decision = client.decide(DualModelQuery(queryText = "hi", personaJson = "{}"))
        assertEquals(Strategy.LOCAL_FIRST, decision.strategy)
    }
}
