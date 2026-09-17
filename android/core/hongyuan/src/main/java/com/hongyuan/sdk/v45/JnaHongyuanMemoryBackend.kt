// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// JnaHongyuanMemoryBackend — implements HongyuanMemoryBackend over 鸿元 v45.29+ C-ABI
//
// v45.29 Sprint 26 重构(对齐 grand-redesign-v3 §11.x + Muse-鸿元联调问题盘点):
// - GAP-2 MemoryStoreEntry:改单 JSON 参(完整 33 字段 GAP-7 schema)
//   不再手算 IEEE 754 / Pointer 偏移 — 让鸿元 schema_validator 自动跑
//   (Sprint 1 GAP-7 完成,namespace regex + 反投毒 + importance clamp)
// - GAP-3 MemoryRetrieveByQuery:改单 JSON 参 {query, top_k, memory_type, options}
//   返回字段名对齐鸿元端:`entry_uuid` (was `entry_id`) / `score` / `rank` /
//   `match_type` / `content` / `trust_status`(去掉 namespace/fromCache — 鸿元端不返)
// - GAP-4 MemoryEvolve:仍走 fallback(鸿元 v45.29 没单独 evolve JNA binding;
//   现 `HongyuanSDK_MemoryEvolve` 已实装,Sprint 26.5 补 binding)
//
// 设计原则:
// - 签名变动隔离:鸿元 PR 出 → 只改 HongyuanV45Native.kt + 本文件
// - 错误码翻译:鸿元 C-ABI 返回 JSON "error: ..." 字符串 → Kotlin StoreResult
// - cstring 内存契约:沿用 HongyuanSDK.readCString 模式

package com.hongyuan.sdk.v45

import com.muse.protocol.hongyuan.AdaptiveRankEntryInput
import com.muse.protocol.hongyuan.AdaptiveRankRequest
import com.muse.protocol.hongyuan.AdaptiveRankResult
import com.muse.protocol.hongyuan.AdaptiveRankResultItem
import com.muse.protocol.hongyuan.AdaptiveRankWeights
import com.muse.protocol.hongyuan.DeleteResult
import com.muse.protocol.hongyuan.EvolveResult
import com.muse.protocol.hongyuan.HongyuanMemoryBackend
import com.muse.protocol.hongyuan.MemoryEntry
import com.muse.protocol.hongyuan.MemoryQuery
import com.muse.protocol.hongyuan.MemoryStats
import com.muse.protocol.hongyuan.PredicateCacheConfig
import com.muse.protocol.hongyuan.PredicateCacheStats
import com.muse.protocol.hongyuan.ReverseChainNode
import com.muse.protocol.hongyuan.ReverseChainRequest
import com.muse.protocol.hongyuan.ReverseChainResult
import com.muse.protocol.hongyuan.StoreResult
import com.sun.jna.Pointer
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * 鸿元 C-ABI MemoryStoreEntry 输入 JSON 镜像(GAP-7 schema 33 字段子集)
 *
 * v45.29 Sprint 26:鸿元端走 GAP-7 schema validator,只需提供 33 字段中 Muse 关心的
 * 11 个字段(其余字段 namespace 校验器 / 反投毒 / importance clamp / decay 计算
 * 都由鸿元端自动补齐)。
 *
 * 字段对齐:
 *   - id          ← Muse MemoryEntry.id(本身含 namespace 前缀 `^[a-z]+:[A-Za-z]+:.+`)
 *   - content     ← Muse MemoryEntry.content
 *   - type        ← Muse MemoryEntry.type(目前只用 3 enum: correct_flow/error_pattern/deviation)
 *   - metadata    ← Muse MemoryEntry.provenanceJson 反序列化(Muse 暂未拆分 Provenance 类型)
 *   - embedding   ← ByteArray → FloatArray → List<Float>(鸿元端自动 normalize)
 *   - valid_from  ← validTimeMs(epoch ms → ISO 8601 字符串)
 *   - trust_status ← Muse MemoryEntry.trustStatus 字符串
 *   - importance_score ← Muse MemoryEntry.importance(clamped 0-1)
 *   - decay_factor ← Muse MemoryEntry.decay
 *   - user_id / agent_id / app_id / run_id ← Muse Scope 4 维
 *   - mime_type   ← Muse MemoryEntry.mimeType
 */
