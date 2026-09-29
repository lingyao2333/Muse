// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ModelSettingsScreen — 仅本地模型管理 + 隐私说明
//
// 撤销 BYO 化的 UI 字段:
//   - Base URL 输入框 ✗
//   - 模型名输入框 ✗
//   - API Key 输入框 + PasswordVisualTransformation ✗
//   - 保存按钮 ✗
//
// 2026-09-29 决策:云端推理档退役,MuseCloud 不再绑定/转发 LLM。
// Sprint 53 的"云端模型"分区 + "允许云端参与调度"开关一并拆除,
// 推理全走端侧(应用内不存在推理 HTTP 通道,隐私叙事更纯)。
//
// 隐私铁律:
//   - 本地模型文件仅存本机 filesDir/models/,不外传
//   - PRIVATE 人格永远只走本地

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

@Composable
private fun PrivacyHint() {
    MuseSettingCard(title = "模型隐私说明", titleColor = MaterialTheme.colorScheme.error) {
        Text(
            text = "• 本地模型文件仅存本机 filesDir/models/,不外传\n" +
                  "• 推理全走端侧:应用内不存在推理 HTTP 通道,对话内容不出设备\n" +
                  "• PRIVATE 人格永远只走本地模型\n" +
                  "• 端侧两层架构:cache(本地查询,零延迟)→ 本地模型(端侧推理)\n" +
                  "  dispatcher 按请求自动路由,用户无感",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(8.dp),
        )
    }
}