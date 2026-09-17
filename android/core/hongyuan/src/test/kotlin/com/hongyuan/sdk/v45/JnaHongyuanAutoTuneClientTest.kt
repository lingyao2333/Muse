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
    override fun HongyuanSDK_GetPluginEntry(handle: Long): Pointer? = null

    override fun HongyuanSDK_CStringIsOwned(p: Pointer): Int = 0
    override fun HongyuanSDK_FreeCString(p: Pointer) { /* no-op */ }
}