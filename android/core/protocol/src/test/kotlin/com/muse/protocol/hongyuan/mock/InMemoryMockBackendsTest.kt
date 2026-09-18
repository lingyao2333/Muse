// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// InMemoryMockBackendsTest — 验证 3 个 mock 实现行为正确
//
// 覆盖:
// - MockEchoHybridProvider:echo + 流式 chunks
// - InMemoryMockMemoryBackend:CRUD + namespace 校验 + topK
// - RuleBasedMockDualModelClient:4 条规则 × 多场景

package com.muse.protocol.hongyuan.mock

import com.muse.protocol.hongyuan.DualModelQuery
import com.muse.protocol.hongyuan.MemoryEntry
import com.muse.protocol.hongyuan.MemoryQuery
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class InMemoryMockBackendsTest {

    // ============================================================
    // MockEchoHybridProvider
    // ============================================================

    @Test
    fun `echo provider returns prefix-tagged output`() = runBlocking {
        val provider = MockEchoHybridProvider()
        val resp = provider.complete(
            com.muse.protocol.hongyuan.HybridRequest("p", "hello world", 0),
        )
        assertNotNull(resp)
        assertTrue(resp is com.muse.protocol.HybridResponse.Success)
        val success = resp as com.muse.protocol.HybridResponse.Success
        assertTrue(success.output.contains("hello world"))
        assertEquals("mock", success.source)
    }

    @Test
    fun `echo provider stream returns 2 chunks`() = runBlocking {
        val provider = MockEchoHybridProvider()
        val chunks = provider.stream(
            com.muse.protocol.hongyuan.HybridRequest("p", "x", 0),
        ).toList()
        assertEquals(2, chunks.size)
        assertTrue(chunks[0].contains("chunk1"))
    }

    // ============================================================
    // InMemoryMockMemoryBackend
    // ============================================================

    @Test
    fun `memory backend store and retrieve round-trip`() = runBlocking {
        val backend = InMemoryMockMemoryBackend()
        val entry = sampleEntry("alice", "persona:MASTER:user.profile")
        val stored = backend.storeEntry(entry)
        assertTrue(stored.success)

        val fetched = backend.getById(stored.entryId)
        assertNotNull(fetched)
        assertEquals("alice", fetched!!.content)
    }

    @Test
    fun `memory backend rejects invalid namespace`() = runBlocking {
        val backend = InMemoryMockMemoryBackend()
        // 注:MemoryEntry.init { require(namespace.matches(...)) } 在构造时就拒绝非法 namespace,
        // 所以 storeEntry 自身的 namespace 校验是 double-safety layer,这里验证 init block 拦截。
        try {
            MemoryEntry(
                id = "",
                namespace = "bad-namespace",  // 不匹配 tier:type:scope
                content = "x",
                validTimeMs = 0L,
                transactionTimeMs = 0L,
            )
            org.junit.Assert.fail("expected IllegalArgumentException from MemoryEntry.init")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("namespace") == true)
        }
    }

    @Test
    fun `memory backend retrieveByQuery with namespace filter and topK`() = runBlocking {
        val backend = InMemoryMockMemoryBackend()
        repeat(5) { i ->
            backend.storeEntry(sampleEntry("content-$i", "persona:MASTER:user.profile"))
        }
        repeat(3) { i ->
            backend.storeEntry(sampleEntry("work-$i", "persona:WORK:tasks"))
        }

        val masterResults = backend.retrieveByQuery(
            MemoryQuery(queryText = "x", namespaceFilter = "persona:MASTER:*", topK = 3),
        )
        assertEquals(3, masterResults.size)
        assertTrue(masterResults.all { it.namespace.startsWith("persona:MASTER:") })
    }

    @Test
    fun `memory backend evolve patches importance and decay`() = runBlocking {
        val backend = InMemoryMockMemoryBackend()
        val stored = backend.storeEntry(sampleEntry("x", "persona:MASTER:user.x"))
        val evolved = backend.evolve(
            stored.entryId,
            mapOf("importance" to 0.9f, "decay" to 0.5f),
        )
        assertTrue(evolved.success)
        assertEquals(0.9f, evolved.entry!!.importance, 0.001f)
        assertEquals(0.5f, evolved.entry.decay, 0.001f)
    }

    @Test
    fun `memory backend delete removes from store`() = runBlocking {
        val backend = InMemoryMockMemoryBackend()
        val stored = backend.storeEntry(sampleEntry("x", "persona:MASTER:user.x"))
        val del = backend.delete(stored.entryId)
        assertTrue(del.success)
        assertEquals(1, del.deletedCount)
        assertNull(backend.getById(stored.entryId))
    }

    @Test
    fun `memory backend stats aggregate correctly`() = runBlocking {
        val backend = InMemoryMockMemoryBackend()
        backend.storeEntry(sampleEntry("a", "persona:MASTER:a"))
        backend.storeEntry(sampleEntry("b", "persona:MASTER:b"))
        backend.storeEntry(sampleEntry("c", "persona:WORK:c"))

        val stats = backend.getStats()
        assertEquals(3L, stats.totalEntries)
        // 注:ConcurrentHashMap.computeIfAbsent 用 entry.namespace 作 key,
        // 3 个 entry namespace 各不相同 → 3 个独立的 key,每个 count=1
        assertEquals(1L, stats.namespaceDistribution["persona:MASTER:a"])
        assertEquals(1L, stats.namespaceDistribution["persona:MASTER:b"])
        assertEquals(1L, stats.namespaceDistribution["persona:WORK:c"])
        assertEquals(3, stats.namespaceDistribution.size)
        // 平均 importance:3 个都是 0.5 → 0.5
        assertEquals(0.5f, stats.averageImportance, 0.001f)
        // embedding 都为 null → 0% 覆盖
        assertEquals(0.0f, stats.embeddingCoverage, 0.001f)
    }

    // ============================================================
    // RuleBasedMockDualModelClient
    // ============================================================

    @Test
    fun `dual client isOffline forces OFFLINE_ONLY`() = runBlocking {
        val client = RuleBasedMockDualModelClient()
        val d = client.decide(DualModelQuery("q", "{}", isOffline = true))
        assertEquals(com.muse.protocol.hongyuan.Strategy.OFFLINE_ONLY, d.strategy)
        assertTrue(d.reason.contains("isOffline"))
    }

    @Test
    fun `dual client high privacy forces LOCAL_FIRST`() = runBlocking {
        val client = RuleBasedMockDualModelClient(privacyEstimator = { 3 })
        val d = client.decide(DualModelQuery("q", "{}", cloudEnabled = true))
        assertEquals(com.muse.protocol.hongyuan.Strategy.LOCAL_FIRST, d.strategy)
        assertTrue(d.reason.contains("privacy"))
    }

    @Test
    fun `dual client cloud disabled picks LOCAL_FIRST`() = runBlocking {
        val client = RuleBasedMockDualModelClient()
        val d = client.decide(DualModelQuery("q", "{}", cloudEnabled = false))
        assertEquals(com.muse.protocol.hongyuan.Strategy.LOCAL_FIRST, d.strategy)
    }

    @Test
    fun `dual client cloud enabled with tools picks HYBRID_AUTO with fallback chain`() = runBlocking {
        val client = RuleBasedMockDualModelClient()
        val d = client.decide(DualModelQuery("q", "{}", cloudEnabled = true, requiresTools = true))
        assertEquals(com.muse.protocol.hongyuan.Strategy.HYBRID_AUTO, d.strategy)
        assertEquals(2, d.fallbackChain.size)
    }

    @Test
    fun `dual client privacyLevel reflects estimator`() = runBlocking {
        val client = RuleBasedMockDualModelClient(privacyEstimator = { 2 })
        val d = client.decide(DualModelQuery("q", "{}", isOffline = true))
        assertEquals(2, d.privacyLevel)
    }

    // ============================================================
    // helpers
    // ============================================================

    private fun sampleEntry(content: String, namespace: String): MemoryEntry =
        MemoryEntry(
            id = UUID.randomUUID().toString(),
            namespace = namespace,
            content = content,
            importance = 0.5f,
            validTimeMs = 1_700_000_000_000L,
            transactionTimeMs = 1_700_000_000_000L,
        )
}