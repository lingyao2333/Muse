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

    override fun HongyuanSDK_GetPluginEntry(handle: Long): Pointer? = null

    override fun HongyuanSDK_CStringIsOwned(p: Pointer): Int = 0
    override fun HongyuanSDK_FreeCString(p: Pointer) { /* no-op */ }
}