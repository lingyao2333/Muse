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

    /**
     * 附件落盘后的本地绝对路径(IMAGE / VOICE 消息才有)
     *
     * 为什么存路径而不是原始 content:// URI:Photo Picker 返回的是一次性
     * content URI,App 重启后可能被回收,聊天历史里的缩略图会变成空白图。
     * 发送时先把媒体复制进 app 私有目录,再把稳定路径存这里。
     *
     * 纯文本消息为 NULL。
     */
    @ColumnInfo(name = "attachment_uri")
    val attachmentUri: String? = null,
)
