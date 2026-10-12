// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Message 模型 — 对话消息
// 详细规范见 .harness/docs/persona-protocol.md §2.3

package com.muse.protocol

import kotlinx.serialization.Serializable

/** 消息角色 */
@Serializable
enum class MessageRole {
    /** 用户输入 */
    USER,

    /** 助手回复 */
    ASSISTANT,

    /** 系统消息(人格切换提示、隐私警告等) */
    SYSTEM,
}

/** 内容类型 */
@Serializable
enum class ContentType {
    /** 纯文本 */
    TEXT,

    /** 图片(M3 启用,Phase C 填实) */
    IMAGE,

    /** 语音(M3 启用,Phase C 填实) */
    VOICE,

    /** 工具调用结果(M2 orchestration_path 启用) */
    TOOL_RESULT,
}

/**
 * 对话消息
 *
 * content 在本地为明文(SQLCipher 整库加密保护),
 * 上传至 muse-cloud 时为密文(字段级 AES-256-GCM + X25519 envelope)
 */
@Serializable
data class Message(
    /** UUID */
    val id: String,
    /** 关联的 Session UUID */
    val sessionId: String,
    /** 消息角色 */
    val role: MessageRole,
    /** 内容(本地明文,上传前加密) */
    val content: String,
    /** 内容类型 */
    val contentType: ContentType = ContentType.TEXT,
    /** 创建时间(UTC,epoch millis) */
    val createdAt: Long,
    /** 推理消耗的 token 数(ASSISTANT 消息才有) */
    val tokensUsed: Int? = null,
    /** 实际走的推理路径(ASSISTANT 消息才有,记录路由决策便于调试) */
    val inferencePath: String? = null,
    /** 实际命中的 provider 类别(ASSISTANT 消息才有:local / cache / remote-hongyuan) */
    val source: String? = null,
    /** 记忆键列表(本条消息触发的记忆写入) */
    val memoryKeys: List<String> = emptyList(),
    /**
     * 附件落盘后的本地绝对路径(IMAGE / VOICE 消息才有,纯文本为 null)
     *
     * 存的是 app 私有目录里的稳定路径,不是 Photo Picker / FileProvider 的
     * 一次性 content:// URI —— 后者重启后可能被回收,历史气泡里的缩略图会变空白。
     * UI 按 contentType 决定是否渲染它。
     */
    val attachmentUri: String? = null,
)