@Serializable
internal data class MemoryStoreEntryRequestJson(
    val id: String,
    val content: String,
    val type: String = "correct_flow",
    /** ISO 8601 字符串;鸿元 v1 schema required,默认用 transactionTimeMs 或当前时间 */
    val created_at: String = "",
    val embedding: List<Float> = emptyList(),
    val valid_from: String = "",
    val trust_status: String = "approved",
    val importance_score: Float = 0.5f,
    val decay_factor: Float = 0.1f,
    val metadata: Map<String, String> = emptyMap(),
    val user_id: String = "",
    val agent_id: String = "",
    val app_id: String = "",
    val run_id: String = "",
    // v45.29 Sprint 26.5:鸿元 v1 schema 不含 mime_type 字段(33 fields)
    // v2 schema 升级后,Muse MemoryEntry.mimeType 可作为 metadata 字段扩展,
    // 或等待鸿元 schema v2 单独接入
)

/**
 * 鸿元 C-ABI MemoryStoreEntry 返回 JSON 镜像
 *
 * 鸿元返回:{ "entry_uuid": "...", "stored_at_ms": 1737000000000, "version": 1 }
 */
@Serializable
internal data class MemoryStoreEntryResponseJson(
    val entry_uuid: String = "",
    val stored_at_ms: Long = 0L,
    val version: Int = 0,
)

/**
 * 鸿元 C-ABI MemoryRetrieveByQuery 输入 JSON 镜像
 *
 * 鸿元端 (memory.go:155-159) `retrieveRequestInput`:
 *   { query: string, top_k: int, memory_type: MemoryType, options: map }
 *
 * v45.29 Sprint 26:options 透传 Muse namespace filter(若提供)。
 */
@Serializable
internal data class MemoryRetrieveRequestJson(
    val query: String,
    val top_k: Int = 5,
    val memory_type: String = "",
    val options: Map<String, String> = emptyMap(),
)

/**
 * 鸿元 C-ABI MemoryRetrieveByQuery 返回 JSON 数组元素镜像
 *
 * 鸿元端 (memory.go:170-178) `retrieveResultItem`:
 *   { entry_uuid, score, rank, match_type, content, trust_status }
 *
 * v45.29 Sprint 26:对齐鸿元端字段名(`entry_uuid` 替换 Muse 旧的 `entry_id`,
 * 删 `namespace` 和 `fromCache` — 鸿元端不返这两个字段)。
 */
@Serializable
internal data class MemoryRetrieveResultEntryJson(
    val entry_uuid: String,
    val score: Double = 0.0,
    val rank: Int = 0,
    val match_type: String = "",
    val content: String = "",
    val trust_status: String = "",
)

// ============================================================
// v45.29 Sprint 26.5: GAP-12/13/14 JSON 镜像
// ============================================================

/**
 * GAP-12 ReverseChainGet 输入 JSON
 *
 * 鸿元端 `reverseChainInput`:`{ start_id, max_depth, link_types[] }`
 */
@Serializable
internal data class ReverseChainRequestJson(
    val start_id: String,
    val max_depth: Int,
    val link_types: List<String> = emptyList(),
)

/**
 * GAP-12 ReverseChainGet 单个节点
 */
@Serializable
internal data class ReverseChainNodeJson(
    val entry_id: String,
    val depth: Int,
    val link_type: String = "",
    val via_link: String = "",
)

/**
 * GAP-12 ReverseChainGet 统计
 */
@Serializable
internal data class ReverseChainStatsJson(
    val scanned: Int = 0,
    val poisoned_skipped: Int = 0,
    val link_type_filtered: Int = 0,
)

/**
 * GAP-12 ReverseChainGet 输出 JSON
 */
@Serializable
internal data class ReverseChainResponseJson(
    val start_id: String,
    val max_depth: Int,
    val nodes: List<ReverseChainNodeJson> = emptyList(),
    val cycle: Boolean = false,
    val stats: ReverseChainStatsJson = ReverseChainStatsJson(),
)

