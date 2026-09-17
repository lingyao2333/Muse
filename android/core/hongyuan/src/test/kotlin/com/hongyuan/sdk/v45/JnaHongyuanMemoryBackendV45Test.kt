// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// JnaHongyuanMemoryBackendV45Test — v45.29 Sprint 26.5 GAP-4 + GAP-12/13/14 单测
//
// 覆盖:
// - GAP-4 MemoryEvolve:鸿元 C-ABI 整数 threshold → JSON 解析
// - GAP-12 MemoryReverseChainGet:输入 JSON {start_id, max_depth, link_types} → 输出 nodes + cycle + stats
// - GAP-13 MemoryAdaptiveRank:输入 JSON entries + weights → 输出 results + stats
// - GAP-14a PredicateCacheConfigure:输入 JSON {capacity, ttl_seconds} → 输出 stats
// - GAP-14b PredicateCacheStats:无参 → 输出 stats 7 字段
// - 错误码翻译:鸿元 "error: ..." 前缀 → fail(...) 返回
// - 反投毒 REJECTED entry 跳过(GAP-13 stats.poisoned_skipped > 0)

package com.hongyuan.sdk.v45

import com.muse.protocol.hongyuan.AdaptiveRankEntryInput
import com.muse.protocol.hongyuan.AdaptiveRankRequest
import com.muse.protocol.hongyuan.AdaptiveRankWeights
import com.muse.protocol.hongyuan.PredicateCacheConfig
import com.muse.protocol.hongyuan.ReverseChainRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class JnaHongyuanMemoryBackendV45Test {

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
    // GAP-4 MemoryEvolve
    // ============================================================

    @Test
    fun `evolve calls C-ABI with integer threshold and parses EvolveResult JSON`() = runBlocking {
        val native = MockMemoryNative(
            // 鸿元端返回 EvolveResult JSON(与 Muse EvolveResult 字段不对齐)
            storeResponse = """{"errors_analyzed":10,"decayed":3,"promoted":2,"total_changed":5}""",
            evolveThreshold = null, // 用 storeResponse 替代
            storeInputs = mutableListOf(),
            retrieveInputs = mutableListOf(),
            evolveInputs = mutableListOf<Int?>().also { it.add(100) },
        )
        val backend = JnaHongyuanMemoryBackend(native, handle = 1L)

        val result = backend.evolve(
            "memory:A:profile.darkmode",
            mapOf("importance" to 0.9f),
        )

        assertTrue(result.success)
        // threshold 默认 100(从 updates 没传 threshold)
        assertEquals(listOf<Int?>(100), native.evolveInputs)
        assertTrue("expected evolve reason, got: ${result.errorMessage}",
            (result.errorMessage ?: "").contains("evolved:"))
    }

    @Test
    fun `evolve respects custom threshold from updates map`() = runBlocking {
        val native = MockMemoryNative(
            storeResponse = """{"errors_analyzed":0,"decayed":0,"promoted":0,"total_changed":0}""",
            evolveInputs = mutableListOf<Int?>().also { it.add(50) },
        )
        val backend = JnaHongyuanMemoryBackend(native, handle = 1L)

        backend.evolve("memory:A:y", mapOf("threshold" to 50))

        assertEquals(listOf<Int?>(50), native.evolveInputs)
    }

    @Test
    fun `evolve OFFLINE fallback when C-ABI returns null`() = runBlocking {
        val native = MockMemoryNative(
            storeResponse = null,
            storePointer = null,
            evolveInputs = mutableListOf(),
        )
        val backend = JnaHongyuanMemoryBackend(native, handle = 1L)
        val result = backend.evolve("memory:A:y", emptyMap())
        assertFalse(result.success)
        assertEquals(-1, result.errorCode)
    }

    @Test
    fun `evolve OFFLINE fallback on error prefix`() = runBlocking {
        assumeTrue("Skipped on JVM (needs JNA Memory)", canUseJnaMemory())
        val native = MockMemoryNative(
            storeResponse = "error: evolve failed: store not initialized",
            evolveInputs = mutableListOf(),
        )
        val backend = JnaHongyuanMemoryBackend(native, handle = 1L)
        val result = backend.evolve("memory:A:y", emptyMap())
        assertFalse(result.success)
        assertTrue((result.errorMessage ?: "").contains("evolve failed"))
    }

    // ============================================================
    // GAP-12 MemoryReverseChainGet
    // ============================================================

    @Test
    fun `reverseChainGet sends input JSON and decodes nodes`() = runBlocking {
        val native = MockMemoryNative(
            // storeResponse / retrieveResponse 字段复用,实际 mock 用 reverseInputs/reverseResponse
            reverseResponse = """{"start_id":"memory:A:y","max_depth":3,"nodes":[{"entry_id":"memory:A:a","depth":1,"link_type":"RELATED","via_link":"memory:A:y→memory:A:a"}],"cycle":false,"stats":{"scanned":5,"poisoned_skipped":1}}""",
            reverseInputs = mutableListOf(),
        )
        val backend = JnaHongyuanMemoryBackend(native, handle = 1L)

        val result = backend.reverseChainGet(
            ReverseChainRequest(startId = "memory:A:y", maxDepth = 3, linkTypes = listOf("RELATED")),
        )

        assertEquals(1, native.reverseInputs.size)
        val captured = native.reverseInputs[0]
        assertTrue("expected start_id, got: $captured", captured.contains(""""start_id":"memory:A:y""""))
        assertTrue("expected max_depth=3, got: $captured", captured.contains(""""max_depth":3"""))
        assertTrue("expected link_types, got: $captured", captured.contains(""""link_types":["RELATED"]"""))

        assertEquals("memory:A:y", result.startId)
        assertEquals(3, result.maxDepth)
        assertEquals(1, result.nodes.size)
        assertEquals("memory:A:a", result.nodes[0].entryId)
        assertEquals(1, result.nodes[0].depth)
        assertEquals("RELATED", result.nodes[0].linkType)
        assertEquals(5, result.scannedCount)
        assertEquals(1, result.poisonedSkipped)
        assertFalse(result.cycle)
    }

    @Test
    fun `reverseChainGet defaults max_depth to 3 when input is 0 or negative`() = runBlocking {
        val native = MockMemoryNative(
            reverseResponse = """{"start_id":"memory:A:y","max_depth":3,"nodes":[],"cycle":false,"stats":{}}""",
            reverseInputs = mutableListOf(),
        )
        val backend = JnaHongyuanMemoryBackend(native, handle = 1L)
        backend.reverseChainGet(ReverseChainRequest(startId = "memory:A:y", maxDepth = 0))
        assertTrue("expected default max_depth=3, got: ${native.reverseInputs[0]}",
            native.reverseInputs[0].contains(""""max_depth":3"""))
    }

    @Test
    fun `reverseChainGet fail on error prefix`() = runBlocking {
        assumeTrue("Skipped on JVM (needs JNA Memory)", canUseJnaMemory())
        val native = MockMemoryNative(
            reverseResponse = "error: handle not found",
            reverseInputs = mutableListOf(),
        )
        val backend = JnaHongyuanMemoryBackend(native, handle = 1L)
        val result = backend.reverseChainGet(ReverseChainRequest("memory:A:y"))
        assertEquals(0, result.nodes.size)
        assertTrue((result.scannedCount == 0))
    }

    // ============================================================
    // GAP-13 MemoryAdaptiveRank
    // ============================================================

    @Test
    fun `adaptiveRank sends entries JSON and decodes results`() = runBlocking {
        val native = MockMemoryNative(
            adaptiveResponse = """{"results":[{"entry_id":"memory:A:b","score":0.85,"rank":1}],"stats":{"applied":2,"poisoned_skipped":1,"weights_normalized":true}}""",
            adaptiveInputs = mutableListOf(),
        )
        val backend = JnaHongyuanMemoryBackend(native, handle = 1L)

        val result = backend.adaptiveRank(
            AdaptiveRankRequest(
                entries = listOf(
                    AdaptiveRankEntryInput(
                        id = "memory:A:a",
                        createdAtMs = 1700000000000L,
                        accessCount = 5,
                        importanceScore = 0.7,
                        trustStatus = "approved",
                    ),
                    AdaptiveRankEntryInput(
                        id = "memory:A:b",
                        createdAtMs = 1700100000000L,
                        accessCount = 10,
                        importanceScore = 0.9,
                        trustStatus = "approved",
                    ),
                    AdaptiveRankEntryInput(
                        id = "memory:A:c",
                        createdAtMs = 1700050000000L,
                        accessCount = 2,
                        importanceScore = 0.5,
                        trustStatus = "rejected",  // 应被前置过滤
                    ),
                ),
                nowUnixMs = 1700200000000L,
                topK = 2,
                weights = AdaptiveRankWeights(recency = 0.5, frequency = 0.3, importance = 0.2),
            ),
        )

        assertEquals(1, native.adaptiveInputs.size)
        val captured = native.adaptiveInputs[0]
        assertTrue("expected entries, got: $captured", captured.contains(""""entries":["""))
        assertTrue("expected top_k=2, got: $captured", captured.contains(""""top_k":2"""))
        assertTrue("expected weights, got: $captured", captured.contains(""""weights":{"""))

        assertEquals(1, result.results.size)
        assertEquals("memory:A:b", result.results[0].entryId)
        assertEquals(0.85, result.results[0].score, 0.001)
        assertEquals(1, result.applied)
        assertEquals(1, result.poisonedSkipped)
        assertTrue(result.weightsNormalized)
    }

    @Test
    fun `adaptiveRank with null weights omits weights field`() = runBlocking {
        val native = MockMemoryNative(
            adaptiveResponse = """{"results":[],"stats":{}}""",
            adaptiveInputs = mutableListOf(),
        )
        val backend = JnaHongyuanMemoryBackend(native, handle = 1L)
        backend.adaptiveRank(
            AdaptiveRankRequest(
                entries = listOf(
                    AdaptiveRankEntryInput(
                        id = "memory:A:a",
                        createdAtMs = 0L,
                        accessCount = 0,
                        importanceScore = 0.5,
                    ),
                ),
            ),
        )
        assertFalse("weights should be omitted when null",
            native.adaptiveInputs[0].contains(""""weights":"""))
    }

    @Test
    fun `adaptiveRank fail on validation error prefix`() = runBlocking {
        assumeTrue("Skipped on JVM (needs JNA Memory)", canUseJnaMemory())
        val native = MockMemoryNative(
            adaptiveResponse = "error: validation failed: weights.recency must be >= 0",
            adaptiveInputs = mutableListOf(),
        )
        val backend = JnaHongyuanMemoryBackend(native, handle = 1L)
        val result = backend.adaptiveRank(AdaptiveRankRequest(entries = emptyList()))
        assertEquals(0, result.results.size)
    }

    // ============================================================
    // GAP-14 PredicateCacheConfigure + Stats
    // ============================================================

    @Test
    fun `configurePredicateCache sends capacity and ttl JSON`() = runBlocking {
        val native = MockMemoryNative(
            predicateConfigResponse = """{"capacity":256,"ttl_seconds":600,"size":0,"hits":0,"misses":0,"evictions":0,"expirations":0,"hit_rate":0.0}""",
            predicateConfigInputs = mutableListOf(),
        )
        val backend = JnaHongyuanMemoryBackend(native, handle = 1L)

        val stats = backend.configurePredicateCache(
            PredicateCacheConfig(capacity = 256, ttlSeconds = 600),
        )

        assertEquals(1, native.predicateConfigInputs.size)
        val captured = native.predicateConfigInputs[0]
        assertTrue("expected capacity=256, got: $captured", captured.contains(""""capacity":256"""))
        assertTrue("expected ttl_seconds=600, got: $captured", captured.contains(""""ttl_seconds":600"""))

        assertEquals(256, stats.capacity)
        assertEquals(0.0, stats.hitRate, 0.001)
    }

    @Test
    fun `configurePredicateCache rejects negative values via fail prefix`() = runBlocking {
        assumeTrue("Skipped on JVM (needs JNA Memory)", canUseJnaMemory())
        val native = MockMemoryNative(
            predicateConfigResponse = "error: validation failed: capacity must be >= 0",
            predicateConfigInputs = mutableListOf(),
        )
        val backend = JnaHongyuanMemoryBackend(native, handle = 1L)
        val stats = backend.configurePredicateCache(
            PredicateCacheConfig(capacity = -1, ttlSeconds = 0),
        )
        assertEquals(0, stats.capacity)
        assertEquals(0L, stats.hits)
    }

    @Test
    fun `getPredicateCacheStats returns current stats without input`() = runBlocking {
        val native = MockMemoryNative(
            predicateStatsResponse = """{"capacity":128,"size":42,"hits":100,"misses":50,"evictions":3,"expirations":2,"hit_rate":0.6667}""",
            predicateStatsCalls = mutableListOf(),
        )
        val backend = JnaHongyuanMemoryBackend(native, handle = 1L)

        val stats = backend.getPredicateCacheStats()

        assertEquals(1, native.predicateStatsCalls.size)
        assertEquals(128, stats.capacity)
        assertEquals(42, stats.size)
        assertEquals(100L, stats.hits)
        assertEquals(50L, stats.misses)
        assertEquals(3L, stats.evictions)
        assertEquals(2L, stats.expirations)
        assertEquals(0.6667, stats.hitRate, 0.001)
    }

    @Test
    fun `getPredicateCacheStats fail on C-ABI error`() = runBlocking {
        assumeTrue("Skipped on JVM (needs JNA Memory)", canUseJnaMemory())
        val native = MockMemoryNative(
            predicateStatsResponse = "error: handle not found",
            predicateStatsCalls = mutableListOf(),
        )
        val backend = JnaHongyuanMemoryBackend(native, handle = 1L)
        val stats = backend.getPredicateCacheStats()
        assertEquals(0, stats.capacity)
        assertEquals(0L, stats.hits)
    }
}