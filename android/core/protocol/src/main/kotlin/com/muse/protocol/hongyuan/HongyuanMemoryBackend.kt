// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// HongyuanMemoryBackend — 鸿元基座 entry 级记忆后端接口契约
//
// 背景:鸿元 SDK v45.x `core/memory` 内部已实现 entry 级 25 字段 MemoryEntry
// (importance/decay/trust/risk/links/entities/reviewed_by...),但 sdkshared 的 C-ABI
// 仍停在 KV 级 HongyuanSDK_MemoryStore(key, value) (C-ABI 缺口 GAP-2/3/4/7)。
//
// Muse 这边按"目标态"先实现接口契约,等鸿元 v45.3+ 暴露 entry 级 C-ABI 后
// 直接 swap 实现(MemoryRepository 改调 HongyuanSDK_MemoryStoreEntry)。
//
// 短期 Muse 实现:MuseMemoryBackend implements HongyuanMemoryBackend,
// 背后走 Room (SQLCipher) + 现有 MemoryItemEntity(9 字段 Muse 子集,
// 鸿元 16 字段留 null/默认 — 见 docs/Hongyuan-CABI-gaps.md §缺口 7)。
//
// 三层语义:
// - entry 级(本接口):每个记忆条目 25 字段,语义丰富
// - 短期 workaround:Muse 9 字段塞进 JSON.stringify 走 KV 级 HongyuanSDK_MemoryStore 桥接
// - 长期:删除 Room 写入,只调 HongyuanSDK_MemoryStoreEntry

package com.muse.protocol.hongyuan

import kotlinx.serialization.Serializable

/**
 * 鸿元 entry 级记忆后端接口契约(Muse 端)
 *
 * 实现这个接口 = Muse 端把"entry 级"记忆能力暴露给上层(UI / 同步 / 演化)
 *
 * 对应 C-ABI 缺口:
 * - GAP-2 storeEntry → HongyuanSDK_MemoryStoreEntry
 * - GAP-3 retrieveByQuery → HongyuanSDK_MemoryRetrieveByQuery
 * - GAP-4 evolve → HongyuanSDK_MemoryEvolve
 * - GAP-7 schema → docs/Hongyuan-CABI-gaps.md §缺口 7 JSON Schema
 */
interface HongyuanMemoryBackend {

    /**
     * 写入一条 entry(25 字段全接受,见 [MemoryEntry])
     *
     * @return [StoreResult] 含 entry_id 与持久化状态
     */
    suspend fun storeEntry(entry: MemoryEntry): StoreResult

    /**
     * 按自然语言 + namespace + topK 检索
     *
     * 鸿元内部走 `core/memory/multi_retriever.go` (向量 + 图 + BM25 + RRF 融合)
     * + `core/memory/guard.go` 反投毒检查(被污染条目 score=0 但仍返回便于审计)
     *
     * @param query 查询条件
     * @return 按 score 倒序的 entry 列表;无匹配返回空列表
     */
    suspend fun retrieveByQuery(query: MemoryQuery): List<MemoryEntry>

    /**
     * 按 entry_id 精确查询
     *
     * @return 不存在返回 null
     */
    suspend fun getById(entryId: String): MemoryEntry?

    /**
     * 演化(部分字段更新)
     *
     * 对应 GAP-4 `MemoryEvolve`。短期 Muse 暂不演化(只增不删);
     * 鸿元 v45.4+ 后启用。
     *
     * updates 是 MemoryEntry 子集,只填要改的字段;decay 重新计算,
     * importance 累加而非覆盖。
     *
     * @return [EvolveResult] 含 evolve 后的完整 entry
     */
    suspend fun evolve(entryId: String, updates: Map<String, Any>): EvolveResult

    /**
     * 删除一条 entry
     *
     * @return [DeleteResult] 含删除是否成功 + 影响行数
     */
    suspend fun delete(entryId: String): DeleteResult

    /**
     * 后端统计(用于 UI 显示 + 健康检查)
     */
    suspend fun getStats(): MemoryStats