/**
 * GAP-13 AdaptiveRank 输入 JSON(单个 entry 子集)
 *
 * 鸿元端 `adaptiveEntryInput`:`{ id, created_at_ms, access_count, importance_score, trust_status }`
 */
@Serializable
internal data class AdaptiveRankEntryInputJson(
    val id: String,
    val created_at_ms: Long,
    val access_count: Int,
    val importance_score: Double,
    val trust_status: String = "approved",
)

/**
 * GAP-13 AdaptiveRank 三因子权重
 */
@Serializable
internal data class AdaptiveRankWeightsJson(
    val recency: Double,
    val frequency: Double,
    val importance: Double,
)

/**
 * GAP-13 AdaptiveRank 输入 JSON
 */
@Serializable
internal data class AdaptiveRankRequestJson(
    val entries: List<AdaptiveRankEntryInputJson>,
    val now_unix_ms: Long = 0,
    val top_k: Int = 0,
    val weights: AdaptiveRankWeightsJson? = null,
)

/**
 * GAP-13 AdaptiveRank 输出单条
 */
@Serializable
internal data class AdaptiveRankResultItemJson(
    val entry_id: String,
    val score: Double,
    val rank: Int,
)

/**
 * GAP-13 AdaptiveRank 统计
 */
@Serializable
internal data class AdaptiveRankStatsJson(
    val applied: Int = 0,
    val poisoned_skipped: Int = 0,
    val weights_normalized: Boolean = false,
)

/**
 * GAP-13 AdaptiveRank 输出 JSON
 */
@Serializable
internal data class AdaptiveRankResponseJson(
    val results: List<AdaptiveRankResultItemJson> = emptyList(),
    val stats: AdaptiveRankStatsJson = AdaptiveRankStatsJson(),
)

/**
 * GAP-14 PredicateCacheConfigure 输入 JSON
 */
@Serializable
internal data class PredicateCacheConfigJson(
    val capacity: Int = 0,
    val ttl_seconds: Int = 0,
)

/**
 * GAP-14 PredicateCacheConfigure/Stats 输出 JSON(7 字段)
 */
@Serializable
internal data class PredicateCacheStatsJson(
    val capacity: Int = 0,
    val size: Int = 0,
    val hits: Long = 0,
    val misses: Long = 0,
    val evictions: Long = 0,
    val expirations: Long = 0,
    val hit_rate: Double = 0.0,
)

/**
 * JNA-backed HongyuanMemoryBackend
 *
 * v45.29 Sprint 26:文件名 `JnaHonyuanMemoryBackend.kt` → `JnaHongyuanMemoryBackend.kt`
 * (typo 修复,与同目录 `JnaHongyuanDualModelClient.kt` 拼写对齐)。
 *
 * @param native 鸿元 v45.29+ JNA interface(测试可注入 mock 实现)
 * @param handle 鸿元 SDK instance handle(由 HongyuanSDK.newInstance 返回)
 *
 * 设计:构造参数类型必须是 public-friendly,JNA interface 设为 internal 后,
 * 构造参数类型仍可用(因为 internal 类型作为参数是合法的);但暴露成 public 类
 * 持有 internal 字段会触发编译错。所以 class 改 internal,工厂函数 public。
 */
