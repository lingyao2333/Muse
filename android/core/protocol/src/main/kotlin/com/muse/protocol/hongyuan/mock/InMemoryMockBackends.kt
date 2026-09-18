// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// InMemoryMockBackends — 鸿元 3 个 interface 的内存 mock 实现
//
// 目的:
//   1. 给鸿元团队 PR 描述里"Muse 侧 sample impl"链接到此处,证明接口可对接
//   2. UI 层 / 单测可立即跑端到端,不依赖鸿元 AAR 加载
//   3. 鸿元 v45.3+ C-ABI 落地后,swap 实现只需替换为 JNI 绑定,接口签名不动
//
// 不做的事:
//   - 不写 Room 集成(MemoryRepository 已有完整实现,不走 mock)
//   - 不写 llama.cpp 集成(MuseLocalProvider 已有完整实现,走真路径)
//   - 不写 MuseCloud HTTP(MuseRemoteProvider 已有,走 M4 同步链)
//
// 这里 3 个 mock 是"参考实现",证明接口签名对开发者友好;
// 真正的生产实现见 :core:cache / :core:inference / :core:memory 模块。

package com.muse.protocol.hongyuan.mock

import com.muse.protocol.HybridResponse
import com.muse.protocol.hongyuan.HongyuanDualModelClient
import com.muse.protocol.hongyuan.HongyuanHybridProvider
import com.muse.protocol.hongyuan.HongyuanMemoryBackend
import com.muse.protocol.hongyuan.DualModelDecision
import com.muse.protocol.hongyuan.DualModelQuery
import com.muse.protocol.hongyuan.ComplexityLevel
import com.muse.protocol.hongyuan.HybridRequest
import com.muse.protocol.hongyuan.MemoryEntry
import com.muse.protocol.hongyuan.MemoryQuery
import com.muse.protocol.hongyuan.MemoryStats
import com.muse.protocol.hongyuan.StoreResult
import com.muse.protocol.hongyuan.EvolveResult
import com.muse.protocol.hongyuan.DeleteResult
import com.muse.protocol.hongyuan.Strategy
import com.muse.protocol.hongyuan.TrustStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

// ============================================================
// Mock HybridProvider — 简单 echo,用于证明接口对接
// ============================================================

/**
 * Mock HybridProvider:收到请求直接返回 echo + 模拟 latency。
 *
 * 用于:
 * - UI 层在鸿元 dispatcher 未注册前的 fallback
 * - 鸿元 PR sample impl(给团队展示 Muse 端如何对接 RegisterHybridDispatcher)
 */
class MockEchoHybridProvider : HongyuanHybridProvider {
    override fun name(): String = "mock-echo"
    override fun available(): Boolean = true

    override suspend fun complete(request: HybridRequest): HybridResponse? {
        return HybridResponse.Success(
            output = "[echo] ${request.prompt}",
            source = "mock",
            latencyMs = 0,
            fromCache = false,
            fromLocal = true,
            fromOnline = false,
        )
    }

    override fun stream(request: HybridRequest): Flow<String> =
        flowOf("[stream] chunk1", "[stream] chunk2")
}

// ============================================================
// Mock MemoryBackend — 内存版,用于单测 + 鸿元 PR sample
// ============================================================

/**
 * Mock MemoryBackend:线程安全的内存版 entry 存储。
 *
 * 模拟鸿元 25 字段存储语义,但用 ConcurrentHashMap 做持久化层;
 * 真实实现见 :core:memory MemoryRepository(Room + SQLCipher)。
 *
 * 用于:
 * - 鸿元 PR sample impl
 * - 端到端 UI 测试(不需要 Room 初始化)
 * - HongyuanMemoryBackend contract 测试 fixture
 */
class InMemoryMockMemoryBackend : HongyuanMemoryBackend {

    private val store = ConcurrentHashMap<String, MemoryEntry>()
    private val byNamespace = ConcurrentHashMap<String, MutableList<String>>()

    override suspend fun storeEntry(entry: MemoryEntry): StoreResult {
        // 校验 namespace
        if (!entry.namespace.matches(Regex("^[a-z]+:[A-Z]+:.+"))) {
            return StoreResult.fail(StoreResult.ERR_NAMESPACE_INVALID, "invalid namespace: ${entry.namespace}")
        }
        val id = if (entry.id.isBlank()) UUID.randomUUID().toString() else entry.id
        val effective = entry.copy(id = id)
        store[id] = effective
        byNamespace.computeIfAbsent(effective.namespace) { mutableListOf() }.add(id)
        return StoreResult.ok(id)
    }