    // ============================================================
    // v45.29 Sprint 26.5: GAP-12/13/14 新增方法
    //
    // 这 4 个方法有 default 实现(抛 NotImplementedError),
    // Muse 端现有 Room 实现(MuseMemoryBackend)暂未实装,
    // Sprint 27+ 再补 Room 端 reverse chain / adaptive rank 表 + 索引。
    // ============================================================

    /**
     * GAP-12 反向引用链 BFS
     *
     * 鸿元 `core/memory/reverse_chain.go` 实装:从 start_id 出发,沿 link_types
     * 反向追溯,返回最多 max_depth 跳的链路 + cycle 检测。
     *
     * @param request [ReverseChainRequest] 起始节点 + 跳数限制 + link_type 白名单
     * @return [ReverseChainResult] 含节点列表、cycle 标志、stats
     */
    suspend fun reverseChainGet(request: ReverseChainRequest): ReverseChainResult =
        throw NotImplementedError("reverseChainGet not implemented yet (Sprint 27+ Room 索引)")

    /**
     * GAP-13 自适应 ranker
     *
     * 鸿元 `core/memory/adaptive.go` 实装:按 recency + frequency + importance
     * 三因子加权排序,支持自定义权重。
     *
     * @param request [AdaptiveRankRequest] entries + now + top_k + weights
     * @return [AdaptiveRankResult] 含排序后 results + stats(applied/skipped/poisoned)
     */
    suspend fun adaptiveRank(request: AdaptiveRankRequest): AdaptiveRankResult =
        throw NotImplementedError("adaptiveRank not implemented yet (Sprint 27+ Room 索引)")

    /**
     * GAP-14 谓词缓存配置
     *
     * 鸿元 `core/memory/predicate_cache.go` 配置 capacity + ttl,
     * capacity 缩小立即 evict,ttl 变化对已缓存 entry 不重算 expireAt。
     *
     * @param config [PredicateCacheConfig] capacity + ttl_seconds
     * @return [PredicateCacheStats] 配置后的实际生效 stats
     */
    suspend fun configurePredicateCache(config: PredicateCacheConfig): PredicateCacheStats =
        throw NotImplementedError("configurePredicateCache not implemented yet (Sprint 27+ JNA 路径)")

    /**
     * GAP-14 谓词缓存统计
     *
     * @return [PredicateCacheStats] 当前 capacity/size/hits/misses/evictions/expirations/hit_rate
     */
    suspend fun getPredicateCacheStats(): PredicateCacheStats =
        throw NotImplementedError("getPredicateCacheStats not implemented yet (Sprint 27+ JNA 路径)")
}

/**
 * 鸿元 entry 级记忆条目(33 字段,详见 GrandSource/core/memory/types.go)
 *
 * Muse 9 字段映射:
 * - id ← MemoryItem.key (UUID 化)
 * - namespace ← "persona:{personaId}:{scope}" 派生(实际存于 id 字段,regex 校验)
 * - content ← MemoryItem.value
 * - importance ← MemoryItem.salience
 * - valid_time_ms ← MemoryItem.validTime (epoch ms, null → 当前)
 * - transaction_time_ms ← MemoryItem.transactionTime
 * - provenance ← MemoryItem.provenance (JSON 字符串)
 * - embedding ← MemoryItem.embedding (ByteArray → FloatArray)
 *
 * 鸿元独有字段(短期 Muse 不写,鸿元自动填):
 * trust_status / risk_score / links / entities / reviewed_by / review_notes /
 * decay / mime_type(GAP-11 多模态)/ match_type / score / rank(GAP-3 检索结果)
 *
 * v45.29 Sprint 26 新增字段(matchType / score / rank / mimeType)— 对齐
 * GAP-3 retrieve 返回值 + GAP-11 多模态 mime_type 主字段。
 */
