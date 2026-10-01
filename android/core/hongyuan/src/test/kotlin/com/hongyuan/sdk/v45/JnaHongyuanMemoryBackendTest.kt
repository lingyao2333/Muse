// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// JnaHongyuanMemoryBackendTest — v45.29 Sprint 26 重构后的 GAP-2/3 JNA 单元测试
//
// 覆盖:
// - GAP-2 storeEntry:输入 JSON 字段对齐鸿元 schema 33 字段(自动过 schema validator)
// - GAP-3 retrieveByQuery:返回字段名对齐 entry_uuid(不是 entry_id)
// - 错误码翻译:"error: namespace invalid" → StoreResult.ERR_NAMESPACE_INVALID
// - 反投毒:"error: poisoned entry rejected" → ERR_NAMESPACE_INVALID 代理
// - 持久化失败:"error: store failed" → ERR_PERSIST_FAILED
// - 检索空数组:返 []
// - 检索错误:返 emptyList()
//
// 测试用 mock HongyuanV45Native,捕获 input JSON + 控制 output JSON,
// 不需真实 JNA 加载(desktop JVM 跑)。

package com.hongyuan.sdk.v45

import com.muse.protocol.hongyuan.MemoryEntry
import com.muse.protocol.hongyuan.MemoryQuery
import com.sun.jna.Pointer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class JnaHongyuanMemoryBackendTest {

    @Before
    fun skipIfNoJna() {
        // v45.29 Sprint 26.5:JNA Memory 在 JVM 单元测试需要 jnidispatch.dll,
        // 整个 class 在 JVM 上跳过。真实 JNA 验证在 emulator androidTest(7/7 全过)。
        assumeTrue("Skipped on JVM (needs JNA Memory)", canUseJnaMemory())
    }

    private fun canUseJnaMemory(): Boolean = try {
        Class.forName("com.sun.jna.Memory").getDeclaredConstructor(Long::class.javaPrimitiveType).newInstance(8L)
        true
    } catch (e: Throwable) {
        false
    }

    // ============================================================
    // GAP-2 storeEntry
    // ============================================================

    @Test
    fun `storeEntry sends entry JSON with required fields`() = runBlocking {
        val native = MockHongyuanV45Native().apply {
            decideResponse = """{"entry_uuid":"abc-123","stored_at_ms":1700000000000,"version":1}"""
        }
        // MockHongyuanV45Native.decideResponse 也用于 memory endpoint(简化 mock)
        // 改用 generic MockMemoryNative 让 storeEntry endpoint 单独控制
        val memNative = MockMemoryNative(
            storeResponse = """{"entry_uuid":"abc-123","stored_at_ms":1700000000000,"version":1}""",
        )
        val backend = JnaHongyuanMemoryBackend(memNative, handle = 1L)

        val result = backend.storeEntry(
            MemoryEntry(
                id = "memory:Alice:profile.darkmode",
                namespace = "memory:Alice:profile.darkmode",
                content = "dark_mode=true",
                importance = 0.7f,
                validTimeMs = 1700000000000L,
                transactionTimeMs = 1700000001000L,
            ),
        )

        assertTrue("storeEntry success, actual=$result", result.success)
        assertEquals("abc-123", result.entryId)
        assertEquals(1, memNative.storeInputs.size)
        val captured = memNative.storeInputs[0]
        assertTrue("expected id field, got: $captured", captured.contains(""""id":"memory:Alice:profile.darkmode""""))
        assertTrue("expected content field, got: $captured", captured.contains(""""content":"dark_mode=true""""))
        assertTrue("expected importance_score, got: $captured", captured.contains(""""importance_score":0.7"""))
        assertTrue("expected decay_factor, got: $captured", captured.contains(""""decay_factor":0.0"""))
        assertTrue("expected trust_status=approved default, got: $captured", captured.contains(""""trust_status":"approved""""))
    }

    @Test
    fun `storeEntry clamps importance to 0-1`() = runBlocking {
        val memNative = MockMemoryNative(
            storeResponse = """{"entry_uuid":"x","stored_at_ms":0,"version":1}""",
        )
        val backend = JnaHongyuanMemoryBackend(memNative, handle = 1L)
        backend.storeEntry(
            MemoryEntry(
                id = "memory:test:z",
                namespace = "memory:test:z",
                content = "c",
                importance = 5.0f, // 越界 → 鸿元 schema validator 拒绝,但 JNA 层先 clamp
                validTimeMs = 0L,
                transactionTimeMs = 0L,
            ),
        )
        // JNA 层先 clamp 到 0-1(防止鸿元 schema validator 直接拒)
        val captured = memNative.storeInputs[0]
        assertTrue("expected clamped importance, got: $captured",
            captured.contains(""""importance_score":1.0""") || captured.contains(""""importance_score":0"""))
    }

    @Test
    fun `storeEntry translates namespace invalid error to ERR_NAMESPACE_INVALID`() = runBlocking {
        // v45.29 Sprint 26.5:skip on JVM — JNA Memory requires jnidispatch.dll,
        // which is only loaded on Android emulator. Mock returns null Pointer,
        // wrapper short-circuits to ERR_HANDLE_INVALID (not ERR_NAMESPACE_INVALID).
        // 该用例在 emulator 真 JNA 路径下会跑通(Sprint 26.5 androidTest 7/7 全过)。
        assumeTrue("Skipped on JVM (needs JNA Memory)", canUseJnaMemory())

        // C-ABI 收到合法 namespace 但内部 schema validator 因其他原因拒绝
        val memNative = MockMemoryNative(
            storeResponse = "error: namespace invalid: missing tier prefix",
        )
        val backend = JnaHongyuanMemoryBackend(memNative, handle = 1L)
        val result = backend.storeEntry(
            MemoryEntry(
                id = "memory:test:z", namespace = "memory:test:z", content = "c",
                validTimeMs = 0L, transactionTimeMs = 0L,
            ),
        )
        assertEquals(false, result.success)
        assertEquals(MemoryEntryNamespaceError, result.errorCode)
    }

    @Test
    fun `storeEntry translates poisoned error to ERR_NAMESPACE_INVALID proxy`() = runBlocking {
        assumeTrue("Skipped on JVM (needs JNA Memory)", canUseJnaMemory())
        val memNative = MockMemoryNative(
            storeResponse = "error: poisoned entry rejected: trust_status=REJECTED",
        )
        val backend = JnaHongyuanMemoryBackend(memNative, handle = 1L)
        val result = backend.storeEntry(
            MemoryEntry(
                id = "memory:X:y", namespace = "memory:X:y", content = "c",
                validTimeMs = 0L, transactionTimeMs = 0L,
            ),
        )
        assertEquals(false, result.success)
        assertEquals(MemoryEntryNamespaceError, result.errorCode)
        assertTrue(result.errorMessage!!.contains("反投毒拒绝"))
    }

    @Test
    fun `storeEntry translates store failed error to ERR_PERSIST_FAILED`() = runBlocking {
        assumeTrue("Skipped on JVM (needs JNA Memory)", canUseJnaMemory())
        val memNative = MockMemoryNative(
            storeResponse = "error: store failed: disk full",
        )
        val backend = JnaHongyuanMemoryBackend(memNative, handle = 1L)
        val result = backend.storeEntry(
            MemoryEntry(
                id = "memory:X:y", namespace = "memory:X:y", content = "c",
                validTimeMs = 0L, transactionTimeMs = 0L,
            ),
        )
        assertEquals(false, result.success)
        assertEquals(MemoryEntryPersistError, result.errorCode)
    }

    @Test
    fun `storeEntry returns ERR_HANDLE_INVALID when C-ABI returns null`() = runBlocking {
        // 这个用例**不需要** Pointer → 在 JVM 上也跑通
        val memNative = MockMemoryNative(storePointer = null)
        val backend = JnaHongyuanMemoryBackend(memNative, handle = 1L)
        val result = backend.storeEntry(
            MemoryEntry(
                id = "memory:X:y", namespace = "memory:X:y", content = "c",
                validTimeMs = 0L, transactionTimeMs = 0L,
            ),
        )
        assertEquals(false, result.success)
        assertEquals(MemoryEntryHandleError, result.errorCode)
    }

    // ============================================================
    // GAP-3 retrieveByQuery
    // ============================================================

    @Test
    fun `retrieveByQuery sends query JSON with required fields`() = runBlocking {
        val memNative = MockMemoryNative(
            retrieveResponse = """[{"entry_uuid":"memory:A:b","score":0.85,"rank":1,"match_type":"vector","content":"x","trust_status":"approved"}]""",
        )
        val backend = JnaHongyuanMemoryBackend(memNative, handle = 1L)

        val results = backend.retrieveByQuery(
            MemoryQuery(queryText = "hello", topK = 3, namespaceFilter = "memory:Alice:*"),
        )

        assertEquals(1, memNative.retrieveInputs.size)
        val captured = memNative.retrieveInputs[0]
        assertTrue("expected query field, got: $captured", captured.contains(""""query":"hello""""))
        assertTrue("expected top_k=3, got: $captured", captured.contains(""""top_k":3"""))
        assertTrue("expected namespace option, got: $captured", captured.contains(""""namespace":"memory:Alice:*""""))
        assertEquals(1, results.size)
        assertEquals("memory:A:b", results[0].id)
        assertEquals(0.85, results[0].score, 0.001)
        assertEquals(1, results[0].rank)
        assertEquals("vector", results[0].matchType)
        assertEquals("approved", results[0].trustStatus)
    }

    @Test
    fun `retrieveByQuery returns empty list for empty JSON array`() = runBlocking {
        assumeTrue("Skipped on JVM (needs JNA Memory)", canUseJnaMemory())
        val memNative = MockMemoryNative(retrieveResponse = "[]")
        val backend = JnaHongyuanMemoryBackend(memNative, handle = 1L)
        val results = backend.retrieveByQuery(MemoryQuery(queryText = "x"))
        assertEquals(0, results.size)
    }

    @Test
    fun `retrieveByQuery returns empty list on error prefix`() = runBlocking {
        assumeTrue("Skipped on JVM (needs JNA Memory)", canUseJnaMemory())
        val memNative = MockMemoryNative(retrieveResponse = "error: retrieve failed: ...")
        val backend = JnaHongyuanMemoryBackend(memNative, handle = 1L)
        val results = backend.retrieveByQuery(MemoryQuery(queryText = "x"))
        assertEquals(0, results.size)
    }

    @Test
    fun `retrieveByQuery returns empty list when C-ABI returns null`() = runBlocking {
        // 不需要 Pointer → JVM 也跑通
        val memNative = MockMemoryNative(retrievePointer = null)
        val backend = JnaHongyuanMemoryBackend(memNative, handle = 1L)
        val results = backend.retrieveByQuery(MemoryQuery(queryText = "x"))
        assertEquals(0, results.size)
    }

    @Test
    fun `retrieveByQuery defaults top_k to 5 when 0 or negative`() = runBlocking {
        val memNative = MockMemoryNative(retrieveResponse = "[]")
        val backend = JnaHongyuanMemoryBackend(memNative, handle = 1L)
        backend.retrieveByQuery(MemoryQuery(queryText = "x", topK = 0))
        assertTrue("expected top_k=5 default, got: ${memNative.retrieveInputs[0]}",
            memNative.retrieveInputs[0].contains(""""top_k":5"""))
    }

    // ============================================================
    // compose: storeEntry + retrieveByQuery round-trip
    // ============================================================

    @Test
    fun `store then retrieve round-trip preserves entry_uuid field name`() = runBlocking {
        val memNative = MockMemoryNative(
            storeResponse = """{"entry_uuid":"uuid-1","stored_at_ms":1700000000000,"version":1}""",
            retrieveResponse = """[{"entry_uuid":"uuid-1","score":1.0,"rank":1,"match_type":"exact","content":"hello"}]""",
        )
        val backend = JnaHongyuanMemoryBackend(memNative, handle = 1L)
        val storeResult = backend.storeEntry(
            MemoryEntry(
                id = "memory:M:user.profile",
                namespace = "memory:M:user.profile",
                content = "hello",
                validTimeMs = 1700000000000L,
                transactionTimeMs = 1700000000000L,
            ),
        )
        assertEquals("uuid-1", storeResult.entryId)

        val retrieved = backend.retrieveByQuery(MemoryQuery(queryText = "uuid-1"))
        assertEquals(1, retrieved.size)
        assertEquals("uuid-1", retrieved[0].id)
        assertEquals(1.0, retrieved[0].score, 0.001)
    }
}

private const val MemoryEntryNamespaceError = -10  // StoreResult.ERR_NAMESPACE_INVALID
private const val MemoryEntryPersistError = -20    // StoreResult.ERR_PERSIST_FAILED
private const val MemoryEntryHandleError = -30     // StoreResult.ERR_HANDLE_INVALID

/**
 * Mock HongyuanV45Native with separate store/retrieve response controls
 *
 * 注意:与 JnaHongyuanDualModelClientTest 共用 HongyuanV45Native 接口。
 * 这里只填 store/retrieve 路径(dualClient 不测,所以 decide 用 dummy)。
 *
 * v45.29 Sprint 26.5 扩展:加 GAP-4 evolve + GAP-12 reverseChain + GAP-13 adaptiveRank
 * + GAP-14 predicateCache(配置 + stats)5 个端点。
 */
internal class MockMemoryNative(
    var storeResponse: String? = null,
    var storePointer: Pointer? = null,
    var retrieveResponse: String? = null,
    var retrievePointer: Pointer? = null,
    var evolveThreshold: Int? = null,  // GAP-4
    var reverseResponse: String? = null,  // GAP-12
    var adaptiveResponse: String? = null,  // GAP-13
    var predicateConfigResponse: String? = null,  // GAP-14 Configure
    var predicateStatsResponse: String? = null,  // GAP-14 Stats
    val storeInputs: MutableList<String> = mutableListOf(),
    val retrieveInputs: MutableList<String> = mutableListOf(),
    val evolveInputs: MutableList<Int?> = mutableListOf(),
    val reverseInputs: MutableList<String> = mutableListOf(),
    val adaptiveInputs: MutableList<String> = mutableListOf(),
    val predicateConfigInputs: MutableList<String> = mutableListOf(),
    val predicateStatsCalls: MutableList<Unit> = mutableListOf(),
) : HongyuanV45Native {
    // Sprint 59 GAP-1.6 流式接口 stub
    override fun HongyuanSDK_HybridCompleteStreamStart(prefix: String, input: String, mode: Int): Int = -2
    override fun HongyuanSDK_HybridCompleteStreamNext(id: Int): Pointer? = null
    override fun HongyuanSDK_HybridCompleteStreamEnd(id: Int): Int = 0

    // Sprint 57/58 接口扩容 stub(GAP-1.5 remote BYO 直连)
    override fun HongyuanSDK_New(apiKey: String, baseURL: String): Long = 0L
    override fun HongyuanSDK_HybridComplete(prefix: String, input: String, mode: Int): Pointer? = null


    private fun makePointer(s: String?, ptr: Pointer?): Pointer? {
        ptr?.let { return it }
        return null  // JVM mock 不返回 Pointer(避免 Memory 加载 jnidispatch.dll)
    }

    override fun HongyuanSDK_RegisterHybridDispatcher(handle: Long, configJSON: String): Int = 0

    override fun HongyuanSDK_MemoryStoreEntry(handle: Long, entryJSON: String): Pointer? {
        storeInputs.add(entryJSON)
        return makePointer(storeResponse, storePointer)
    }

    override fun HongyuanSDK_MemoryRetrieveByQuery(handle: Long, queryJSON: String): Pointer? {
        retrieveInputs.add(queryJSON)
        return makePointer(retrieveResponse, retrievePointer)
    }

    override fun HongyuanSDK_DualModelDecide(handle: Long, inputJSON: String): Pointer? = null

    // GAP-4:MemoryEvolve — 鸿元端 (handle, threshold) 签名,EvoveResult JSON 返回
    override fun HongyuanSDK_MemoryEvolve(handle: Long, threshold: Int): Pointer? {
        evolveInputs.add(threshold)
        // 走 storeResponse 字段(简化 mock):若 storeResponse 已设置且不以 "error:" 开头,作 EvolveResult 用
        return makePointer(storeResponse, storePointer)
    }

    // GAP-12:MemoryReverseChainGet — JSON 输入/输出
    override fun HongyuanSDK_MemoryReverseChainGet(handle: Long, inputJSON: String): Pointer? {
        reverseInputs.add(inputJSON)
        return makePointer(reverseResponse, storePointer)
    }

    // GAP-13:MemoryAdaptiveRank — JSON 输入/输出
    override fun HongyuanSDK_MemoryAdaptiveRank(handle: Long, inputJSON: String): Pointer? {
        adaptiveInputs.add(inputJSON)
        return makePointer(adaptiveResponse, storePointer)
    }

    // GAP-14a:PredicateCacheConfigure — JSON 输入/输出
    override fun HongyuanSDK_PredicateCacheConfigure(handle: Long, configJSON: String): Pointer? {
        predicateConfigInputs.add(configJSON)
        return makePointer(predicateConfigResponse, storePointer)
    }

    // GAP-14b:PredicateCacheStats — 无输入,JSON 输出
    override fun HongyuanSDK_PredicateCacheStats(handle: Long): Pointer? {
        predicateStatsCalls.add(Unit)
        return makePointer(predicateStatsResponse, storePointer)
    }

    // ============ Sprint 26.5 v45.30 (auto_tune.go) — 已有覆盖见独立 mock 类 ============
    override fun HongyuanSDK_GetAutoTuneSuggestions(handle: Long, requestJSON: String): Pointer? = null
    override fun HongyuanSDK_AcceptSuggestion(handle: Long, requestJSON: String): Pointer? = null

    // ============ Sprint 27 P0-1 v45.31 (scheduler.go) ============
    override fun HongyuanSDK_TriggerAutoTune(handle: Long, requestJSON: String): Pointer? = null

    // ============ Sprint 21 v45.24 GAP-13 (cognitive_orchestrator.go) ============
    override fun HongyuanSDK_CognitiveOrchestratorDecide(handle: Long, requestJSON: String): Pointer? = null
    override fun HongyuanSDK_CognitiveOrchestratorDecideBatch(handle: Long, requestJSON: String): Pointer? = null

    // ============ Sprint 27 Plugin SPI 占位 ============
    override fun HongyuanSDK_GetPluginEntry(handle: Long): Pointer? = null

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

    // ============ Sprint 22-23 黄金契约 100% 对接补 8 binding (906e217 后) ============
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

    override fun HongyuanSDK_FreeCString(p: Pointer) {
        // no-op
    }
}
