// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MessageEntity — 对话消息 Room 实体

package com.muse.memory.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 消息表
 *
 * memory_keys 存 JSON 字符串(由 StringListConverter 处理 List<String> ↔ String)
 * content 明文存储(SQLCipher 整库加密已保护,M3 启动时按字段级 AES-GCM)
 */
@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["session_id"]),
        Index(value = ["created_at"], orders = [Index.Order.DESC]),
    ],
)
data class MessageEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,

    @ColumnInfo(name = "session_id")
    val sessionId: String,

    @ColumnInfo(name = "role")
    val role: String,                // MessageRole.name (USER/ASSISTANT/SYSTEM)

    @ColumnInfo(name = "content")
    val content: String,

    @ColumnInfo(name = "content_type", defaultValue = "TEXT")
    val contentType: String = "TEXT", // ContentType.name

    @ColumnInfo(name = "created_at")
    val createdAt: Long,

    @ColumnInfo(name = "tokens_used")
    val tokensUsed: Int? = null,

    @ColumnInfo(name = "inference_path")
    val inferencePath: String? = null,

    @ColumnInfo(name = "source")
    val source: String? = null,

    @ColumnInfo(name = "memory_keys")
    val memoryKeys: List<String> = emptyList(),
)