// 注:含 FloatArray(向量),kotlinx-serialization 默认不直接支持 FloatArray 序列化
// (ByteArray 支持)。Muse 侧序列化由上层的 Json.encodeToString(MemoryEntry.serializer())
// 通过自定义 Serializer 处理;此注解暂保留以满足未来的序列器生成。
@Suppress("ArrayInDataClass")
data class MemoryEntry(
    /** 全局唯一 ID(UUID);GAP-7 schema 要求 `^[a-z]+:[A-Za-z]+:.+`(namespace 前缀) */
    val id: String,

    /** 分层命名空间,格式 `tier:type:scope`,例 `persona:MASTER:user.profile`。
     *  派生自 id 字段(`id.substringBeforeLast(':')`)— 鸿元 GAP-7 schema 把 namespace
     *  嵌在 id 里,不单独存字段。 */
    val namespace: String,

    /** 主体内容(明文,本地加密保护) */
    val content: String,

    /** 向量表示(null = 走 BM25 路径);与 Muse MemoryItem.embedding(ByteArray)对齐,
     *  浮点字节序见 [embeddingBytesPerFloat] */
    val embedding: ByteArray? = null,

    /** 重要度 0-1,自动衰减 */
    val importance: Float = 0.5f,

    /** 衰减率 0=永不衰减,1=立即衰减 */
    val decay: Float = 0.0f,

    /** 生效时间(epoch ms) */
    val validTimeMs: Long,

    /** 事务时间(epoch ms) */
    val transactionTimeMs: Long,

    /** 溯源链(JSON,见鸿元 schema provenance 字段) */
    val provenanceJson: String? = null,

    /** 反投毒标记,鸿元 guard 模块自动填,Muse 只读 */
    val trustStatus: TrustStatus = TrustStatus.UNVERIFIED,

    /** 风险评分 0-1,鸿元自动填,Muse 只读 */
    val riskScore: Float? = null,

    /** 关联 entry_id 列表,鸿元自动建立,Muse 只读 */
    val links: List<String> = emptyList(),

    /** 命名实体抽取结果,鸿元 NER,Muse 只读 */
    val entities: List<Entity> = emptyList(),

    /** 审计人 / 模块 */
    val reviewedBy: String? = null,

    /** 审计备注 */
    val reviewNotes: String? = null,

    // ===== v45.29 Sprint 26 新增字段(GAP-3 retrieve + GAP-11 多模态) =====

    /** MIME type(GAP-11 主字段;`text/plain` / `image/jpeg` / `audio/mp3` 等)。
     *  之前走 `metadata["mime_type"]`,Sprint 26 提升到顶层字段。
     *  默认 `text/plain`(向后兼容老 entry)。 */
    val mimeType: String = "text/plain",

    /** GAP-3 检索结果的 match type(string;鸿元 `match_type` 字段)。
     *  例如:`"vector"` / `"bm25"` / `"hybrid"` / `"entity"` / `"temporal"`。
     *  仅 retrieveByQuery 返回的 entry 有值;写入时填空字符串。 */
    val matchType: String = "",

    /** GAP-3 检索结果的综合 score(0-1;RRF 融合后)。仅 retrieveByQuery 返回。 */
    val score: Double = 0.0,

    /** GAP-3 检索结果的 rank(1-indexed;倒序排列后填充)。
     *  仅 retrieveByQuery 返回;写入时为 0。 */
    val rank: Int = 0,
) {
    init {
        // v45.29 Sprint 26:regex 从 `^[a-z]+:[A-Z]+:.+` (PascalCase 强制)→
        // `^[a-z]+:[A-Za-z]+:.+` (任意大小写),对齐鸿元 v1.2 schema(允许 system:audit:* 等)
        require(namespace.matches(Regex("^[a-z]+:[A-Za-z]+:.+"))) {
            "namespace 必须匹配 tier:type:scope 格式,实际: $namespace"
        }
        require(importance in 0.0f..1.0f) { "importance 必须在 [0,1],实际: $importance" }
        require(decay in 0.0f..1.0f) { "decay 必须在 [0,1],实际: $decay" }
        require(score in 0.0..1.0) { "score 必须在 [0,1],实际: $score" }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MemoryEntry) return false
        return id == other.id
    }

    override fun hashCode(): Int = id.hashCode()

    companion object {
        /** 浮点字节数(Muse 端传输用 FloatArray→ByteArray,4 字节/浮点) */
        const val EMBEDDING_BYTES_PER_FLOAT = 4

        /** 反投毒状态:序列化别名(避免 TrustStatus 字段名变更影响存储兼容) */
        const val SERIALIZATION_ALIAS_V1 = "memory_entry_v1"
    }
}

