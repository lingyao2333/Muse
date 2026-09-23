// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ModelSettingsScreen — Sprint 41 模型设置页
//
// 3 个分组:
//   1. 本地模型 — 列表(选中/激活/删除) + SAF 导入
//   2. 云模型   — BYO BaseURL + 模型名 + API key(password,Keystore 加密保存)
//   3. 隐私说明 — 数据流向 + PRIVATE 铁律 + Keystore 加密说明

package com.muse.feature.settings.model

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
            item { LocalModelsSection(state, viewModel) { pickFile.launch(arrayOf("*/*")) } }
            item { CloudSection(state, viewModel) }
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
    MuseSettingCard(title = "本地模型 (${state.models.size})", titleColor = MaterialTheme.colorScheme.primary) {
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
private fun CloudSection(state: ModelSettingsUiState, viewModel: ModelSettingsViewModel) {
    var baseUrl by remember(state.byo.baseUrl) { mutableStateOf(state.byo.baseUrl) }
    var modelName by remember(state.byo.modelName) { mutableStateOf(state.byo.modelName) }
    var apiKey by remember(state.apiKeyConfigured) { mutableStateOf("") }
    MuseSettingCard(title = "云模型", titleColor = MaterialTheme.colorScheme.secondary) {
        OutlinedTextField(
            value = baseUrl, onValueChange = { baseUrl = it },
            label = { Text("Base URL") }, singleLine = true,
            placeholder = { Text("https://api.openai.com 或 http://localhost:11434") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        )
        OutlinedTextField(
            value = modelName, onValueChange = { modelName = it },
            label = { Text("模型名") }, singleLine = true,
            placeholder = { Text("gpt-4o-mini / deepseek-chat / qwen2.5 …") },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        )
        OutlinedTextField(
            value = apiKey, onValueChange = { apiKey = it },
            label = { Text("API Key") }, singleLine = true,
            placeholder = { Text(if (state.apiKeyConfigured) "已保存(留空不修改)" else "sk-…") },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = { viewModel.saveByoConfig(baseUrl, modelName, apiKey) }) {
                Text("保存")
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "协议:OpenAI 兼容 /v1/chat/completions。适配 OpenAI / DeepSeek / 月之暗面 / Ollama / vLLM / LM Studio 等。" +
                  "Muse 不持有你的 key,key 通过 Android Keystore(AES-256-GCM)加密后仅存本机。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun PrivacyHint() {
    MuseSettingCard(title = "模型隐私说明", titleColor = MaterialTheme.colorScheme.error) {
        Text(
            text = "• 本地模型文件仅存本机 filesDir/models/,不外传\n" +
                  "• 云模型:请求通过 HTTPS 发到用户配置的 BaseURL;Muse 不经过任何中转\n" +
                  "• API key 通过 Android Keystore(AES-256-GCM)加密,卸载重装 = 永久丢失(需重配)\n" +
                  "• PRIVATE 人格永远只走本地模型,云模型配置不影响\n" +
                  "• 当前状态:模型配置已实装,但云端调用要等 Sprint 42(GAP-1)接入鸿元 dispatcher 后才会被自动触发",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(8.dp),
        )
    }
}
