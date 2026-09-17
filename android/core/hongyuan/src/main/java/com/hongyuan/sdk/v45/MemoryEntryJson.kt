// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemoryEntryJson — MemoryEntry ↔ JSON 序列化(鸿元 C-ABI 桥接)
//
// 鸿元 GAP-2/3 C-ABI 入参/返回值都是 JSON 字符串:
// - 入参 storeEntry:embedding / 重要性 / 溯源 / 命名空间等单独传(不走 JSON)
// - 入参 retrieveByQuery:5 个基本字段直接传
// - 返回 retrieveByQuery:JSON 数组 of {entry_id, namespace, content, score, fromCache}
// - 返回 DualModelDecide:JSON 对象 {strategy, reason, privacyLevel, complexity}
//
// 但 MemoryEntry 25 字段在 Muse 端是 data class,鸿元内部是 struct;
// Muse 端需要 JSON 序列化能力(25 字段 ↔ JSON),用于:
// - evolve 时 updates_json 传完整 updates 字典
// - 调试时 dump 完整 entry
// - 跨设备 sync 时序列化密文 envelope 头
//
// 本文件只负责纯函数(无副作用),便于 desktop JVM 单测。

package com.hongyuan.sdk.v45

import com.muse.protocol.hongyuan.Entity
import com.muse.protocol.hongyuan.MemoryEntry
import com.muse.protocol.hongyuan.TrustStatus
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * JSON 编码器(忽略未知字段,容忍缺失)
 *
 * 与 HongyuanSDK.HongyuanSDK_BundleMetadata JSON parser 保持一致风格
 */
internal val v45Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    encodeDefaults = false  // 减少 C-ABI 入参体积
}

/**
 * v45.29 Sprint 26.5:storeEntry 入参 JSON 序列化专用
 *
 * 鸿元 v1 schema `required` 含 `id/content/type/created_at`,
 * 即使值是默认值也得序列化(否则 `type` 字段缺失 → "missing_field" 错误)。
 * 其它字段(如 embedding=[])空时仍省略 — 减少 C-ABI 入参体积。
 *
 * 注意:`encodeDefaults = true` 会让 `importance_score=0.5` 这种默认值也序列化,
 * 但鸿元 schema_validator 不在意默认值的额外字段。
 */
internal val storeJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    encodeDefaults = true  // 必填字段(type 等)即使默认值也得序列化
}

/**
 * MemoryEntry 的 JSON 镜像(33 字段,GAP-7 schema 完整对齐)
 *
 * v45.29 Sprint 26:从 15 字段扩到 19 字段,加 `match_type` / `score` / `rank` /
 * `mime_type` 4 个 GAP-3 retrieve + GAP-11 多模态字段。
 *
 * 这是 wire format,不是业务 model;业务 model 仍是 com.muse.protocol.hongyuan.MemoryEntry。
 */
@Serializable
internal data class MemoryEntryJson(
    val entry_id: String,
    val namespace: String,
    val content: String,
    val embedding_bytes: List<Byte>? = null,
    val importance: Float = 0.5f,
    val decay: Float = 0.0f,
    val valid_time_ms: Long,
    val transaction_time_ms: Long,
    val provenance: String? = null,
    val trust_status: String = "UNVERIFIED",
    val risk_score: Float? = null,
    val links: List<String> = emptyList(),
    val entities: List<EntityJson> = emptyList(),
    val reviewed_by: String? = null,
    val review_notes: String? = null,
    // v45.29 Sprint 26 新增
    val mime_type: String = "text/plain",
    val match_type: String = "",
    val score: Double = 0.0,
    val rank: Int = 0,
)

@Serializable
internal data class EntityJson(
    val name: String,
    val type: String,
    val score: Float = 1.0f,
)

/**
 * MemoryEntry → JSON 字符串(给鸿元 C-ABI 入参)
 *
 * 仅用于 debug / envelope 序列化,鸿元 v45.3+ C-ABI 入参是单独字段,
 * 不接 JSON(避免重复编解码成本)。
 */
internal fun MemoryEntry.toJson(): String = v45Json.encodeToString(
    MemoryEntryJson(
        entry_id = id,
        namespace = namespace,
        content = content,
        embedding_bytes = embedding?.toList(),
        importance = importance,
        decay = decay,
        valid_time_ms = validTimeMs,
        transaction_time_ms = transactionTimeMs,
        provenance = provenanceJson,
        trust_status = trustStatus.name,
        risk_score = riskScore,
        links = links,
        entities = entities.map { EntityJson(it.name, it.type, it.score) },
        reviewed_by = reviewedBy,
        review_notes = reviewNotes,
        mime_type = mimeType,
        match_type = matchType,
        score = score,
        rank = rank,
    )
)

/**
 * JSON 字符串 → MemoryEntry(鸿元 C-ABI 返回值解析)
 *
 * 鸿元 GAP-3 MemoryRetrieveByQuery 返回 JSON 数组,每条 entry 走此函数解析。
 *
 * @throws IllegalArgumentException JSON 缺关键字段(entry_id / namespace / content)
 */
internal fun jsonToMemoryEntry(json: String): MemoryEntry {
    val j = v45Json.decodeFromString<MemoryEntryJson>(json)
    require(j.entry_id.isNotBlank()) { "entry_id 必须非空" }
    // v45.29 Sprint 26:regex 与鸿元 v1.2 schema 对齐(`^[a-z]+:[A-Za-z]+:.+`)
    require(j.namespace.matches(Regex("^[a-z]+:[A-Za-z]+:.+"))) {
        "namespace 必须匹配 tier:type:scope 格式,实际: ${j.namespace}"
    }
    require(j.valid_time_ms >= 0) { "valid_time_ms 必须非负" }

    return MemoryEntry(
        id = j.entry_id,
        namespace = j.namespace,
        content = j.content,
        embedding = j.embedding_bytes?.toByteArray(),
        importance = j.importance.coerceIn(0f, 1f),
        decay = j.decay.coerceIn(0f, 1f),
        validTimeMs = j.valid_time_ms,
        transactionTimeMs = j.transaction_time_ms,
        provenanceJson = j.provenance,
        trustStatus = runCatching { TrustStatus.valueOf(j.trust_status) }
            .getOrDefault(TrustStatus.UNVERIFIED),
        riskScore = j.risk_score,
        links = j.links,
        entities = j.entities.map { Entity(it.name, it.type, it.score) },
        reviewedBy = j.reviewed_by,
        reviewNotes = j.review_notes,
        mimeType = j.mime_type,
        matchType = j.match_type,
        score = j.score.coerceIn(0.0, 1.0),
        rank = j.rank,
    )
}