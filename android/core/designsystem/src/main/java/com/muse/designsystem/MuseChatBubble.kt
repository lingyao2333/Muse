// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseChatBubble — 用户 / AI 消息气泡
// 用户:右对齐,紫渐变填充
// AI:左对齐,灰背景,带 R5 法规水印 + 推理来源标签

package com.muse.designsystem

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Chat 消息气泡。
 *
 * @param text 消息文本
 * @param isUser true=用户(右,紫渐变)/ false=AI(左,灰背景+水印)
 * @param source 推理来源("本地推理" / "鸿元 cache" 等),仅 AI 气泡显示
 * @param isStreaming 是否正在流式输出(显示三点动画)
 * @param attachmentPath 附件落盘后的绝对路径(Sprint 61)。非空且文件存在时,
 *        用户气泡在文字上方渲染真实缩略图,取代旧的 "[图片]" 文字占位。
 */
@Composable
fun MuseChatBubble(
    text: String,
    isUser: Boolean,
    source: String? = null,
    isStreaming: Boolean = false,
    attachmentPath: String? = null,
    modifier: Modifier = Modifier,
) {
    val showThumbnail = isUser &&
        attachmentPath != null &&
        File(attachmentPath).isFile
    if (isUser) {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            val gradient = Brush.linearGradient(
                listOf(
                    MaterialTheme.colorScheme.primary,
                    MaterialTheme.colorScheme.tertiary,
                ),
            )
            Box(
                modifier = Modifier
                    .widthIn(max = 280.dp)
                    .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 4.dp, bottomStart = 18.dp))
                    .background(gradient)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .then(Modifier.neonGlow(MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), cornerRadius = 18.dp, blurRadius = 12.dp)),
            ) {
                // 必须用 Column 而不是直接往 Box 里塞两兄弟:
                // Box 会把缩略图和文字叠在同一位置
                // (实测 a11y 里 Text 的 bounds 与 Image 完全重合,文字被图片藏掉)
                Column {
                    if (showThumbnail) {
                        AttachmentThumbnail(
                            path = attachmentPath!!,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(170.dp)
                                .padding(bottom = 6.dp),
                        )
                    }
                    Text(
                        text = text,
                        color = MaterialTheme.colorScheme.onPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    } else {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 320.dp)
                    .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 18.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 18.dp),
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                if (isStreaming) {
                    StreamingDots()
                } else {
                    Text(
                        text = text,
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                // 法规 R5 水印:AI 生成 + 推理来源
                Spacer(Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(10.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "AI 生成",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    if (!source.isNullOrBlank()) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "· $source",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StreamingDots() {
    val transition = rememberInfiniteTransition(label = "dots")
    Row(verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            val delay = i * 200
            val alpha by transition.animateFloat(
                initialValue = 0.3f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1400, delayMillis = delay),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "dot-$i",
            )
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.secondary.copy(alpha = alpha)),
            )
            if (i < 2) Spacer(Modifier.width(4.dp))
        }
    }
}

/**
 * 附件缩略图(Sprint 61,仅用户气泡)
 *
 * 项目没有 Coil / Glide,这里直接 BitmapFactory 手工解码。两点不能省:
 *  1. **二次幂下采样**:1080×1920 原图一个气泡就 8MB,不采样滚动几屏必 OOM
 *  2. **放 Dispatchers.IO**:解码在主线程会掉帧
 *
 * 文件已被系统清理或迁移丢失时退回占位块 —— 缩略图缺失不该让整条消息消失。
 */
@Composable
private fun AttachmentThumbnail(path: String, modifier: Modifier = Modifier) {
    val targetPx = with(LocalDensity.current) { 320.dp.roundToPx() }
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, path, targetPx) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = android.graphics.BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
                android.graphics.BitmapFactory.decodeFile(path, bounds)
                if (bounds.outWidth <= 0) return@runCatching null
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= targetPx && sample < 16) sample *= 2
                android.graphics.BitmapFactory.decodeFile(
                    path,
                    android.graphics.BitmapFactory.Options().apply { inSampleSize = sample },
                )
            }.getOrNull()
        }
    }
    val bmp = bitmap
    if (bmp == null) {
        Box(
            modifier = modifier
                .height(96.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "附件已失效",
                color = MaterialTheme.colorScheme.onPrimary,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    } else {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = "用户发送的图片",
            contentScale = ContentScale.Crop,
            modifier = modifier
                .height(180.dp)
                .clip(RoundedCornerShape(12.dp)),
        )
    }
}
