// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ModelSettingsScreen — Sprint 42 简化:仅本地模型管理 + 隐私说明
//
// 撤销 BYO 化的 UI 字段:
//   - Base URL 输入框 ✗
//   - 模型名输入框 ✗
//   - API Key 输入框 + PasswordVisualTransformation ✗
//   - 保存按钮 ✗
//
// Muse 用户无感知云端 LLM 使用(Sprint 42 新设计):
//   - 登录 Muse → access_token 由 AuthSession 管理
//   - 云端 LLM 路由在 MuseRemoteProvider 透明调用 MuseCloud /api/v1/chat/completions
//   - 用户**不填**任何 BYO 配置
//
// 隐私铁律:
//   - 本地模型文件仅存本机 filesDir/models/,不外传
//   - PRIVATE 人格永远只走本地(PrivacyHint 明示)
//   - 云模型请求通过 HTTPS 发到 MuseCloud,token Bearer 不泄明文
//   - 当前 MuseCloud 服务端没实现 /api/v1/chat/completions,所以云 tier 现在 404,
//     本地 dispatcher 正常降级;MuseCloud 端补 chat endpoint 后自动生效

package com.muse.feature.settings.model

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.muse.designsystem.MuseSettingCard
import com.muse.designsystem.MuseSettingRow

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ModelSettingsScreen(
    onNavigateBack: () -> Unit = {},
    viewModel: ModelSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    LaunchedEffect(state.toast) {
        state.toast?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            viewModel.consumeToast()
        }
    }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.importFromUri(context, it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("AI 模型", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    androidx.compose.material3.TextButton(onClick = onNavigateBack) { Text("返回") }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SectionHeader("本地模型", "端侧推理 · 数据不出设备 · 离线可用")
            }
            item { LocalModelsSection(state, viewModel) { pickFile.launch(arrayOf("*/*")) } }
            item {
                SectionHeader("云端模型", "MuseCloud 透明代理 · 登录即用,无需配置")
            }
            item {
                val cloudEnabled by viewModel.cloudEnabled.collectAsState()
                CloudModelsSection(
                    cloudEnabled = cloudEnabled,
                    setCloudEnabled = viewModel::setCloudEnabled,
                )
            }
            item { PrivacyHint() }
        }
    }
}

@Composable
private fun LocalModelsSection(
    state: ModelSettingsUiState,
    viewModel: ModelSettingsViewModel,
    onImportClick: () -> Unit,
) {
    MuseSettingCard(title = "本地模型 (${state.models.size} 个)", titleColor = MaterialTheme.colorScheme.primary) {
        if (state.models.isEmpty()) {
            MuseSettingRow(
                label = "models/ 目录为空",
                value = "请选择 GGUF 文件导入",
                valueColor = MaterialTheme.colorScheme.error,
            )
        } else {
            state.models.forEachIndexed { idx, m ->
                MuseSettingRow(
                    label = (if (m.isSelected) "✓ " else "  ") + m.name,
                    value = "${m.sizeBytes / 1_000_000} MB",
                    valueColor = if (m.isSelected) MaterialTheme.colorScheme.primary
                                 else MaterialTheme.colorScheme.outline,
                    showDivider = idx < state.models.size - 1,
                    trailing = {
                        Row {
                            if (!m.isSelected) {
                                androidx.compose.material3.TextButton(onClick = { viewModel.selectModel(m.name) }) {
                                    Text("激活")
                                }
                            }
                            androidx.compose.material3.TextButton(onClick = { viewModel.deleteModel(m.name) }) {
                                Text("删除", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            OutlinedButton(onClick = onImportClick) { Text("选择文件…") }
        }
    }
}

@Composable
private fun SectionHeader(title: String, subtitle: String) {
    Column(modifier = Modifier.padding(horizontal = 8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Sprint 52:云端模型独立区块 —— 与本地模型明确区分。
 * 当前状态如实展示:MuseCloud /api/v1/chat/completions 未上线(404),
 * dispatcher 自动降级本地;端点上线后登录用户零配置可用。
 */
@Composable
private fun CloudModelsSection(
    cloudEnabled: Boolean,
    setCloudEnabled: (Boolean) -> Unit,
) {
    MuseSettingCard(title = "云端模型 (MuseCloud)", titleColor = MaterialTheme.colorScheme.secondary) {
        MuseSettingRow(
            label = "允许云端参与调度",
            value = if (cloudEnabled) "已开启(端侧优先,云端兜底)" else "已关闭(纯端侧)",
            valueColor = if (cloudEnabled) MaterialTheme.colorScheme.primary
                         else MaterialTheme.colorScheme.onSurfaceVariant,
            showDivider = true,
            trailing = {
                Switch(checked = cloudEnabled, onCheckedChange = { setCloudEnabled(it) })
            },
        )
        MuseSettingRow(
            label = "云端状态",
            value = "暂未开放(端点 404)",
            valueColor = MaterialTheme.colorScheme.error,
        )
        MuseSettingRow(
            label = "端点",
            value = "/api/v1/chat/completions",
            showDivider = true,
        )
        MuseSettingRow(
            label = "认证",
            value = "Muse 登录 token 自动携带",
            showDivider = true,
        )
        MuseSettingRow(
            label = "降级策略",
            value = "云端不可用自动回落本地",
            showDivider = false,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "MuseCloud 端点上线后,登录用户零配置即可使用云端大模型;PRIVATE 人格不受影响,永远只走本地。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
    }
}

@Composable
private fun PrivacyHint() {
    MuseSettingCard(title = "模型隐私说明", titleColor = MaterialTheme.colorScheme.error) {
        Text(
            text = "• 本地模型文件仅存本机 filesDir/models/,不外传\n" +
                  "• 云端 LLM:登录 Muse 后,Muse 透明调用 MuseCloud,MuseCloud 持有第三方 API key\n" +
                  "  (Muse 用户无需手动配置 OpenAI/DeepSeek/Claude 等 key,登录即用)\n" +
                  "• PRIVATE 人格永远只走本地模型,云模型配置不影响\n" +
                  "• 端侧三模型架构:cache(本地查询,零延迟)→ 本地模型(端侧推理)→ MuseCloud LLM(透明代理)\n" +
                  "  dispatcher 按请求复杂度自动路由,用户无感",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(8.dp),
        )
    }
}