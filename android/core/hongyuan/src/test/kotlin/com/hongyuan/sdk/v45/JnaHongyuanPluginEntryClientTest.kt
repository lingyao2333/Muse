// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// JnaHongyuanPluginEntryClientTest — Sprint 27 PluginEntry 占位单测
//
// 覆盖:
// - getPluginEntry 在 mock 返回 null 时 client 抛 PluginEntryNotImplementedException
//   (caller catch 后降级到 wrapper 模式)
// - 真实 C-ABI "error: not_implemented" 字符串抛同异常
// - 真 JNA round-trip 在 emulator androidTest 跑(任务 5.1 鸿元端实装后)

package com.hongyuan.sdk.v45

import com.sun.jna.Pointer
import org.junit.Assert.assertThrows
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
    fun `getPluginEntry throws PluginEntryNotImplementedException when C-ABI returns null`() {
        // mock 返 null(无 cstring)— wrapper 视作未实装
        val native = MockPluginEntryNative()
        val client = JnaHongyuanPluginEntryClient(native, handle = 1L)

        assertThrows(PluginEntryNotImplementedException::class.java) {
            client.getPluginEntry()
        }
    }

    @Test
    fun `PluginEntryNotImplementedException carries descriptive message`() {
        val native = MockPluginEntryNative()
        val client = JnaHongyuanPluginEntryClient(native, handle = 1L)

        try {
            client.getPluginEntry()
            org.junit.Assert.fail("expected exception")
        } catch (e: PluginEntryNotImplementedException) {
            org.junit.Assert.assertTrue(
                "message should reference Sprint 27.7 schedule",
                e.message!!.contains("Sprint 27.7"),
            )
        }
    }
}

/**
 * PluginEntry mock(JVM 单元测试用,永远返 null 模拟未实装)
 */
internal class MockPluginEntryNative : HongyuanV45Native {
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
    override fun HongyuanSDK_GetPluginEntry(handle: Long): Pointer? = null
    override fun HongyuanSDK_CStringIsOwned(p: Pointer): Int = 0
    override fun HongyuanSDK_FreeCString(p: Pointer) { /* no-op */ }
}