internal class JnaHongyuanMemoryBackend(
    private val native: HongyuanV45Native,
    private val handle: Long,
) : HongyuanMemoryBackend {

    override suspend fun storeEntry(entry: MemoryEntry): StoreResult {
        // GAP-2:组装完整 33 字段 GAP-7 schema JSON,自动过鸿元端:
        //   - JSON 语法校验
        //   - namespace regex `^[a-z]+:[A-Za-z]+:.+` (v1.2)
        //   - 反投毒(REJECTED trust_status 拒绝入库)
        //   - importance clamp 0-1
        //   - 自动 normalize embedding
        val embeddingFloats: List<Float> = entry.embedding?.let { bytes ->
            if (bytes.isEmpty()) emptyList()
            else List(bytes.size / MemoryEntry.EMBEDDING_BYTES_PER_FLOAT) { i ->
                val offset = i * MemoryEntry.EMBEDDING_BYTES_PER_FLOAT
                val bits = (bytes[offset].toInt() and 0xFF) or
                    ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
                    ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
                    ((bytes[offset + 3].toInt() and 0xFF) shl 24)
                Float.fromBits(bits)
            }
        } ?: emptyList()

        // v45.29 Sprint 26.5:鸿元端 `required` 含 `id/content/type/created_at`,
        // 但 MemoryEntry 没有 `type` 字段 — 硬编码 `correct_flow` 默认值。
        // 注意:v45Json.encodeDefaults = false 会省略默认值字段,
        // 但鸿元 schema validator 拒绝 "type" 缺失。用 storeJson(encodeDefaults=true) 显式序列化。
        val createdAt = if (entry.transactionTimeMs > 0) {
            epochMsToIso8601(entry.transactionTimeMs)
        } else {
            epochMsToIso8601(System.currentTimeMillis())
        }
        val inputJson = storeJson.encodeToString(
            MemoryStoreEntryRequestJson.serializer(),
            MemoryStoreEntryRequestJson(
                id = entry.id,
                content = entry.content,
                type = "correct_flow", // TODO: Muse MemoryEntry 暂未拆分 Type enum
                created_at = createdAt, // 鸿元 v1 schema required 字段
                embedding = embeddingFloats,
                valid_from = if (entry.validTimeMs > 0) epochMsToIso8601(entry.validTimeMs) else "",
                trust_status = "approved", // TODO: Muse MemoryEntry.trustStatus 字段
                importance_score = entry.importance.coerceIn(0f, 1f),
                decay_factor = entry.decay.coerceIn(0f, 1f),
                metadata = parseProvenanceMetadata(entry.provenanceJson),
                // mime_type 故意省略 — 鸿元 v1 schema 不接受(Sprint 26.5 Pitfall)
                // 后续 schema v2 加 mime_type 后,Muse 端 mapper 改为 metadata["mime_type"]
            ),
        )

        val ptr = native.HongyuanSDK_MemoryStoreEntry(
            handle = handle,
            entryJSON = inputJson,
        ) ?: return StoreResult.fail(StoreResult.ERR_HANDLE_INVALID, "鸿元 C-ABI 返回 null")

        val json = readCString(ptr) ?: return StoreResult.fail(
            StoreResult.ERR_HANDLE_INVALID, "鸿元 C-ABI cstring null",
        )

        return parseStoreEntryResponse(json, entry.id)
    }

    /**
     * 解析 storeEntry 响应 JSON,翻译 error 前缀到 StoreResult.ERR_*
     */
    private fun parseStoreEntryResponse(json: String, fallbackId: String): StoreResult {
        if (json.startsWith("error:")) {
            return when {
                json.contains("namespace invalid") -> StoreResult.fail(
                    StoreResult.ERR_NAMESPACE_INVALID, json,
                )
                json.contains("poisoned entry rejected") -> StoreResult.fail(
                    StoreResult.ERR_NAMESPACE_INVALID, "反投毒拒绝: $json",
                )
                json.contains("schema validation") -> StoreResult.fail(
                    StoreResult.ERR_NAMESPACE_INVALID, json,
                )
                json.contains("store failed") -> StoreResult.fail(
                    StoreResult.ERR_PERSIST_FAILED, json,
                )
                json.contains("handle not found") -> StoreResult.fail(
                    StoreResult.ERR_HANDLE_INVALID, json,
                )
                else -> StoreResult.fail(StoreResult.ERR_PERSIST_FAILED, json)
            }
        }

        return try {
            val r = v45Json.decodeFromString(
                MemoryStoreEntryResponseJson.serializer(),
                json,
            )
            StoreResult.ok(r.entry_uuid.ifBlank { fallbackId })
        } catch (e: Exception) {
            StoreResult.fail(StoreResult.ERR_PERSIST_FAILED, "解析失败: ${e.message?.take(80)} | $json")
        }
    }

    override suspend fun retrieveByQuery(query: MemoryQuery): List<MemoryEntry> {
        // GAP-3:组装 query JSON
        val optionsMap: Map<String, String> =
            query.namespaceFilter?.takeIf { it.isNotBlank() }
                ?.let { mapOf("namespace" to it) }
                ?: emptyMap()
        val inputJson = v45Json.encodeToString(
            MemoryRetrieveRequestJson.serializer(),
            MemoryRetrieveRequestJson(
                query = query.queryText,
                top_k = if (query.topK <= 0) 5 else query.topK,
                memory_type = "", // TODO: Muse MemoryQuery 暂未拆分 MemoryType
                options = optionsMap,
            ),
        )

        val ptr = native.HongyuanSDK_MemoryRetrieveByQuery(
            handle = handle,
            queryJSON = inputJson,
        ) ?: return emptyList()

        val json = readCString(ptr) ?: return emptyList()

        if (json.startsWith("error:") || json == "[]") return emptyList()

        return try {
            val results = v45Json.decodeFromString<List<MemoryRetrieveResultEntryJson>>(json)
            results.map { r ->
                // 鸿元 GAP-3 返回的 entry 不带 embedding(Muse 端按需二次查 storeEntry)
                // 重要字段从 results 拿,其他字段留 Muse 默认值
                MemoryEntry(
                    id = r.entry_uuid,
                    namespace = r.entry_uuid.substringBeforeLast(':', ""),
                    content = r.content,
                    importance = r.score.coerceIn(0.0, 1.0).toFloat(),
                    validTimeMs = 0L,
                    transactionTimeMs = 0L,
                    trustStatus = runCatching {
                        com.muse.protocol.hongyuan.TrustStatus.valueOf(r.trust_status.uppercase())
                    }.getOrDefault(com.muse.protocol.hongyuan.TrustStatus.UNVERIFIED),
                    matchType = r.match_type,
                    score = r.score,
                    rank = r.rank,
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    override suspend fun getById(entryId: String): MemoryEntry? {
        // 鸿元 v45.29 无独立 MemoryGetByID JNA binding(HongyuanV45Native.kt 没绑,
        // sdkshared/memory.go 有 `HongyuanSDK_MemoryGetByID` 但 Sprint 26.5 补)。
        // 短期 Muse 端 fallback:retrieveByQuery 单条变体
        val results = retrieveByQuery(
            MemoryQuery(
                queryText = entryId,
                topK = 1,
                minScore = 0f,
                useVectorSearch = false,
            ),
        )
        return results.firstOrNull { it.id == entryId }
    }

    override suspend fun evolve(entryId: String, updates: Map<String, Any>): EvolveResult {
        // GAP-4 v45.29:直接调鸿元端 `HongyuanSDK_MemoryEvolve(handle, threshold)`,
        // threshold 是 reviewThreshold(不是单 entry 更新)— 鸿元 EvolutionLoop
        // 会扫描所有 access_count >= threshold 的 entry 并自动 decay 调整。
        //
        // Muse 端 `updates` 参数语义:虽然 Muse 端叫"evolve entry",但鸿元 C-ABI
        // 是 batch EvolutionLoop。Muse 端协议这里保持 `updates` 兼容性,实际调
        // 用时从 updates 提取 threshold(默认 100)。
        val threshold = (updates["threshold"] as? Number)?.toInt() ?: 100

        val ptr = native.HongyuanSDK_MemoryEvolve(
            handle = handle,
            threshold = threshold,
        ) ?: return EvolveResult.fail(-1, "鸿元 C-ABI 返回 null")

        val json = readCString(ptr) ?: return EvolveResult.fail(-1, "鸿元 C-ABI cstring null")

        if (json.startsWith("error:") || json.startsWith("null")) {
            return EvolveResult.fail(-1, json)
        }

        // 鸿元端返回的是 `core/memory.EvolveResult`(errors_analyzed / decayed /
        // promoted / total_changed 等),与 Muse `EvolveResult` 字段不完全对齐。
        // 这里用 JSON 解析填充 Muse 端 entry 字段(从 getById 取最新 + reason)。
        return try {
            val parsed = v45Json.parseToJsonElement(json)
            val obj = parsed as? kotlinx.serialization.json.JsonObject
                ?: return EvolveResult.fail(-1, "鸿元返回非 JSON object: $json")
            val totalChanged = (obj["total_changed"] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull ?: 0
            val promoted = (obj["promoted"] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull ?: 0
            val decayed = (obj["decayed"] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull ?: 0
            val current = getById(entryId)
            EvolveResult(
                entry = current,
                success = true,
                errorCode = null,
                errorMessage = "evolved: total_changed=$totalChanged promoted=$promoted decayed=$decayed",
            )
        } catch (e: Exception) {
            EvolveResult.fail(-1, "解析失败: ${e.message?.take(80)} | $json")
        }
    }

    // ============================================================
    // v45.29 Sprint 26.5: GAP-12/13/14 新方法实装
    // ============================================================

    override suspend fun reverseChainGet(request: ReverseChainRequest): ReverseChainResult {
        val inputJson = v45Json.encodeToString(
            ReverseChainRequestJson.serializer(),
            ReverseChainRequestJson(
                start_id = request.startId,
                max_depth = if (request.maxDepth <= 0) 3 else request.maxDepth,
                link_types = request.linkTypes ?: emptyList(),
            ),
        )

        val ptr = native.HongyuanSDK_MemoryReverseChainGet(
            handle = handle,
            inputJSON = inputJson,
        ) ?: return ReverseChainResult.fail(-1, "鸿元 C-ABI 返回 null")

        val json = readCString(ptr) ?: return ReverseChainResult.fail(-1, "鸿元 C-ABI cstring null")

        if (json.startsWith("error:")) return ReverseChainResult.fail(-1, json)

        return try {
            val r = v45Json.decodeFromString(ReverseChainResponseJson.serializer(), json)
            ReverseChainResult(
                startId = r.start_id,
                maxDepth = r.max_depth,
                nodes = r.nodes.map {
                    ReverseChainNode(
                        entryId = it.entry_id,
                        depth = it.depth,
                        linkType = it.link_type,
                        viaLink = it.via_link,
                    )
                },
                cycle = r.cycle,
                scannedCount = r.stats.scanned,
                poisonedSkipped = r.stats.poisoned_skipped,
            )
        } catch (e: Exception) {
            ReverseChainResult.fail(-1, "解析失败: ${e.message?.take(80)} | $json")
        }
    }

    override suspend fun adaptiveRank(request: AdaptiveRankRequest): AdaptiveRankResult {
        val inputJson = v45Json.encodeToString(
            AdaptiveRankRequestJson.serializer(),
            AdaptiveRankRequestJson(
                entries = request.entries.map { e ->
                    AdaptiveRankEntryInputJson(
                        id = e.id,
                        created_at_ms = e.createdAtMs,
                        access_count = e.accessCount,
                        importance_score = e.importanceScore,
                        trust_status = e.trustStatus,
                    )
                },
                now_unix_ms = request.nowUnixMs,
                top_k = request.topK,
                weights = request.weights?.let { w ->
                    AdaptiveRankWeightsJson(recency = w.recency, frequency = w.frequency, importance = w.importance)
                },
            ),
        )

        val ptr = native.HongyuanSDK_MemoryAdaptiveRank(
            handle = handle,
            inputJSON = inputJson,
        ) ?: return AdaptiveRankResult.fail(-1, "鸿元 C-ABI 返回 null")

        val json = readCString(ptr) ?: return AdaptiveRankResult.fail(-1, "鸿元 C-ABI cstring null")

        if (json.startsWith("error:")) return AdaptiveRankResult.fail(-1, json)

        return try {
            val r = v45Json.decodeFromString(AdaptiveRankResponseJson.serializer(), json)
            AdaptiveRankResult(
                results = r.results.map { AdaptiveRankResultItem(it.entry_id, it.score, it.rank) },
                applied = r.stats.applied,
                poisonedSkipped = r.stats.poisoned_skipped,
                weightsNormalized = r.stats.weights_normalized,
            )
        } catch (e: Exception) {
            AdaptiveRankResult.fail(-1, "解析失败: ${e.message?.take(80)} | $json")
        }
    }

    override suspend fun configurePredicateCache(config: PredicateCacheConfig): PredicateCacheStats {
        val configJson = v45Json.encodeToString(
            PredicateCacheConfigJson.serializer(),
            PredicateCacheConfigJson(capacity = config.capacity, ttl_seconds = config.ttlSeconds),
        )

        val ptr = native.HongyuanSDK_PredicateCacheConfigure(
            handle = handle,
            configJSON = configJson,
        ) ?: return PredicateCacheStats.fail(-1, "鸿元 C-ABI 返回 null")

        val json = readCString(ptr) ?: return PredicateCacheStats.fail(-1, "鸿元 C-ABI cstring null")

        if (json.startsWith("error:") || json.startsWith("validation")) {
            return PredicateCacheStats.fail(-1, json)
        }

        return parsePredicateCacheStats(json)
            ?: PredicateCacheStats.fail(-1, "解析失败: $json")
    }

    override suspend fun getPredicateCacheStats(): PredicateCacheStats {
        val ptr = native.HongyuanSDK_PredicateCacheStats(handle = handle)
            ?: return PredicateCacheStats.fail(-1, "鸿元 C-ABI 返回 null")

        val json = readCString(ptr) ?: return PredicateCacheStats.fail(-1, "鸿元 C-ABI cstring null")

        if (json.startsWith("error:")) return PredicateCacheStats.fail(-1, json)

        return parsePredicateCacheStats(json)
            ?: PredicateCacheStats.fail(-1, "解析失败: $json")
    }

    private fun parsePredicateCacheStats(json: String): PredicateCacheStats? {
        return try {
            val r = v45Json.decodeFromString(PredicateCacheStatsJson.serializer(), json)
            PredicateCacheStats(
                capacity = r.capacity,
                size = r.size,
                hits = r.hits,
                misses = r.misses,
                evictions = r.evictions,
                expirations = r.expirations,
                hitRate = r.hit_rate,
            )
        } catch (e: Exception) {
            null
        }
    }

    override suspend fun delete(entryId: String): DeleteResult {
        // 短期 Muse 端 fallback:标 importance=0 + storeEntry(让鸿元 GC 清理)
        val current = getById(entryId) ?: return DeleteResult.fail(-1, "entry not found")
        val marked = current.copy(importance = 0f, decay = 1f)
        val storeRc = storeEntry(marked)
        return if (storeRc.success) DeleteResult.ok(1)
        else DeleteResult.fail(storeRc.errorCode ?: -1, storeRc.errorMessage ?: "mark-as-deleted failed")
    }

    override suspend fun getStats(): MemoryStats {
        // 短期 Muse 端返回空 stats;长期:鸿元 v45.29 实装 `HongyuanSDK_MemoryGetStats` 后补
        return MemoryStats(totalEntries = 0)
    }

    /**
     * 解析 Muse MemoryEntry.provenanceJson 字符串 → metadata map
     *
     * provenanceJson 格式:`{"source":"...","actor":"...","action":"..."}` 等。
     * 解析失败 → 空 map(schema validator 不强制要求 provenance)。
     */
    private fun parseProvenanceMetadata(provenanceJson: String?): Map<String, String> {
        if (provenanceJson.isNullOrBlank()) return emptyMap()
        return try {
            // 用 kotlinx.serialization 通用 JsonElement 解析
            val element = v45Json.parseToJsonElement(provenanceJson)
            if (element !is kotlinx.serialization.json.JsonObject) return emptyMap()
            val result = mutableMapOf<String, String>()
            element.entries.forEach { (k, v) ->
                val vStr = (v as? JsonPrimitive)?.contentOrNull
                if (vStr != null) result[k] = vStr
            }
            result
        } catch (e: Exception) {
            emptyMap()
        }
    }

    /**
     * epoch milliseconds → ISO 8601 字符串(GAP-7 schema 用)
     */
    private fun epochMsToIso8601(epochMs: Long): String {
        return try {
            val instant = java.time.Instant.ofEpochMilli(epochMs)
            java.time.OffsetDateTime.ofInstant(instant, java.time.ZoneOffset.UTC)
                .format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        } catch (e: Exception) {
            ""
        }
    }

    /**
     * 读取 cstring 并执行内存契约(同 HongyuanSDK.readCString)
     *
     * 单独的 readCString,因本类无 HongyuanSDK 实例引用,直接调 native 函数
     */
    private fun readCString(p: Pointer?): String? {
        if (p == null) return null
        val s = p.getString(0, "UTF-8")
        if (native.HongyuanSDK_CStringIsOwned(p) != 0) native.HongyuanSDK_FreeCString(p)
        return s
    }
}
