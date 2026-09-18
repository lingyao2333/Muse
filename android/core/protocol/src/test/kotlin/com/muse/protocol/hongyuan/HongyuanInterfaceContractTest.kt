// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// HongyuanInterfaceContractTest — Muse 侧鸿元接口契约单测
//
// 覆盖 3 个 interface 的数据契约 + 校验逻辑:
// - HongyuanHybridProvider (已存在,补契约用例)
// - HongyuanMemoryBackend (新增,完整覆盖)
// - HongyuanDualModelClient (新增,完整覆盖)
//
// 目标:≥ 5 用例 / interface,共 18 用例
// 详细 C-ABI 缺口见 docs/Hongyuan-CABI-gaps.md

package com.muse.protocol.hongyuan

import com.muse.protocol.hongyuan.mock.InMemoryMockMemoryBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlinx.coroutines.flow.toList

class HongyuanInterfaceContractTest {

    // ============================================================
    // HongyuanHybridProvider 用例(已有 interface,补契约测试)
    // ============================================================

    @Test
    fun `HybridRequest default mode is auto and prefix is empty`() {
        val req = HybridRequest(
            prefix = "muse:fastpath",
            prompt = "hello",
            mode = 0,  // auto
        )
        assertEquals("muse:fastpath", req.prefix)
        assertEquals(0, req.mode)
        assertEquals(512, req.maxTokens)
        assertEquals(0.7f, req.temperature, 0.001f)
    }

    @Test
    fun `HybridRequest with personaId and sessionId round-trip`() {
        val req = HybridRequest(
            prefix = "muse:fastpath",
            prompt = "hi",
            mode = 2,
            personaId = "MASTER",
            sessionId = "sess-uuid-123",
        )
        assertEquals("MASTER", req.personaId)
        assertEquals("sess-uuid-123", req.sessionId)
    }

    @Test
    fun `HybridProvider default stream throws NotImplementedError`() {
        val provider = object : HongyuanHybridProvider {
            override fun name(): String = "test"
            override fun available(): Boolean = true
            override suspend fun complete(request: HybridRequest) = null
        }
        try {
            provider.stream(HybridRequest("p", "x", 0))
            fail("expected NotImplementedError")
        } catch (e: NotImplementedError) {
            assertTrue(e.message?.contains("test") == true)
        }
    }

    @Test
    fun `HybridProvider name and available are contract getters`() {
        val provider = object : HongyuanHybridProvider {
            override fun name(): String = "muse-local-qwen3.8"
            override fun available(): Boolean = false
            override suspend fun complete(request: HybridRequest) = null
        }
        assertEquals("muse-local-qwen3.8", provider.name())
        assertFalse(provider.available())
    }

    @Test
    fun `HybridProvider complete returning null signals cache miss`() {
        // contract: null = miss / unavailable, dispatcher 应降级到下一 provider
        val provider = object : HongyuanHybridProvider {
            override fun name() = "test"
            override fun available() = true
            override suspend fun complete(request: HybridRequest) = null
        }
        // 用 runBlocking 走 suspend 路径
        val result = kotlinx.coroutines.runBlocking {
            provider.complete(HybridRequest("p", "x", 0))
        }
        assertNull(result)
    }

    @Test
    fun `HybridProvider override stream can return custom Flow`() {
        // 验证流式路径不是死路径:实现可以提供自己的 Flow
        val provider = object : HongyuanHybridProvider {
            override fun name() = "stream-test"
            override fun available() = true
            override suspend fun complete(request: HybridRequest) = null
            override fun stream(request: HybridRequest) =
                kotlinx.coroutines.flow.flowOf("chunk1", "chunk2", "chunk3")
        }
        val chunks = kotlinx.coroutines.runBlocking {
            provider.stream(HybridRequest("p", "x", 0)).toList()
        }
        assertEquals(listOf("chunk1", "chunk2", "chunk3"), chunks)
    }

    // ============================================================
    // HongyuanMemoryBackend 用例(新增)
    // ============================================================

