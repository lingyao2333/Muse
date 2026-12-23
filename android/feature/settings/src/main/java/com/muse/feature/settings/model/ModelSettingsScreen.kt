// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ModelSettingsScreen — 本地模型管理 + 云端直连 BYO + 隐私说明
//
// 2026-09-29 云端档以"基座直连 BYO"语义回归(取代已删除的 MuseCloud 转发):
//   - 用户自填厂商 API key(Keystore AES-256-GCM 加密,仅存本机)
//   - 模型名必须经"测试连接"确认后才允许启用
//   - 推理流量设备直连厂商,不经任何中间转发方
//   - 启用默认关闭(opt-in);PRIVATE 人格永远禁用(FastPathBackend OFFLINE 铁律)
//
// 隐私铁律:
//   - 本地模型文件仅存本机 filesDir/models/,不外传
//   - api key 不回显、不打印、不进日志

package com.muse.feature.settings.model

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.muse.designsystem.MuseSettingCard
import com.muse.local.LocalModelManager
import com.muse.designsystem.MuseSettingRow

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ModelSettingsScreen(
    onNavigateBack: () -> Unit = {},
    viewModel: ModelSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val byo by viewModel.byoForm.collectAsState()
    val context = LocalContext.current

    LaunchedEffect(state.toast) {
        state.toast?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            viewModel.consumeToast()
        }
    }

    // 进页面时探测语音包是否已安装(决定按钮显示"下载语音包"还是"已安装")
    LaunchedEffect(Unit) { viewModel.refreshAsrPackState() }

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
            item { DownloadSection(viewModel) }
            item { AsrPackSection(viewModel) }
            item {
                SectionHeader("云端模型(直连 BYO)", "设备直连厂商 · key 仅存本机 · 默认关闭")
            }
            item { CloudByoSection(byo, viewModel) }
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
        // Sprint 58:当前已加载模型(与"选中"区分 —— 选中 ≠ 已加载)
        MuseSettingRow(
            label = "当前加载",
            value = when {
                state.localLoaded -> "${state.activeModelName ?: "?"} · 已就绪"
                state.activeModelName != null -> "${state.activeModelName} · 未就绪(重启应用重试)"
                else -> "无可用模型(导入或下载下方推荐)"
            },
            valueColor = if (state.localLoaded) MaterialTheme.colorScheme.primary
                         else MaterialTheme.colorScheme.error,
            showDivider = true,
        )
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

// ── 云端直连 BYO 区 ──────────────────────────────────────────────────

/** 厂商预设:显示名 → vendor id + 模型名提示 + 是否需要 key/端点 */
private val BYO_VENDORS = listOf(
    Triple("OpenAI 兼容", "openai-compat", "模型名必填(如 gpt-4o-mini);端点必填"),
    Triple("DeepSeek", "deepseek", "deepseek-chat / deepseek-reasoner"),
    Triple("Anthropic", "anthropic", "模型名必填(如 claude-sonnet)"),
    Triple("Ollama", "ollama", "免 key;端点必填(如 http://192.168.1.5:11434)"),
)

