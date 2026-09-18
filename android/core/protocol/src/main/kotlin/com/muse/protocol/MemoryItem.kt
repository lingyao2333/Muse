// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemoryItem 模型 — 长期记忆条目
// 详细规范见 .harness/docs/persona-protocol.md §2.4 + SPEC.md §4 双时态

package com.muse.protocol

import kotlinx.serialization.Serializable

/**
 * 记忆条目
 *
 * 灵犀的个人化 90% 由记忆检索贡献(决策文档:方案 F "底座 + 记忆库")。
 * key 命名空间:`persona:{MASTER,WORK,LIFE,PRIVATE}:collection:key`
 *
 * 双时态(valid_time + transaction_time):见 SPEC.md §4
 * 显著度(salience):[0, 1],记忆检索时的排序权重
 */
@Serializable
data class MemoryItem(
    /** 记忆键(带命名空间,如 "personas.MASTER.user.profile.name") */
    val key: String,
    /** 记忆值(明文,本地 SQLCipher 加密保护) */
    val value: String,
    /** 所属人格 UUID */
    val personaId: String,
    /** 显著度 [0, 1],默认 0.5 */
    val salience: Float = 0.5f,
    /** 有效期(epoch millis,null 表示永久) */
    val validTime: Long? = null,
    /** 入库时间(epoch millis,双时态的 transaction_time) */
    val transactionTime: Long,
    /** 向量表示(可选,Phase B 接入基座向量记忆后填实) */
    val embedding: ByteArray? = null,
    /** 来源追踪(JSON 序列化,记录写入渠道/工具/对话 id 等) */
    val provenance: String? = null,
    // ===== GAP-7:鸿元 MemoryEntry 25 字段对齐(8 个新字段,2026-09-11) =====

    /** 鸿元 entry 全局 UUID(可选;Muse Room 主键是 Long,UUID 仅做鸿元侧 1:1 映射) */
    val entryUuid: String? = null,
    /** 衰减率 0-1;0=永不衰减,1=立即衰减(鸿元独有,Muse 默认 0) */
    val decay: Float = 0.0f,
    /** 反投毒状态:UNVERIFIED / TRUSTED / TAINTED(鸿元 guard 模块产出) */
    val trustStatus: String = "UNVERIFIED",
    /** 鸿元 guard 风险评分 0-1(可空) */
    val riskScore: Float? = null,
    /** 关联 entry_id 列表(JSON 序列化) */
    val linksJson: String? = null,
    /** 命名实体列表(JSON 序列化) */
    val entitiesJson: String? = null,
    /** 审计人 / 模块 */
    val reviewedBy: String? = null,
    /** 审计备注 */
    val reviewNotes: String? = null,
) {
    init {
        require(salience in 0.0f..1.0f) {
            "显著度必须在 [0, 1],实际: $salience"
        }
        require(decay in 0.0f..1.0f) {
            "decay 必须在 [0, 1],实际: $decay"
        }
        require(trustStatus in VALID_TRUST_STATUS) {
            "trustStatus 必须为 $VALID_TRUST_STATUS 之一,实际: $trustStatus"
        }
        require(key.startsWith("persona:") || key.startsWith("system:")) {
            "记忆 key 必须以 'persona:' 或 'system:' 开头,实际: $key"
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MemoryItem) return false
        return key == other.key && personaId == other.personaId
    }

    override fun hashCode(): Int = 31 * key.hashCode() + personaId.hashCode()

    companion object {
        /** GAP-7:trustStatus 合法值(对齐鸿元 v1.1 JSON Schema) */
        val VALID_TRUST_STATUS = setOf("UNVERIFIED", "TRUSTED", "TAINTED")
    }
}

/**
 * 记忆查询请求
 */
@Serializable
data class MemoryQuery(
    /** 人格 UUID(必填,作用域隔离) */
    val personaId: String,
    /** 文本查询(用于相似度检索) */
    val text: String? = null,
    /** key 前缀过滤 */
    val keyPrefix: String? = null,
    /** 最小显著度过滤 */
    val minSalience: Float? = null,
    /** 返回条数限制 */
    val limit: Int = 20,
    /** 是否包含向量检索(需要向量库已初始化) */
    val useVectorSearch: Boolean = false,
)
