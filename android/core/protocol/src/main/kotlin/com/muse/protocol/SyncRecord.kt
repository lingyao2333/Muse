// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SyncRecord 模型 — M4 端到端密文同步
// 详细规范见 ../MuseCloud/docs/INTEGRATION_MUSE.md §5 + .harness/docs/persona-protocol.md §2.5

package com.muse.protocol

import kotlinx.serialization.Serializable

/**
 * 同步记录(M4 协议层)
 *
 * 服务端零知识:服务端只见密文,不解密、不索引、不分析。
 * payload 字段由客户端用 X25519 envelope 加密后上传。
 */
@Serializable
data class SyncRecord(
    /** Collection 名(如 "personas.WORK.notes") */
    val collection: String,
    /** Collection 内唯一键 */
    val key: String,
    /** CIPHERTEXT — 服务端零知识,客户端上传前必须用 envelope 加密 */
    val payload: ByteArray,
    /** versionVector 单调递增 */
    val version: Long,
    /** 墓碑(true 时为删除标记,后续不可复活) */
    val deleted: Boolean = false,
    /** 客户端写入时间(UTC,epoch millis) */
    val createdAt: Long,
    /** 上传设备 UUID(可选,服务端用于审计) */
    val deviceId: String? = null,
) {
    init {
        require(version >= 1) { "version 必须 >= 1" }
        require(collection.isNotBlank()) { "collection 不能为空" }
        require(key.isNotBlank()) { "key 不能为空" }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SyncRecord) return false
        return collection == other.collection && key == other.key
    }

    override fun hashCode(): Int = 31 * collection.hashCode() + key.hashCode()
}

/**
 * 同步推送请求
 */
@Serializable
data class SyncPushRequest(
    /** 客户端设备 UUID */
    val deviceId: String,
    /** 待推送的记录列表 */
    val records: List<SyncRecord>,
)

/**
 * 同步推送响应
 */
@Serializable
data class SyncPushResponse(
    /** 已接受的记录键列表 */
    val accepted: List<String> = emptyList(),
    /** 被拒绝的记录详情 */
    val rejected: List<SyncRejectedRecord> = emptyList(),
)

/**
 * 同步拒绝原因
 */
@Serializable
data class SyncRejectedRecord(
    /** 拒绝的记录键 */
    val key: String,
    /** 原因码:version_too_old / invalid_payload / quota_exceeded / etc */
    val reason: String,
)

/**
 * 同步拉取请求
 */
@Serializable
data class SyncPullRequest(
    /** 客户端设备 UUID */
    val deviceId: String,
    /** 各 collection 的起始 versionVector(增量拉取) */
    val sinceVersionVectors: Map<String, Long> = emptyMap(),
    /** 返回条数限制 */
    val limit: Int = 100,
)

/**
 * 同步拉取响应
 */
@Serializable
data class SyncPullResponse(
    /** 拉取到的记录列表 */
    val records: List<SyncRecord> = emptyList(),
    /** 服务端当前各 collection 的 versionVector(用于下次增量) */
    val nextVersionVectors: Map<String, Long> = emptyMap(),
    /** 是否还有更多(分页) */
    val hasMore: Boolean = false,
)
