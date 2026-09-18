// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseWatermark — 鸿元 AI 生成内容标识组件(法规 R5)
//
// 法规依据:
// - 《人工智能生成合成内容标识办法》(网信办,2025.9.1 施行)
// - 《互联网信息服务深度合成管理规定》第十六至十八条
//
// 每个 AI 生成的回复 / 档案 / 记忆卡片都必须显式带 "由 AI 生成" 水印。
// Muse 把这个做成统一组件,避免各屏漏标。
//
// 迁移记录(2026-09-12):从 app/ui/components/ 迁到 :core:designsystem,
// 所有 Screen 改 import com.muse.designsystem.MuseWatermark / MuseFullPageWatermark

package com.muse.designsystem

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * AI 生成内容水印
 *
 * 三种使用场景:
 * 1. AI 消息气泡顶部("🤖 由 AI 生成")
 * 2. 好友档案页(整页提示)
 * 3. 记忆页/情绪分析页(整页提示)
 *
 * 法规硬要求:**不可隐藏 / 不可关闭 / 不可篡改**
 */
@Composable
fun MuseWatermark(
    modifier: Modifier = Modifier,
    /** 鸿元 source 标签(local / cache / remote / hybrid),null 则不显示 */
    source: String? = null,
    /** 是否显示完整"由 AI 生成"文字(默认 true) */
    showText: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Outlined.AutoAwesome,
            contentDescription = null,
            modifier = Modifier.size(12.dp),
            tint = MaterialTheme.colorScheme.outline,
        )
        Spacer(Modifier.size(4.dp))
        Text(
            text = buildString {
                append("🤖 由 AI 生成")
                if (!showText) return@buildString
                if (source != null) {
                    append(" · via 鸿元 ")
                    append(source)
                }
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline,
        )
    }
}

/**
 * 整页 AI 生成水印(用于好友档案详情 / 记忆详情等)
 */
@Composable
fun MuseFullPageWatermark(
    source: String? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(8.dp),
    ) {
        MuseWatermark(source = source)
    }
}
