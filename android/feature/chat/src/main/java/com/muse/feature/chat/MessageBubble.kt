// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MessageBubble — 单条消息气泡(私有 composable)
//
// Phase M redesign:
//   - 顶部 "🤖 由 AI 生成" 水印(法规 R5,生成式内容标识办法 2025.9.1)
//   - 底部 "via 鸿元 {source}" 小角标(local / cache / remote / hybrid)
//
// 法规约束:每条 assistant 消息必须有 AI 生成标识 + 推理来源(否则违规)

package com.muse.feature.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 单条消息气泡
 *
 * @param content 消息正文
 * @param isUser true=用户消息(右对齐 + primaryContainer 色);false=助手消息(左对齐 + secondaryContainer)
 * @param path 推理路径(仅 assistant 消息有)
 * @param tokensUsed token 消耗(仅 assistant)
 * @param source 鸿元 HybridDispatcher source(local / cache / remote / hybrid)
 */
@Composable
internal fun MessageBubble(
    content: String,
    isUser: Boolean,
    path: String? = null,
    tokensUsed: Int? = null,
    source: String? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            color = if (isUser) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.secondaryContainer,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                if (!isUser) {
                    // 法规 R5:AI 生成内容必须显式标识(2025.9.1 标识办法)
                    Text(
                        text = "🤖 由 AI 生成",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    Spacer(Modifier.height(2.dp))
                }
                Text(
                    text = content,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (!isUser && (path != null || tokensUsed != null || source != null)) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = buildString {
                            append("via 鸿元 ")
                            append(source ?: "?")
                            if (path != null) {
                                append(" · $path")
                            }
                            if (tokensUsed != null) {
                                append(" · ${tokensUsed} tokens")
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
        }
    }
}
