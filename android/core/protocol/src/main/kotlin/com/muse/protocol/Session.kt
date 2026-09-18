// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Session 模型 — 对话会话
// 详细规范见 .harness/docs/persona-protocol.md §2.2

package com.muse.protocol

import kotlinx.serialization.Serializable

/**
 * 会话(对话窗口)
 *
 * 每个会话关联到一个人格,会话内的消息共享同一上下文
 */
@Serializable
data class Session(
    /** UUID */
    val id: String,
    /** 关联的 Persona UUID */
    val personaId: String,
    /** 会话标题(用户可编辑,默认取首条用户消息前 20 字) */
    val title: String,
    /** 创建时间(UTC,epoch millis) */
    val createdAt: Long,
    /** 最后一条消息时间(UTC,epoch millis) */
    val lastMessageAt: Long,
    /** 消息计数(冗余字段,便于排序) */
    val messageCount: Int = 0,
    /** 是否归档(true 后不再显示在主列表) */
    val archived: Boolean = false,
)