/**
 * 反投毒状态枚举(鸿元 guard 模块产出)
 */
@Serializable
enum class TrustStatus {
    /** 默认,未审计 */
    UNVERIFIED,

    /** 通过反投毒检查 */
    TRUSTED,

    /** 被反投毒检查标记,score 自动置 0 */
    TAINTED,
}

/**
 * 命名实体(鸿元 NER 抽取)
 */
@Serializable
data class Entity(
    val name: String,
    val type: String,
    val score: Float = 1.0f,
)

/**
 * 记忆查询请求(对齐鸿元 MemoryRetrieveByQuery C-ABI)
 */
@Serializable
data class MemoryQuery(
    /** 自然语言查询 */
    val queryText: String,

    /** namespace 过滤,null = 全部;支持通配符(如 `persona:MASTER:*`) */
    val namespaceFilter: String? = null,

    /** 返回条数,默认 5 */
    val topK: Int = 5,

    /** 最低分数,默认 0.0 */
    val minScore: Float = 0.0f,

    /** 是否启用向量检索(1/0);embedding 缺失时自动降级 BM25 */
    val useVectorSearch: Boolean = true,
)

/**
 * 写入结果(GAP-2 storeEntry)
 */
data class StoreResult(
    val entryId: String,
    val success: Boolean,
    val errorCode: Int? = null,
    val errorMessage: String? = null,
) {
    companion object {
        /** C-ABI 错误码(对齐鸿元 HongyuanSDK_MemoryStoreEntry) */
        const val ERR_NAMESPACE_INVALID = -10
        const val ERR_PERSIST_FAILED = -20
        const val ERR_HANDLE_INVALID = -30
        const val ERR_EMBEDDING_DIM_MISMATCH = -40

        fun ok(entryId: String) = StoreResult(entryId, true)
        fun fail(code: Int, msg: String) = StoreResult("", false, code, msg)
    }
}

/**
 * 演化结果(GAP-4 evolve)
 */
data class EvolveResult(
    val entry: MemoryEntry?,
    val success: Boolean,
    val errorCode: Int? = null,
    val errorMessage: String? = null,
) {
    companion object {
        fun ok(entry: MemoryEntry) = EvolveResult(entry, true)
        fun fail(code: Int, msg: String) = EvolveResult(null, false, code, msg)
    }
}

/**
 * 删除结果
 */
data class DeleteResult(
    val deletedCount: Int,
    val success: Boolean,
    val errorCode: Int? = null,
    val errorMessage: String? = null,
) {
    companion object {
        fun ok(count: Int = 1) = DeleteResult(count, true)
        fun fail(code: Int, msg: String) = DeleteResult(0, false, code, msg)
    }
}

/**
 * 后端统计(用于 UI 显示 + 健康检查)
 */
@Serializable
data class MemoryStats(
    /** 总条目数 */
    val totalEntries: Long,
    /** namespace 分布 */
    val namespaceDistribution: Map<String, Long> = emptyMap(),
    /** 平均重要度 */
    val averageImportance: Float = 0.0f,
    /** 向量化覆盖率,0-1 */
    val embeddingCoverage: Float = 0.0f,
    /** trust_status 分布 */
    val trustDistribution: Map<TrustStatus, Long> = emptyMap(),
)

// ============================================================
// v45.29 Sprint 26.5: GAP-12/13/14 data classes
// ============================================================

/**
 * GAP-12 反向引用链请求
 *
 * 鸿元端 `reverseChainInput`:`{ start_id, max_depth, link_types[] }`
 */
@Serializable
data class ReverseChainRequest(
    /** 起始 entry_id(包含 namespace 前缀,如 `memory:Alice:a`) */
    val startId: String,
    /** 最大跳数,1-10;默认 3 */
    val maxDepth: Int = 3,
    /** link_type 白名单(可选);null/空 = 全 link_type 通过 */
    val linkTypes: List<String>? = null,
)

/**
 * GAP-12 反向引用链单个节点
 *
 * 鸿元端 `chainNodeOutput`:`{ entry_id, depth, link_type, via_link }`
 */
