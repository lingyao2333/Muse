// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemoryItemEntity — 长期记忆 Room 实体
//
// GAP-7:鸿元 MemoryEntry 25 字段,Muse 当前 9 字段是子集。
// 鸿元 v45.3+ 暴露 MemoryEntry schema 后:
// - 加 8 个鸿元独有字段对齐 v1.1 JSON Schema:
//   entryUuid / decay / trustStatus / riskScore / linksJson / entitiesJson / reviewedBy / reviewNotes
// - provenance 仍存 JSON 字符串(沿用 Muse 9 字段,见 MemoryEntryJson.kt)
// 详见 docs/Hongyuan-CABI-gaps.md §缺口 7(JSON Schema 完整版)。
// Workaround grep 锚点: `GAP-7` 出现于此。

package com.muse.memory.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 记忆条目表
 *
 * 命名空间约束:`memory_key` 必须以 `persona:` 或 `system:` 开头(由 Repository 层校验)
 * 双时态:`transaction_time` 入库时间;`valid_time` 有效期(null=永久)
 * 显著度 `salience` [0, 1]:影响检索排序权重
 *
 * GAP-7 schema 字段(2026-09-11 加):
 *   entryUuid      String? — 鸿元 entry 全局 UUID(Muse Room 主键是 Long)
 *   decay          Float   — 鸿元独有衰减率(0=永不衰减,1=立即衰减)
 *   trustStatus    String  — 反投毒状态(unverified / trusted / tainted)
 *   riskScore      Float?  — 鸿元 guard 评分(0-1)
 *   linksJson      String? — 关联 entry_id 列表(JSON 序列化)
 *   entitiesJson   String? — 命名实体列表(JSON 序列化)
 *   reviewedBy     String? — 审计人/模块
 *   reviewNotes    String? — 审计备注
 */
@Entity(
    tableName = "memory_items",
    indices = [
        // 复合唯一索引:同 persona 下 key 唯一
        Index(
            value = ["persona_id", "memory_key"],
            unique = true,
            name = "idx_memory_persona_key",
        ),
        Index(value = ["persona_id"]),
        Index(value = ["transaction_time"], orders = [Index.Order.DESC]),
        // GAP-7:按 entryUuid 索引,便于鸿元 release 后做 1:1 映射
        Index(value = ["entry_uuid"]),
        // GAP-7:按 trustStatus 索引,便于反投毒条目查询
        Index(value = ["trust_status"]),
    ],
)
data class MemoryItemEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0L,

    @ColumnInfo(name = "persona_id")
    val personaId: String,

    @ColumnInfo(name = "memory_key")
    val memoryKey: String,

    @ColumnInfo(name = "value")
    val value: String,

    @ColumnInfo(name = "salience", defaultValue = "0.5")
    val salience: Float = 0.5f,

    @ColumnInfo(name = "valid_time")
    val validTime: Long? = null,

    @ColumnInfo(name = "transaction_time")
    val transactionTime: Long,

    @ColumnInfo(name = "embedding")
    val embedding: ByteArray? = null,

    @ColumnInfo(name = "provenance")
    val provenance: String? = null,

    // ===== GAP-7:鸿元 MemoryEntry 25 字段对齐(8 个新字段) =====

    /** 鸿元 entry 全局 UUID(可选;Room PK 仍是 Long) */
    @ColumnInfo(name = "entry_uuid")
    val entryUuid: String? = null,

    /** 衰减率 0-1;0=永不衰减,1=立即衰减 */
    @ColumnInfo(name = "decay", defaultValue = "0.0")
    val decay: Float = 0.0f,

    /** 反投毒状态:unverified / trusted / tainted */
    @ColumnInfo(name = "trust_status", defaultValue = "'UNVERIFIED'")
    val trustStatus: String = "UNVERIFIED",

    /** 鸿元 guard 风险评分(0-1) */
    @ColumnInfo(name = "risk_score")
    val riskScore: Float? = null,

    /** 关联 entry_id 列表(JSON 序列化,如 ["uuid1","uuid2"]) */
    @ColumnInfo(name = "links_json")
    val linksJson: String? = null,

    /** 命名实体列表(JSON 序列化,如 [{"name":"alice","type":"PERSON","score":0.9}]) */
    @ColumnInfo(name = "entities_json")
    val entitiesJson: String? = null,

    /** 审计人 / 模块 */
    @ColumnInfo(name = "reviewed_by")
    val reviewedBy: String? = null,

    /** 审计备注 */
    @ColumnInfo(name = "review_notes")
    val reviewNotes: String? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MemoryItemEntity) return false
        return id == other.id
    }

    override fun hashCode(): Int = id.hashCode()
}