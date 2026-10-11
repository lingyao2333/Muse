// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// InferenceRequest — 推理请求

package com.muse.inference

import com.muse.protocol.PersonaType

/**
 * 推理请求(从 ViewModel 传给 Router,Router 转发给对应 Backend)
 *
 * @param personaType 当前人格(影响路径决策;PRIVATE 强制禁云)
 * @param input 用户输入
 * @param sessionId 会话 UUID(可选,null 表示新会话)
 * @param complexity 输入复杂度(null 则由 estimate() 启发式计算)
 * @param requiresTools 是否需要工具调用(影响路径决策)
 * @param requiresMemory 是否需要从记忆库取上下文(影响路径决策)
 * @param isOffline 是否离线(影响路径决策:断网强制 fast_path)
 */
data class InferenceRequest(
    val personaType: PersonaType,
    val input: String,
    val sessionId: String? = null,
    val complexity: Complexity? = null,
    val requiresTools: Boolean = false,
    val requiresMemory: Boolean = true,
    val isOffline: Boolean = false,

    /**
     * 附件信息(采集层,2026-10-10)
     * contentType 对应 ContentType ordinal:TEXT=0 / IMAGE=1 / VOICE=2
     * attachmentUri 为 content:// 或 file:// URI
     */
    val contentType: Int = 0,
    val attachmentUri: String? = null,
)