    override suspend fun retrieveByQuery(query: MemoryQuery): List<MemoryEntry> {
        val candidates = if (query.namespaceFilter == null) {
            store.values.toList()
        } else {
            val nsPrefix = query.namespaceFilter.removeSuffix("*")
            store.values.filter { it.namespace.startsWith(nsPrefix) }
        }
        return candidates
            .map { it to scoreEntry(it, query) }
            .filter { it.second >= query.minScore }
            .sortedByDescending { it.second }
            .take(query.topK)
            .map { it.first }
    }

    override suspend fun getById(entryId: String): MemoryEntry? = store[entryId]

    override suspend fun evolve(entryId: String, updates: Map<String, Any>): EvolveResult {
        val current = store[entryId]
            ?: return EvolveResult.fail(-1, "entry not found: $entryId")
        // 简单 patch:只覆盖 importance / decay
        val patched = current.copy(
            importance = (updates["importance"] as? Number)?.toFloat() ?: current.importance,
            decay = (updates["decay"] as? Number)?.toFloat() ?: current.decay,
        )
        store[entryId] = patched
        return EvolveResult.ok(patched)
    }

    override suspend fun delete(entryId: String): DeleteResult {
        val removed = store.remove(entryId) ?: return DeleteResult.fail(-1, "not found")
        byNamespace[removed.namespace]?.remove(entryId)
        return DeleteResult.ok(1)
    }

    override suspend fun getStats(): MemoryStats {
        val distribution = byNamespace.mapValues { it.value.size.toLong() }
        val avgImp = if (store.isEmpty()) 0.0f else store.values.map { it.importance }.average().toFloat()
        val embCov = if (store.isEmpty()) 0.0f else store.values.count { it.embedding != null }.toFloat() / store.size
        val trustDist = store.values.groupingBy { it.trustStatus }.eachCount().mapValues { it.value.toLong() }
        return MemoryStats(
            totalEntries = store.size.toLong(),
            namespaceDistribution = distribution,
            averageImportance = avgImp,
            embeddingCoverage = embCov,
            trustDistribution = trustDist,
        )
    }

    // ============================================================
    // v45.29 Sprint 26.5: GAP-12/13/14 mock 实现
    // ============================================================

    override suspend fun reverseChainGet(
        request: com.muse.protocol.hongyuan.ReverseChainRequest,
    ): com.muse.protocol.hongyuan.ReverseChainResult {
        // Mock:简单实现 — 沿 namespace 字典序遍历 entry,前 max_depth 个返回
        val scanned = store.values.filter { it.namespace.startsWith(request.startId.substringBeforeLast(":")) }
            .take(request.maxDepth + 1)
        val nodes = scanned.mapIndexed { idx, entry ->
            com.muse.protocol.hongyuan.ReverseChainNode(
                entryId = entry.id,
                depth = idx,
                linkType = request.linkTypes?.firstOrNull() ?: "",
                viaLink = "${request.startId}→${entry.id}",
            )
        }
        return com.muse.protocol.hongyuan.ReverseChainResult(
            startId = request.startId,
            maxDepth = request.maxDepth,
            nodes = nodes,
            cycle = false,
            scannedCount = scanned.size,
            poisonedSkipped = 0,
        )
    }

    override suspend fun adaptiveRank(
        request: com.muse.protocol.hongyuan.AdaptiveRankRequest,
    ): com.muse.protocol.hongyuan.AdaptiveRankResult {
        // Mock:按 importance_score + access_count 启发式排序(简化版)
        val sorted = request.entries
            .filter { it.trustStatus != "rejected" }
            .sortedByDescending { it.importanceScore * 0.6 + it.accessCount * 0.4 }
            .let { if (request.topK > 0) it.take(request.topK) else it }
        val results = sorted.mapIndexed { idx, e ->
            com.muse.protocol.hongyuan.AdaptiveRankResultItem(
                entryId = e.id,
                score = e.importanceScore,
                rank = idx + 1,
            )
        }
        return com.muse.protocol.hongyuan.AdaptiveRankResult(
            results = results,
            applied = results.size,
            poisonedSkipped = request.entries.size - results.size,
            weightsNormalized = false,
        )
    }

    override suspend fun configurePredicateCache(
        config: com.muse.protocol.hongyuan.PredicateCacheConfig,
    ): com.muse.protocol.hongyuan.PredicateCacheStats {
        // Mock:负值拒绝
        if (config.capacity < 0 || config.ttlSeconds < 0) {
            return com.muse.protocol.hongyuan.PredicateCacheStats.fail(
                -1,
                "validation failed: capacity=${config.capacity} ttl=${config.ttlSeconds}",
            )
        }
        predicateCacheCapacity = if (config.capacity <= 0) 128 else config.capacity
        predicateCacheTTL = if (config.ttlSeconds <= 0) 300 else config.ttlSeconds
        return getPredicateCacheStats()
    }

