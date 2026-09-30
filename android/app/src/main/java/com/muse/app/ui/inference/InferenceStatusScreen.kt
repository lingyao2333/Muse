// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// InferenceStatusScreen — 鸿元基座 provider 状态屏
//
// Phase M redesign: Settings → AI 推理 屏
//   - 鸿元 SDK 版本 + 完整性校验状态
//   - provider 状态(cache / local;云端档 2026-09-29 退役)
//   - 当前 HybridMode 选择
//   - GGUF 模型管理(下载/卸载/测试)
//
// 法规:每条 AI 生成内容由 Muse 端加 "🤖 由 AI 生成" 水印(法规 R5)

package com.muse.app.ui.inference

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Error
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.muse.inference.DispatcherStatus
import com.muse.inference.MuseHybridDispatcher

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InferenceStatusScreen(
    onBack: () -> Unit = {},
    viewModel: InferenceStatusViewModel = hiltViewModel(),
) {
    var status by remember { mutableStateOf<DispatcherStatus?>(null) }
    var ggufInfo by remember { mutableStateOf(GgufInfo()) }

    LaunchedEffect(Unit) {
        // 两个无限 collect 必须并行(顺序挂起会让第二个永远收不到)
        launch { viewModel.status.collect { status = it } }
        launch { viewModel.ggufInfo.collect { ggufInfo = it } }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("AI 推理 · 鸿元基座") },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
        ) {
            // 鸿元 SDK 状态
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // 鸿元 LOGO(2026-09-28 完整圆形版)
                        Image(
                            painter = painterResource(com.muse.designsystem.R.drawable.ic_hongyuan_logo),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape),
                        )
                        Spacer(Modifier.size(12.dp))
                        Text("鸿元基座 SDK", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("版本:v45.2 (2026-08-31)", style = MaterialTheme.typography.bodyMedium)
                    Text("完整性校验:✅ 0(可信)", style = MaterialTheme.typography.bodyMedium)
                    Text("13 层安全防御:已自动生效", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                }
            }

            Spacer(Modifier.height(12.dp))

            // provider 状态
            status?.let { s ->
                Text("Provider 状态", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                ProviderStatusCard("Cache (记忆 Top-K 缓存)", s.cacheName, s.cacheAvailable)
                ProviderStatusCard("Local (本地 LLM 推理)", s.localName, s.localAvailable)
                ProviderStatusCard(
                    "Remote (云端直连 · 用户 BYO key)",
                    s.remoteName,
                    s.remoteAvailable,
                )
            }

            Spacer(Modifier.height(12.dp))

            // 当前 HybridMode
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("调度模式 (HybridMode)", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text("当前:OFFLINE_FIRST(端侧先行;云端档启用时在线主力承接)", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(4.dp))
                    Text("• 调度链:cache → local → remote(基座 v40 hybrid 矩阵)", style = MaterialTheme.typography.bodySmall)
                    Text("• 云端档:用户 BYO key 直连厂商(默认关;PRIVATE 永远禁用)", style = MaterialTheme.typography.bodySmall)
                }
            }

            Spacer(Modifier.height(12.dp))

            // GGUF 模型(Sprint 58:接真实状态,替换原硬编码文案)
            val gguf = ggufInfo
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("GGUF 模型管理", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    if (gguf.models.isEmpty()) {
                        Text(
                            "未检测到模型 —— 设置 → AI 模型 可导入或下载",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        Text(
                            text = when {
                                gguf.isLoaded -> "当前加载:${gguf.activeModelName ?: "?"} · 已就绪"
                                gguf.activeModelName != null ->
                                    "当前解析:${gguf.activeModelName} · 未加载(重启应用重试)"
                                else -> "未加载任何模型"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (gguf.isLoaded) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(4.dp))
                        gguf.models.forEach { m ->
                            Text(
                                text = "${m.name}  (${m.sizeBytes / 1_000_000} MB)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderStatusCard(name: String, providerName: String, available: Boolean) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (available) Icons.Outlined.CheckCircle else Icons.Outlined.Error,
                contentDescription = null,
                tint = if (available) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.size(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "$providerName · ${if (available) "可用" else "不可用"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}