@Composable
private fun CloudByoSection(form: ByoCloudForm, viewModel: ModelSettingsViewModel) {
    MuseSettingCard(title = "云端直连(BYO)", titleColor = MaterialTheme.colorScheme.secondary) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
        ) {
            // 厂商选择
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                BYO_VENDORS.forEach { (label, vendor, _) ->
                    FilterChip(
                        selected = form.vendor == vendor,
                        onClick = {
                            viewModel.updateByo {
                                it.copy(
                                    vendor = vendor,
                                    testPassed = false,
                                    modelOptions = emptyList(),
                                    modelFetchMessage = null,
                                )
                            }
                        },
                        label = { Text(label) },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))

            OutlinedTextField(
                value = form.model,
                onValueChange = { viewModel.updateByo { f -> f.copy(model = it, testPassed = false) } },
                label = { Text("模型名(可手动输入,或获取模型列表选择)") },
                supportingText = {
                    BYO_VENDORS.firstOrNull { it.second == form.vendor }?.third?.let { Text(it) }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (form.vendor == "openai-compat" || form.vendor == "ollama") {
                OutlinedTextField(
                    value = form.address,
                    onValueChange = { viewModel.updateByo { f -> f.copy(address = it, testPassed = false) } },
                    label = { Text("端点 URL(必填)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (form.vendor != "ollama" && form.vendor.isNotBlank()) {
                OutlinedTextField(
                    value = form.apiKeyInput,
                    onValueChange = { viewModel.updateByo { f -> f.copy(apiKeyInput = it, testPassed = false) } },
                    label = { Text(if (form.hasKey) "API Key(已保存,留空不修改)" else "API Key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // 对齐 Ghost Job:获取模型列表(GET {baseURL}/models)
            if (form.vendor == "openai-compat" || form.vendor == "deepseek" || form.vendor == "ollama") {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    OutlinedButton(
                        onClick = { viewModel.fetchByoModels() },
                        enabled = !form.fetchingModels,
                    ) { Text(if (form.fetchingModels) "获取中…" else "获取模型列表") }
                    if (form.modelOptions.isNotEmpty()) {
                        var expanded by remember { mutableStateOf(false) }
                        Box {
                            OutlinedButton(onClick = { expanded = true }) {
                                Text("选择模型(${form.modelOptions.size})")
                            }
                            DropdownMenu(
                                expanded = expanded,
                                onDismissRequest = { expanded = false },
                            ) {
                                form.modelOptions.forEach { id ->
                                    DropdownMenuItem(
                                        text = { Text(id) },
                                        onClick = {
                                            viewModel.updateByo { f ->
                                                f.copy(model = id, testPassed = false)
                                            }
                                            expanded = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                form.modelFetchMessage?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (it.startsWith("✓")) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                OutlinedButton(onClick = { viewModel.saveByoConfig() }) { Text("保存") }
                OutlinedButton(
                    onClick = { viewModel.testByoConnection() },
                    enabled = !form.testing,
                ) { Text(if (form.testing) "测试中…" else "测试连接") }
                if (form.hasKey) {
                    OutlinedButton(onClick = { viewModel.clearApiKey() }) {
                        Text("清除 Key", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            form.testMessage?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (form.testPassed) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }

            MuseSettingRow(
                label = "启用云端档",
                value = if (form.enabled) "已启用(端侧先行,云端承接复杂任务)"
                        else "已关闭(纯端侧)",
                valueColor = if (form.enabled) MaterialTheme.colorScheme.primary
                             else MaterialTheme.colorScheme.onSurfaceVariant,
                showDivider = false,
                trailing = {
                    Switch(checked = form.enabled, onCheckedChange = { viewModel.toggleByoEnabled(it) })
                },
            )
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
                  "• 云端档(可选):用户自填厂商 API key,AES-256-GCM(Keystore)加密仅存本机,\n" +
                  "  推理流量设备直连厂商,不经任何中间方;默认关闭,需显式启用\n" +
                  "• PRIVATE 人格永远只走本地模型,云端档配置不影响\n" +
                  "• 三层架构:cache(本地查询,零延迟)→ 本地模型(端侧推理)→ 云端大模型(BYO 直连)\n" +
                  "  dispatcher 按请求自动路由,用户无感",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(8.dp),
        )
    }
}

// ── Sprint 58:应用内下载 GGUF ────────────────────────────────────────

@Composable
private fun DownloadSection(viewModel: ModelSettingsViewModel) {
    val download by viewModel.downloadState.collectAsState()
    var url by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }

    MuseSettingCard(title = "下载推荐模型", titleColor = MaterialTheme.colorScheme.secondary) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                viewModel.presets.forEach { preset ->
                    FilterChip(
                        selected = url == preset.url,
                        onClick = { url = preset.url },
                        label = { Text(preset.label) },
                    )
                }
            }
            presetNote(url, viewModel)?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 2.dp),
                )
            }
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("模型 GGUF 直链 URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                OutlinedButton(
                    onClick = { viewModel.startDownload(url) },
                    enabled = download !is LocalModelManager.DownloadState.Running,
                ) { Text(if (download is LocalModelManager.DownloadState.Running) "下载中…" else "下载") }
                if (download is LocalModelManager.DownloadState.Running) {
                    OutlinedButton(onClick = { viewModel.cancelDownload() }) {
                        Text("取消", color = MaterialTheme.colorScheme.error)
                    }
                }
                when (val d = download) {
                    is LocalModelManager.DownloadState.Running -> Text(
                        text = "${(d.progress * 100).toInt()}%  ${d.downloadedBytes / 1_000_000}MB" +
                            (if (d.totalBytes > 0) " / ${d.totalBytes / 1_000_000}MB" else ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    is LocalModelManager.DownloadState.Failed -> Text(
                        text = "✗ ${d.message}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    is LocalModelManager.DownloadState.Done -> Text(
                        text = "✓ ${d.fileName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    LocalModelManager.DownloadState.Idle -> {}
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "下载完成自动激活;重启应用后生效。也可用上方「选择文件」从本机导入。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun presetNote(url: String, viewModel: ModelSettingsViewModel): String? =
    viewModel.presets.firstOrNull { it.url == url }?.note

// ── 语音包(ASR)按需下载 ──────────────────────────────────────────────

/**
 * 语音包下载卡。
 *
 * 语音模型与聊天模型是两条独立的通路:聊天模型常驻(约 508 MiB),语音包
 * **按需下载 + 单槽换入**(发语音时才换进来,转写完换回)。
 *
 * 走独立通路而不是复用上面的通用 URL 下载,是因为语音包的本地文件名与上游
 * 文件名不同(上游 `Qwen3-ASR-0.6B-Q8_0.gguf` / `mmproj-Qwen3-ASR-0.6B-Q8_0.gguf`,
 * 本地 `qwen3-asr-06b-q8.gguf` / `qwen3-asr-06b-mmproj.gguf`),通用下载按 URL
 * 末段命名,下完了也判定"未安装"。
 */
@Composable
private fun AsrPackSection(viewModel: ModelSettingsViewModel) {
    val download by viewModel.downloadState.collectAsState()
    val installed by viewModel.asrPackInstalled.collectAsState()
    val pack = com.muse.local.AsrModelCatalog.DEFAULT
    val running = download is LocalModelManager.DownloadState.Running

    MuseSettingCard(title = "语音包(语音识别)", titleColor = MaterialTheme.colorScheme.secondary) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            Text(
                text = "${pack.displayName} · 约 ${pack.approximateBytes / 1024 / 1024}MB(主模型 + 投影器)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                OutlinedButton(
                    onClick = { viewModel.downloadAsrPack() },
                    enabled = !running && !installed,
                ) {
                    Text(
                        when {
                            installed -> "已安装"
                            running -> "下载中…"
                            else -> "下载语音包"
                        }
                    )
                }
                if (running) {
                    OutlinedButton(onClick = { viewModel.cancelDownload() }) {
                        Text("取消", color = MaterialTheme.colorScheme.error)
                    }
                }
                when (val d = download) {
                    is LocalModelManager.DownloadState.Running -> Text(
                        text = "${(d.progress * 100).toInt()}%  ${d.downloadedBytes / 1_000_000}MB" +
                            (if (d.totalBytes > 0) " / ${d.totalBytes / 1_000_000}MB" else ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    is LocalModelManager.DownloadState.Failed -> Text(
                        text = "✗ ${d.message}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    is LocalModelManager.DownloadState.Done -> {}
                    LocalModelManager.DownloadState.Idle -> {}
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "语音在设备本地转写,音频不出设备。安装后发语音消息时按需换入" +
                    "(实测换入换出约 4.6 秒),不影响聊天模型常驻。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