    override suspend fun getPredicateCacheStats(): com.muse.protocol.hongyuan.PredicateCacheStats {
        val size = predicateCacheSize
        val totalAccess = predicateCacheHits + predicateCacheMisses
        return com.muse.protocol.hongyuan.PredicateCacheStats(
            capacity = predicateCacheCapacity,
            size = size,
            hits = predicateCacheHits,
            misses = predicateCacheMisses,
            evictions = predicateCacheEvictions,
            expirations = predicateCacheExpirations,
            hitRate = if (totalAccess == 0L) 0.0 else predicateCacheHits.toDouble() / totalAccess,
        )
    }

    // GAP-14 mock 内部状态(Muse 端 mock 模拟鸿元 cache stats)
    var predicateCacheCapacity: Int = 128
    var predicateCacheTTL: Int = 300
    var predicateCacheSize: Int = 0
    var predicateCacheHits: Long = 0L
    var predicateCacheMisses: Long = 0L
    var predicateCacheEvictions: Long = 0L
    var predicateCacheExpirations: Long = 0L

    /**
     * 简单打分:importance * 1.0(没有 mock 实现真实向量相似度)
     * 真实实现走鸿元 multi_retriever.go(向量 + 图 + BM25 + RRF)
     */
    private fun scoreEntry(entry: MemoryEntry, query: MemoryQuery): Float {
        // 简易:embedding 存在给高分,否则 baseline importance
        return if (entry.embedding != null) entry.importance * 1.2f
        else entry.importance
    }

    /** 测试用:清空所有数据 */
    fun clear() {
        store.clear()
        byNamespace.clear()
    }
}

// ============================================================
// Mock DualModelClient — 规则版,模拟鸿元 rule_engine.go
// ============================================================

/**
 * Mock DualModelClient:4 条规则(InferenceRouter.kt:53-78 移植)。
 *
 * 用于:
 * - 鸿元 PR sample impl(给团队展示 8 类规则 × 6 类意图的简化版)
 * - 单测覆盖决策路径(offline / private / cloudEnabled 等)
 *
 * GAP-5:鸿元 v45.3+ 后替换为 HongyuanSDK_DualModelDecide 真实 C-ABI 调用。
 */
class RuleBasedMockDualModelClient(
    /** 真实 privacyLevel 计算委托,默认 1 */
    private val privacyEstimator: (DualModelQuery) -> Int = { 1 },
) : HongyuanDualModelClient {

    override suspend fun decide(query: DualModelQuery): DualModelDecision {
        return when {
            // 规则 1: 断网强制 offline
            query.isOffline -> DualModelDecision(
                strategy = Strategy.OFFLINE_ONLY,
                reason = "isOffline=true forced offline",
                privacyLevel = privacyEstimator(query),
                complexity = ComplexityLevel.SIMPLE,
                fallbackChain = listOf(Strategy.LOCAL_FIRST),
            )

            // 规则 2: privacyLevel >= 2 强制 local(参考 Muse 现有 InferenceRouter 的 PRIVATE 规则)
            privacyEstimator(query) >= 2 -> DualModelDecision(
                strategy = Strategy.LOCAL_FIRST,
                reason = "high privacy forced local",
                privacyLevel = privacyEstimator(query),
                complexity = ComplexityLevel.MEDIUM,
                fallbackChain = listOf(Strategy.OFFLINE_ONLY),
            )

            // 规则 3: 未启用云端
            !query.cloudEnabled -> DualModelDecision(
                strategy = if (query.requiresTools) Strategy.HYBRID_AUTO else Strategy.LOCAL_FIRST,
                reason = "cloud disabled, local only",
                privacyLevel = privacyEstimator(query),
                complexity = ComplexityLevel.SIMPLE,
                fallbackChain = emptyList(),
            )

            // 规则 4: 启用云端
            else -> DualModelDecision(
                strategy = Strategy.HYBRID_AUTO,
                reason = "cloud enabled, dispatcher auto",
                privacyLevel = privacyEstimator(query),
                complexity = if (query.requiresTools) ComplexityLevel.COMPLEX else ComplexityLevel.MEDIUM,
                fallbackChain = listOf(Strategy.LOCAL_FIRST, Strategy.REMOTE_FIRST),
            )
        }
    }
}