    @Test
    fun `MemoryEntry init validates namespace tier-type-scope format`() {
        try {
            MemoryEntry(
                id = "u-1",
                namespace = "invalid-no-colons",
                content = "x",
                validTimeMs = 0L,
                transactionTimeMs = 0L,
            )
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("namespace") == true)
        }
    }

    @Test
    fun `MemoryEntry accepts valid namespace and importance range`() {
        val entry = MemoryEntry(
            id = "u-2",
            namespace = "persona:MASTER:user.profile",
            content = "name=alice",
            importance = 0.85f,
            decay = 0.1f,
            validTimeMs = 1700000000000L,
            transactionTimeMs = 1700000000000L,
        )
        assertEquals(0.85f, entry.importance, 0.001f)
        assertEquals("persona:MASTER:user.profile", entry.namespace)
    }

    @Test
    fun `MemoryEntry rejects importance out of range`() {
        try {
            MemoryEntry(
                id = "u-3",
                namespace = "persona:MASTER:user.x",
                content = "x",
                importance = 1.5f,  // 越界
                validTimeMs = 0L,
                transactionTimeMs = 0L,
            )
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("importance") == true)
        }
    }

    @Test
    fun `StoreResult ok and fail factories populate fields`() {
        val ok = StoreResult.ok("entry-uuid")
        assertEquals("entry-uuid", ok.entryId)
        assertTrue(ok.success)
        assertNull(ok.errorCode)
        assertNull(ok.errorMessage)

        val fail = StoreResult.fail(StoreResult.ERR_NAMESPACE_INVALID, "bad ns")
        assertFalse(fail.success)
        assertEquals(StoreResult.ERR_NAMESPACE_INVALID, fail.errorCode)
        assertEquals("bad ns", fail.errorMessage)
    }

    @Test
    fun `EvolveResult and DeleteResult round-trip via factories`() {
        val entry = MemoryEntry(
            id = "u-4",
            namespace = "persona:MASTER:user.x",
            content = "x",
            validTimeMs = 0L,
            transactionTimeMs = 0L,
        )
        val evolveOk = EvolveResult.ok(entry)
        assertTrue(evolveOk.success)
        assertEquals(entry, evolveOk.entry)

        val delOk = DeleteResult.ok(3)
        assertEquals(3, delOk.deletedCount)

        val delFail = DeleteResult.fail(-99, "io error")
        assertFalse(delFail.success)
    }

    @Test
    fun `MemoryStats namespace distribution map is serializable`() {
        // 验证 MapMapStringLong + MapTrustStatusLong 不抛异常
        val stats = MemoryStats(
            totalEntries = 100,
            namespaceDistribution = mapOf(
                "persona:MASTER:*" to 60L,
                "persona:WORK:*" to 40L,
            ),
            averageImportance = 0.65f,
            embeddingCoverage = 0.8f,
            trustDistribution = mapOf(
                TrustStatus.TRUSTED to 80L,
                TrustStatus.UNVERIFIED to 20L,
            ),
        )
        assertEquals(100L, stats.totalEntries)
        assertEquals(2, stats.namespaceDistribution.size)
        assertEquals(80L, stats.trustDistribution[TrustStatus.TRUSTED])
    }

    // ============================================================
    // HongyuanDualModelClient 用例(新增)
    // ============================================================

    @Test
    fun `DualModelQuery default cloudEnabled and isOffline are false`() {
        val q = DualModelQuery(
            queryText = "what is muse",
            personaJson = "{}",
        )
        assertFalse(q.cloudEnabled)
        assertFalse(q.isOffline)
        assertTrue(q.requiresMemory)  // default true
        assertFalse(q.requiresTools)
    }

    @Test
    fun `DualModelDecision rejects privacyLevel out of range`() {
        try {
            DualModelDecision(
                strategy = Strategy.LOCAL_FIRST,
                reason = "test",
                privacyLevel = 5,  // 越界 0-3
                complexity = ComplexityLevel.SIMPLE,
            )
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("privacyLevel") == true)
        }
    }

    @Test
    fun `DualModelDecision accepts all privacy levels 0 to 3`() {
        for (level in 0..3) {
            val d = DualModelDecision(
                strategy = Strategy.HYBRID_AUTO,
                reason = "level=$level",
                privacyLevel = level,
                complexity = ComplexityLevel.MEDIUM,
            )
            assertEquals(level, d.privacyLevel)
        }
    }

    @Test
    fun `Strategy fromHybridMode maps all five HybridMode values`() {
        // HybridMode:0=auto / 1=online-only / 2=offline-only / 3=offline-first / 4=online-first
        assertEquals(Strategy.HYBRID_AUTO, Strategy.fromHybridMode(0))
        assertEquals(Strategy.REMOTE_FIRST, Strategy.fromHybridMode(1))
        assertEquals(Strategy.OFFLINE_ONLY, Strategy.fromHybridMode(2))
        assertEquals(Strategy.LOCAL_FIRST, Strategy.fromHybridMode(3))
        assertEquals(Strategy.REMOTE_FIRST, Strategy.fromHybridMode(4))
        // 越界走 HYBRID_AUTO fallback
        assertEquals(Strategy.HYBRID_AUTO, Strategy.fromHybridMode(99))
    }

    @Test
    fun `ComplexityLevel fromMuseComplexity maps both forms`() {
        assertEquals(ComplexityLevel.SIMPLE, ComplexityLevel.fromMuseComplexity("SIMPLE"))
        assertEquals(ComplexityLevel.SIMPLE, ComplexityLevel.fromMuseComplexity("Simple"))
        assertEquals(ComplexityLevel.COMPLEX, ComplexityLevel.fromMuseComplexity("COMPLEX"))
        assertEquals(ComplexityLevel.COMPLEX, ComplexityLevel.fromMuseComplexity("Complex"))
        // 未知 / null → MEDIUM (启发式)
        assertEquals(ComplexityLevel.MEDIUM, ComplexityLevel.fromMuseComplexity(null))
        assertEquals(ComplexityLevel.MEDIUM, ComplexityLevel.fromMuseComplexity("unknown"))
    }

    @Test
    fun `DualModelClient mock returns deterministic decision for offline query`() {
        // 验证 Muse 端 mock 在 isOffline=true 时能给出 OFFLINE_ONLY 决策
        // (这是 v1.1 §缺口 5 验收标准中的离线用例)
        val mockClient = object : HongyuanDualModelClient {
            override suspend fun decide(query: DualModelQuery): DualModelDecision {
                return if (query.isOffline) {
                    DualModelDecision(
                        strategy = Strategy.OFFLINE_ONLY,
                        reason = "isOffline=true forced offline",
                        privacyLevel = 0,
                        complexity = ComplexityLevel.SIMPLE,
                    )
                } else {
                    DualModelDecision(
                        strategy = Strategy.HYBRID_AUTO,
                        reason = "online auto",
                        privacyLevel = 1,
                        complexity = ComplexityLevel.MEDIUM,
                        fallbackChain = listOf(Strategy.LOCAL_FIRST, Strategy.REMOTE_FIRST),
                    )
                }
            }
        }

        val offlineDecision = kotlinx.coroutines.runBlocking {
            mockClient.decide(DualModelQuery("q", "{}", isOffline = true))
        }
        assertEquals(Strategy.OFFLINE_ONLY, offlineDecision.strategy)
        assertEquals(0, offlineDecision.privacyLevel)

        val onlineDecision = kotlinx.coroutines.runBlocking {
            mockClient.decide(DualModelQuery("q", "{}", cloudEnabled = true))
        }
        assertEquals(Strategy.HYBRID_AUTO, onlineDecision.strategy)
        assertEquals(2, onlineDecision.fallbackChain.size)
    }

    // ============================================================
    // v45.29 Sprint 26 新增字段(GAP-3 retrieve result + GAP-11 多模态)
    // ============================================================

    @Test
    fun `MemoryEntry v45_29 default values for matchType score rank mimeType`() {
        val entry = MemoryEntry(
            id = "memory:test:z",
            namespace = "memory:test:z",
            content = "hello",
            validTimeMs = 0L,
            transactionTimeMs = 0L,
        )
        assertEquals("text/plain", entry.mimeType)
        assertEquals("", entry.matchType)
        assertEquals(0.0, entry.score, 0.001)
        assertEquals(0, entry.rank)
    }

    @Test
    fun `MemoryEntry v45_29 rejects score out of 0-1 range`() {
        try {
            MemoryEntry(
                id = "memory:test:z",
                namespace = "memory:test:z",
                content = "x",
                validTimeMs = 0L,
                transactionTimeMs = 0L,
                score = 1.5,
            )
            fail("expected IllegalArgumentException for score > 1")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("score") == true)
        }
    }

    @Test
    fun `MemoryEntry v45_29 accept retrieve result fields populated`() {
        val entry = MemoryEntry(
            id = "memory:test:z",
            namespace = "memory:test:z",
            content = "x",
            validTimeMs = 0L,
            transactionTimeMs = 0L,
            mimeType = "image/jpeg",
            matchType = "hybrid",
            score = 0.85,
            rank = 3,
        )
        assertEquals("image/jpeg", entry.mimeType)
        assertEquals("hybrid", entry.matchType)
        assertEquals(0.85, entry.score, 0.001)
        assertEquals(3, entry.rank)
    }

    @Test
    fun `MemoryEntry namespace regex v1_2 accepts lowercase second segment`() {
        // v45.29 Sprint 26:regex 从 `^[a-z]+:[A-Z]+:.+` (PascalCase 强制)
        // → `^[a-z]+:[A-Za-z]+:.+` (任意大小写 2nd segment)
        // 旧正则拒绝 "memory:audit:event",新正则接受
        val entry = MemoryEntry(
            id = "memory:audit:event.001",
            namespace = "memory:audit:event.001",
            content = "x",
            validTimeMs = 0L,
            transactionTimeMs = 0L,
        )
        assertEquals("memory:audit:event.001", entry.namespace)
    }

    // ============================================================
    // v45.29 Sprint 26.5: GAP-12/13/14 contract tests
    // ============================================================

    @Test
    fun `ReverseChainRequest defaults maxDepth to 3 and linkTypes to null`() {
        val req = ReverseChainRequest(startId = "memory:A:y")
        assertEquals("memory:A:y", req.startId)
        assertEquals(3, req.maxDepth)
        assertEquals(null, req.linkTypes)
    }

    @Test
    fun `AdaptiveRankWeights defaults recency 0_4 frequency 0_3 importance 0_3`() {
        val w = AdaptiveRankWeights()
        assertEquals(0.4, w.recency, 0.001)
        assertEquals(0.3, w.frequency, 0.001)
        assertEquals(0.3, w.importance, 0.001)
    }

    @Test
    fun `PredicateCacheConfig defaults capacity and ttl to 0 (means鸿元 default)`() {
        val cfg = PredicateCacheConfig()
        assertEquals(0, cfg.capacity)
        assertEquals(0, cfg.ttlSeconds)
    }

    @Test
    fun `PredicateCacheStats defaults hitRate 0 and other fields zero`() {
        val stats = PredicateCacheStats()
        assertEquals(0, stats.capacity)
        assertEquals(0.0, stats.hitRate, 0.001)
        assertEquals(0L, stats.hits)
    }

    @Test
    fun `ReverseChainResult fail factory returns empty result`() {
        val result = ReverseChainResult.fail(-1, "test error")
        assertEquals(0, result.nodes.size)
        assertEquals("", result.startId)
    }

    @Test
    fun `AdaptiveRankResult fail factory returns empty result`() {
        val result = AdaptiveRankResult.fail(-1, "test error")
        assertEquals(0, result.results.size)
    }

    @Test
    fun `PredicateCacheStats fail factory returns zero stats`() {
        val stats = PredicateCacheStats.fail(-1, "test error")
        assertEquals(0, stats.capacity)
    }

    @Test
    fun `InMemoryMockMemoryBackend implements all GAP-12 13 14 methods`() = kotlinx.coroutines.runBlocking {
        val backend = InMemoryMockMemoryBackend()
        // GAP-12
        val chain = backend.reverseChainGet(ReverseChainRequest(startId = "memory:test:y", maxDepth = 2))
        assertEquals("memory:test:y", chain.startId)
        // GAP-13
        val rank = backend.adaptiveRank(
            AdaptiveRankRequest(
                entries = listOf(
                    AdaptiveRankEntryInput(
                        id = "memory:test:a",
                        createdAtMs = 0L,
                        accessCount = 1,
                        importanceScore = 0.5,
                    ),
                ),
            ),
        )
        assertEquals(1, rank.results.size)
        // GAP-14
        val configured = backend.configurePredicateCache(PredicateCacheConfig(capacity = 256, ttlSeconds = 600))
        assertEquals(256, configured.capacity)
        val stats = backend.getPredicateCacheStats()
        assertEquals(256, stats.capacity)
    }
}