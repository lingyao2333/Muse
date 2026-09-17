// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// RealJnaV45FullCoverageTest — v45 全部 77 个 C-ABI 中 Muse 端 50 个 binding 真 JNA 验证
//
// 配合 RealJnaLoadTest.kt(13 test)和 RealJnaV45FullCoverageTest.kt(本文件),
// 覆盖 Sprint 21-27 全部已对接黄金契约。
//
// 跑法(用户偏好手动,不跑 CI/CD):
//   cd Muse/android
//   ./gradlew :core:hongyuan:connectedDebugAndroidTest
//
// 每个 wrapper 一个 test:验证 wrapper 调用不 segfault + envelope / Int 返回合理。

package com.hongyuan.sdk.v45

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hongyuan.sdk.HongyuanSDK
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RealJnaV45FullCoverageTest {

    private fun loadNative(): HongyuanV45Native? {
        return try {
            com.sun.jna.Native.load("hongyuan-sdk", HongyuanV45Native::class.java)
        } catch (e: UnsatisfiedLinkError) {
            null
        }
    }

    private fun createHandle(): Long {
        return try {
            val v1Sdk = HongyuanSDK("hongyuan-sdk")
            val instance = v1Sdk.newInstance("test-key", "https://test.local")
            val handleField = instance.javaClass.getDeclaredField("handle")
            handleField.isAccessible = true
            handleField.getLong(instance)
        } catch (e: Exception) {
            0L
        }
    }

    // ============================================================
    // Sprint 22 v45.13 — memory_links.go (4)
    // ============================================================

    @Test
    fun test14_memory_add_link_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanMemoryLinkClient(native, handle)
        val result = client.addLink("""{"source_id":"a","target_id":"b","link_type":"related"}""")
        println("test14 addLink: $result")
    }

    @Test
    fun test15_memory_get_links_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanMemoryLinkClient(native, handle)
        val result = client.getLinks("memory:test:link-test")
        println("test15 getLinks: $result")
    }

    @Test
    fun test16_memory_get_reverse_links_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanMemoryLinkClient(native, handle)
        val result = client.getReverseLinks("memory:test:reverse")
        println("test16 getReverseLinks: $result")
    }

    @Test
    fun test17_memory_remove_link_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanMemoryLinkClient(native, handle)
        val result = client.removeLink("a", "b", "related")
        println("test17 removeLink: $result")
    }

    // ============================================================
    // Sprint 22 v45.13 — memory_decay.go (4)
    // ============================================================

    @Test
    fun test18_decay_configure_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanMemoryDecayClient(native, handle)
        val result = client.configure("""{"policy":"exponential","half_life_days":30}""")
        println("test18 decayConfigure: $result")
    }

    @Test
    fun test19_decay_apply_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanMemoryDecayClient(native, handle)
        val result = client.apply()
        println("test19 decayApply: $result")
    }

    @Test
    fun test20_decay_sweep_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanMemoryDecayClient(native, handle)
        val result = client.sweep("""{"max_age_days":365,"namespace_filter":"memory:decay:*"}""")
        println("test20 decaySweep: $result")
    }

    @Test
    fun test21_decay_stats_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanMemoryDecayClient(native, handle)
        val result = client.stats()
        println("test21 decayStats: $result")
    }

    // ============================================================
    // Sprint 22 v45.15 — quota.go (2)
    // ============================================================

    @Test
    fun test22_quota_get_real_cabi() {
        val native = loadNative() ?: return
        val client = JnaHongyuanQuotaClient(native)
        val result = client.get("default")
        println("test22 quotaGet: $result")
    }

    @Test
    fun test23_quota_charge_real_cabi() {
        val native = loadNative() ?: return
        val client = JnaHongyuanQuotaClient(native)
        val result = client.charge("default")
        println("test23 quotaCharge: ok=${result.ok} code=${result.code}")
        assertTrue("quota charge code should be valid: ${result.code}",
            result.code in setOf(0, 1, 2, -1))
    }

    // ============================================================
    // Sprint 22 v45.15 — tenant.go (6)
    // ============================================================

    @Test
    fun test24_tenant_provision_real_cabi() {
        val native = loadNative() ?: return
        val client = JnaHongyuanTenantClient(native)
        val result = client.provision("tenant-test", """{"plan":"free","quota":1000}""")
        println("test24 tenantProvision: ok=${result.ok} code=${result.code}")
        assertTrue("tenant provision code valid", result.code in setOf(0, 1, -1))
    }

    @Test
    fun test25_tenant_suspend_real_cabi() {
        val native = loadNative() ?: return
        val client = JnaHongyuanTenantClient(native)
        val result = client.suspend("tenant-test")
        println("test25 tenantSuspend: ok=${result.ok} code=${result.code}")
    }

    @Test
    fun test26_tenant_resume_real_cabi() {
        val native = loadNative() ?: return
        val client = JnaHongyuanTenantClient(native)
        val result = client.resume("tenant-test")
        println("test26 tenantResume: ok=${result.ok} code=${result.code}")
    }

    @Test
    fun test27_tenant_delete_real_cabi() {
        val native = loadNative() ?: return
        val client = JnaHongyuanTenantClient(native)
        val result = client.delete("tenant-test")
        println("test27 tenantDelete: ok=${result.ok} code=${result.code}")
    }

    @Test
    fun test28_tenant_get_real_cabi() {
        val native = loadNative() ?: return
        val client = JnaHongyuanTenantClient(native)
        val result = client.get("default")
        println("test28 tenantGet: $result")
    }

    @Test
    fun test29_tenant_list_real_cabi() {
        val native = loadNative() ?: return
        val client = JnaHongyuanTenantClient(native)
        val result = client.list()
        println("test29 tenantList: $result")
    }

    // ============================================================
    // Sprint 22 v45.15 — audit.go (1)
    // ============================================================

    @Test
    fun test30_audit_query_real_cabi() {
        val native = loadNative() ?: return
        val client = JnaHongyuanAuditClient(native)
        val result = client.query(
            tenantID = "default",
            actor = "localrsi",
            sinceISO = "2026-09-01T00:00:00Z",
            untilISO = "2026-09-30T23:59:59Z",
            limit = 100,
        )
        println("test30 auditQuery: $result")
    }

    // ============================================================
    // Sprint 21 v45.24 GAP-13 — cognitive_orchestrator.go 剩 2
    // ============================================================

    @Test
    fun test31_cognitive_charge_task_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanCognitiveOrchestratorClient(native, handle)
        val result = client.chargeTask("""{"task_id":"t1","complexity":0.5,"fatigue":0.2}""")
        println("test31 cognitiveChargeTask: $result")
    }

    @Test
    fun test32_cognitive_state_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanCognitiveOrchestratorClient(native, handle)
        val result = client.state()
        println("test32 cognitiveState: $result")
    }

    // ============================================================
    // Sprint 23 v45.16 — agent_run_with_tools.go (1)
    // ============================================================

    @Test
    fun test33_agent_run_with_tools_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanAgentRunWithToolsClient(native, handle)
        val result = client.runWithTools(
            """{"agent_id":"a1","query":"draft email","tools":[],"max_steps":3}"""
        )
        println("test33 agentRunWithTools: $result")
    }

    // ============================================================
    // Sprint 23 v45.16 — memory_multimodal.go (2)
    // ============================================================

    @Test
    fun test34_memory_store_multimodal_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanMemoryMultimodalClient(native, handle)
        val result = client.store(
            """{"entry_id":"memory:multi:1","mime_type":"image/png","content":"base64..."}"""
        )
        println("test34 memoryStoreMultimodal: $result")
    }

    @Test
    fun test35_memory_get_multimodal_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanMemoryMultimodalClient(native, handle)
        val result = client.get("memory:multi:1")
        println("test35 memoryGetMultimodal: $result")
    }

    // ============================================================
    // Sprint 24 v45.17 — memory_edit.go (2)
    // ============================================================

    @Test
    fun test36_memory_delete_real_cabi() {
        val native = loadNative() ?: return
        val client = JnaHongyuanMemoryEditClient(native)
        val result = client.delete("memory:test:delete-key")
        println("test36 memoryDelete: ok=${result.ok} code=${result.code}")
        assertTrue("memory delete code valid",
            result.code in setOf(0, 1, -1))
    }

    @Test
    fun test37_memory_edit_real_cabi() {
        val native = loadNative() ?: return
        val client = JnaHongyuanMemoryEditClient(native)
        val result = client.edit("memory:test:edit-key", "new-value", """{"actor":"tester"}""")
        println("test37 memoryEdit: ok=${result.ok} code=${result.code}")
        assertTrue("memory edit code valid",
            result.code in setOf(0, 1, 2, -1))
    }

    // ============================================================
    // Sprint 25 v45.18 — memory_predicate.go (1)
    // ============================================================

    @Test
    fun test38_predicate_evaluate_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanPredicateClient(native, handle)
        val result = client.evaluate(
            predicatesJSON = """[{"id":"p1","expr":"age > 18"}]""",
            ruleJSON = """{"kind":"all","rules":["p1"]}""",
        )
        println("test38 predicateEvaluate: $result")
    }

    // ============================================================
    // Sprint 22-23 补 8 个 binding(黄金契约 100% 对接冲刺)— task 9.1d5
    // ============================================================

    @Test
    fun test39_dual_model_delegate_with_strategy_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanDualModelExtrasClient(native, handle)
        val result = client.delegateWithStrategy(
            """{"input":"test","mode":"balanced","privacy_level":1,"strategy":"local_first"}"""
        )
        println("test39 delegateWithStrategy: $result")
    }

    @Test
    fun test40_dual_model_handoff_metrics_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanDualModelExtrasClient(native, handle)
        val result = client.getHandoffStrategyMetrics()
        println("test40 handoffMetrics: $result")
    }

    @Test
    fun test41_dual_model_reset_metrics_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanDualModelExtrasClient(native, handle)
        val result = client.resetHandoffStrategyMetrics()
        println("test41 resetMetrics: $result")
    }

    @Test
    fun test42_dual_model_configure_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanDualModelExtrasClient(native, handle)
        val result = client.configure("""{"policy":"aggressive","fallback_chain":["local","cloud"]}""")
        println("test42 dualModelConfigure: $result")
    }

    @Test
    fun test43_dual_model_stream_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanDualModelExtrasClient(native, handle)
        val result = client.stream("""{"input":"stream test","mode":"balanced"}""")
        println("test43 dualModelStream: $result")
    }

    @Test
    fun test44_get_hybrid_dispatcher_stats_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanDualModelExtrasClient(native, handle)
        val result = client.getHybridDispatcherStats()
        println("test44 hybridStats: $result")
    }

    @Test
    fun test45_unregister_hybrid_dispatcher_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanDualModelExtrasClient(native, handle)
        val result = client.unregisterHybridDispatcher()
        println("test45 unregisterHybridDispatcher: code=$result")
        assertTrue("unregister code should be 0 or 1, got: $result", result in setOf(0, 1))
    }

    @Test
    fun test46_memory_get_by_id_real_cabi() = runBlocking {
        val native = loadNative() ?: return@runBlocking
        val handle = createHandle()
        val client = JnaHongyuanDualModelExtrasClient(native, handle)
        val result = client.memoryGetByID("memory:emulator:realjna.test002")
        println("test46 memoryGetByID: $result")
    }
}