@Serializable
data class ReverseChainNode(
    val entryId: String,
    val depth: Int,
    val linkType: String = "",
    val viaLink: String = "",  // 复合字符串 "<source_id>→<target_id>"
)

/**
 * GAP-12 反向引用链结果
 */
@Serializable
data class ReverseChainResult(
    val startId: String,
    val maxDepth: Int,
    val nodes: List<ReverseChainNode> = emptyList(),
    /** 是否检测到 cycle */
    val cycle: Boolean = false,
    /** 统计:scanned / poisoned_skipped / link_type_filtered */
    val scannedCount: Int = 0,
    val poisonedSkipped: Int = 0,
) {
    companion object {
        fun fail(errorCode: Int, message: String): ReverseChainResult =
            ReverseChainResult(startId = "", maxDepth = 0)
    }
}

/**
 * GAP-13 自适应 ranker 请求
 *
 * 鸿元端 `adaptiveRankInput`:`{ entries[], now_unix_ms, top_k, weights{} }`
 */
@Serializable
data class AdaptiveRankRequest(
    /** 待排序的 entry 子集(只需 5 个评分字段:id + created_at_ms + access_count + importance_score + trust_status) */
    val entries: List<AdaptiveRankEntryInput>,
    /** 当前时间 epoch ms;0 = 走鸿元 time.Now() */
    val nowUnixMs: Long = 0L,
    /** 返回 top_k,0 = 全部 */
    val topK: Int = 0,
    /** 三因子权重(null = 走鸿元 default: recency 0.4 + frequency 0.3 + importance 0.3) */
    val weights: AdaptiveRankWeights? = null,
)

/**
 * GAP-13 评分公式的 4 输入(鸿元端 `adaptiveEntryInput`)
 */
@Serializable
data class AdaptiveRankEntryInput(
    val id: String,
    val createdAtMs: Long,
    val accessCount: Int,
    val importanceScore: Double,
    val trustStatus: String = "approved",
)

/**
 * GAP-13 三因子权重
 *
 * 鸿元端校验:负值拒绝("error: validation failed");
 * 0 → default;总和不必为 1(公式内部归一化)
 */
@Serializable
data class AdaptiveRankWeights(
    val recency: Double = 0.4,
    val frequency: Double = 0.3,
    val importance: Double = 0.3,
)

/**
 * GAP-13 排序后单条
 */
@Serializable
data class AdaptiveRankResultItem(
    val entryId: String,
    val score: Double,
    val rank: Int,
)

/**
 * GAP-13 自适应 ranker 结果
 */
@Serializable
data class AdaptiveRankResult(
    val results: List<AdaptiveRankResultItem> = emptyList(),
    /** 统计:applied / skipped(REJECTED)/ weights_normalized */
    val applied: Int = 0,
    val poisonedSkipped: Int = 0,
    val weightsNormalized: Boolean = false,
) {
    companion object {
        fun fail(errorCode: Int, message: String): AdaptiveRankResult = AdaptiveRankResult()
    }
}

/**
 * GAP-14 谓词缓存配置
 *
 * 鸿元端 `predicateCacheConfig`:`{ capacity, ttl_seconds }`
 */
@Serializable
data class PredicateCacheConfig(
    /** 容量;0 = default(128);负值 → 拒绝 */
    val capacity: Int = 0,
    /** TTL(秒);0 = default(300s = 5min);负值 → 拒绝 */
    val ttlSeconds: Int = 0,
)

/**
 * GAP-14 谓词缓存统计
 *
 * 鸿元端 `predicateCacheStatsOutput`:`{ capacity, size, hits, misses, evictions, expirations, hit_rate }`
 */
@Serializable
data class PredicateCacheStats(
    val capacity: Int = 0,
    val size: Int = 0,
    val hits: Long = 0L,
    val misses: Long = 0L,
    val evictions: Long = 0L,
    val expirations: Long = 0L,
    val hitRate: Double = 0.0,
) {
    companion object {
        fun fail(errorCode: Int, message: String): PredicateCacheStats = PredicateCacheStats()
    }
}