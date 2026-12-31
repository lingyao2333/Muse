// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SettingsScreen — Product X 1:1 还原 (Screen #8 设置)
//
// 业务逻辑保持 Phase D + M3.5 不变(基座状态 / 当前 persona / 生物认证等)
// UI 升级:
//   - M3 分组列表卡(MuseSettingCard + MuseSettingRow)
//   - 分组标题分色:账户与身份=紫,隐私与数据存储=青
//   - 底部"一键导出/清空"(红)+ "退出账户"(深红 Destructive)

package com.muse.feature.settings

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import com.muse.designsystem.MuseDestructiveButton
import com.muse.designsystem.MuseSettingCard
import com.muse.designsystem.MuseSettingRow
import com.muse.memory.crypto.BiometricGate
import com.muse.memory.crypto.PassphraseKeyWrapper
import com.muse.protocol.Persona
import com.muse.protocol.PersonaType
import kotlinx.coroutines.launch

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
    onNavigateToLogin: () -> Unit = {},
    // Sprint 27.15: 云端同步 + 自反思 nav 入口
    onNavigateToCloudSync: () -> Unit = {},
    onNavigateToSelfReflection: () -> Unit = {},
    // Sprint 41: AI 模型设置
    onNavigateToModelSettings: () -> Unit = {},
    // 2026-09-28: 鸿元基座推理状态页("基座 SDK"行进入)
    onNavigateToInferenceStatus: () -> Unit = {},
    // 2026-12-23(B4): RSI 建议审阅屏
    onNavigateToRsiSuggestions: () -> Unit = {},
    // 2026-12-23(记忆 4.1/4.2): 记忆管理 + 人格画像
    onNavigateToMemoryManagement: () -> Unit = {},
) {
    val sdkVersion by viewModel.sdkVersion.collectAsState()
    val activePersona by viewModel.activePersona.collectAsState()
    val memoryCount by viewModel.memoryCount.collectAsState()
    val personas by viewModel.personas.collectAsState()
    val cryptoMode by viewModel.cryptoMode.collectAsState()
    val rsiState by viewModel.rsiState.collectAsState()
    val rsiEnabled by viewModel.rsiEnabled.collectAsState()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            val msg = when (event) {
                is SettingsViewModel.Event.BioEnabled -> "✓ 生物认证已启用"
                is SettingsViewModel.Event.BioDisabled -> "✓ 生物认证已关闭"
                is SettingsViewModel.Event.BioNotVerified -> "⚠ 生物认证失败,请重试"
                is SettingsViewModel.Event.BioUnavailable -> "⚠ 设备不支持生物认证: ${event.capability.name}"
                is SettingsViewModel.Event.SetModeFailed -> "✗ 切换失败: ${event.message}"
                is SettingsViewModel.Event.RsiTriggered ->
                    if (event.ok) "✓ 鸿元 RSI 已触发 (${event.status})"
                    else "✗ 鸿元 RSI 失败: ${event.status}"
                is SettingsViewModel.Event.MemoriesCleared -> "✓ 已清空 ${event.count} 条本地记忆"
                is SettingsViewModel.Event.ClearFailed -> "✗ 清空失败: ${event.message}"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "设置 (Settings)",
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                MuseSettingCard(title = "账户与身份", titleColor = MaterialTheme.colorScheme.primary) {
                    MuseSettingRow(
                        label = "登录账号",
                        value = activePersona?.name ?: "(未登录)",
                        showDivider = true,
                    )
                    MuseSettingRow(
                        label = "基座 SDK",
                        value = sdkVersion?.let { "v$it" } ?: "加载中…",
                        showDivider = true,
                        modifier = Modifier.clickable { onNavigateToInferenceStatus() },
                    )
                    MuseSettingRow(
                        label = "当前激活人格",
                        value = activePersona?.name ?: "未初始化",
                        showDivider = true,
                    )
                    MuseSettingRow(
                        label = "记忆数",
                        value = memoryCount?.toString() ?: "...",
                        showDivider = true,
                        trailing = {
                            androidx.compose.material3.TextButton(onClick = onNavigateToMemoryManagement) {
                                Text("管理")
                            }
                        },
                    )
                    MuseSettingRow(
                        label = "自反思与自动调节",
                        value = "管理",
                        valueColor = MaterialTheme.colorScheme.primary,
                        trailing = {
                            androidx.compose.material3.TextButton(onClick = onNavigateToSelfReflection) {
                                Text("打开")
                            }
                        },
                    )
                }
            }
            item {
                MuseSettingCard(title = "隐私与数据存储", titleColor = MaterialTheme.colorScheme.secondary) {
                    MuseSettingRow(
                        label = "本地存储历史",
                        value = "已启用",
                        valueColor = MaterialTheme.colorScheme.secondary,
                        showDivider = true,
                    )
                    MuseSettingRow(
                        label = "云端备份同步",
                        value = "管理 (默认关闭)",
                        valueColor = MaterialTheme.colorScheme.outline,
                        showDivider = true,
                        trailing = {
                            androidx.compose.material3.TextButton(onClick = onNavigateToCloudSync) {
                                Text("打开")
                            }
                        },
                    )
                    // Sprint 41: AI 模型设置(本地 GGUF + 远程推理)
                    MuseSettingRow(
                        label = "AI 模型",
                        value = "本地 GGUF + 云端直连 BYO",
                        valueColor = MaterialTheme.colorScheme.primary,
                        showDivider = true,
                        trailing = {
                            androidx.compose.material3.TextButton(onClick = onNavigateToModelSettings) {
                                Text("打开")
                            }
                        },
                    )
                    MuseSettingRow(
                        label = "加密模式",
                        value = when (cryptoMode) {
                            PassphraseKeyWrapper.Mode.BIO -> "BIO 严格"
                            PassphraseKeyWrapper.Mode.NOBIO -> "NOBIO 默认"
                        },
                        showDivider = true,
                    )
                    MuseSettingRow(
                        label = "启用生物认证",
                        value = when (cryptoMode) {
                            PassphraseKeyWrapper.Mode.BIO -> "已启用"
                            PassphraseKeyWrapper.Mode.NOBIO -> "未启用"
                        },
                        showDivider = false,
                        trailing = {
                            Switch(
                                checked = cryptoMode == PassphraseKeyWrapper.Mode.BIO,
                                onCheckedChange = { bioEnabled ->
                                    if (bioEnabled) {
                                        val activity = context as? FragmentActivity
                                        if (activity == null) {
                                            Toast.makeText(context, "需要 FragmentActivity host", Toast.LENGTH_SHORT).show()
                                            return@Switch
                                        }
                                        coroutineScope.launch {
                                            val verified = viewModel.biometricGateProvider.prompt(
                                                activity = activity,
                                                title = "启用生物认证",
                                                subtitle = "验证指纹或人脸以启用严格加密",
                                            )
                                            viewModel.setBiometricEnabled(bioEnabled = true, bioVerified = verified)
                                        }
                                    } else {
                                        viewModel.setBiometricEnabled(bioEnabled = false, bioVerified = true)
                                    }
                                },
                            )
                        },
                    )
                }
            }
            item {
                MuseSettingCard(title = "所有人格 (${personas.size})") {
                    personas.forEachIndexed { idx, persona ->
                        MuseSettingRow(
                            label = "${if (persona.id == activePersona?.id) "✓ " else "  "}${persona.name}",
                            value = when (persona.type) {
                                PersonaType.PRIVATE -> "🔒 PRIVATE"
                                else -> persona.type.name
                            },
                            valueColor = if (persona.type == PersonaType.PRIVATE)
                                MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.outline,
                            showDivider = idx < personas.size - 1,
                        )
                    }
                }
            }
            item {
                MuseSettingCard(title = "危险操作", titleColor = MaterialTheme.colorScheme.error) {
                    Spacer(Modifier.height(4.dp))
                    var showClearConfirm by remember { mutableStateOf(false) }
                    MuseDestructiveButton(
                        text = "清空全部本地记忆",
                        onClick = { showClearConfirm = true },
                    )
                    if (showClearConfirm) {
                        AlertDialog(
                            onDismissRequest = { showClearConfirm = false },
                            title = { Text("清空全部本地记忆?") },
                            text = { Text("将删除所有人格与 system 的全部记忆(含人格画像),不可恢复。") },
                            confirmButton = {
                                TextButton(onClick = {
                                    viewModel.clearAllMemories()
                                    showClearConfirm = false
                                }) { Text("确认清空", color = MaterialTheme.colorScheme.error) }
                            },
                            dismissButton = {
                                TextButton(onClick = { showClearConfirm = false }) { Text("取消") }
                            },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    MuseDestructiveButton(
                        text = "退出当前账户",
                        onClick = onNavigateToLogin,
                    )
                    Spacer(Modifier.height(4.dp))
                }
            }

            // ============ Sprint 27 P0-1 / Sprint 52:RSI 调度 = 是否开启(开关)============
            item {
                MuseSettingCard(
                    title = "鸿元 RSI 调度",
                    titleColor = MaterialTheme.colorScheme.primary,
                ) {
                    MuseSettingRow(
                        label = "开启 RSI 调度",
                        value = if (rsiEnabled) "已开启" else "已关闭",
                        valueColor = if (rsiEnabled) MaterialTheme.colorScheme.primary
                                     else MaterialTheme.colorScheme.onSurfaceVariant,
                        showDivider = false,
                        trailing = {
                            Switch(
                                checked = rsiEnabled,
                                onCheckedChange = { viewModel.setRsiEnabled(it) },
                            )
                        },
                    )
                    MuseSettingRow(
                        label = "RSI 建议",
                        value = "查看并审阅",
                        showDivider = true,
                        trailing = {
                            Button(onClick = onNavigateToRsiSuggestions) {
                                Text("查看建议")
                            }
                        },
                    )
                    if (rsiEnabled) {
                        MuseSettingRow(
                            label = "立即触发 RSI",
                            value = when (val s = rsiState) {
                                is com.muse.feature.settings.rsi.RsiState.Idle -> "就绪"
                                is com.muse.feature.settings.rsi.RsiState.Running -> "执行中..."
                                is com.muse.feature.settings.rsi.RsiState.Success -> "✓ ${s.status}"
                                is com.muse.feature.settings.rsi.RsiState.Failed -> "✗ ${s.reason}"
                            },
                            valueColor = when (rsiState) {
                                is com.muse.feature.settings.rsi.RsiState.Success -> MaterialTheme.colorScheme.primary
                                is com.muse.feature.settings.rsi.RsiState.Failed -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            showDivider = false,
                            trailing = {
                                Button(
                                    onClick = { viewModel.triggerRsiOnDemand() },
                                    enabled = rsiState !is com.muse.feature.settings.rsi.RsiState.Running,
                                ) {
                                    Text("立即 RSI")
                                }
                            },
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun BiometricToggleCard(
    currentMode: PassphraseKeyWrapper.Mode,
    capability: BiometricGate.Capability,
    onToggle: (Boolean) -> Unit,
) {
    androidx.compose.material3.Card(
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            androidx.compose.material3.Text("🔒 加密", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            androidx.compose.foundation.layout.Row(
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    androidx.compose.material3.Text("启用生物认证", style = MaterialTheme.typography.bodyMedium)
                    androidx.compose.material3.Text(
                        text = when (currentMode) {
                            PassphraseKeyWrapper.Mode.BIO -> "已启用 (BIO / 严格)"
                            PassphraseKeyWrapper.Mode.NOBIO -> "未启用 (NOBIO / 默认)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                Switch(
                    checked = currentMode == PassphraseKeyWrapper.Mode.BIO,
                    onCheckedChange = onToggle,
                )
            }
        }
    }
}

private fun capabilityHint(c: BiometricGate.Capability): String = when (c) {
    BiometricGate.Capability.AVAILABLE -> "✓ 设备支持生物认证"
    BiometricGate.Capability.NO_HARDWARE -> "设备不支持生物认证"
    BiometricGate.Capability.NONE_ENROLLED -> "未录入指纹/人脸"
    BiometricGate.Capability.UNAVAILABLE -> "生物认证暂不可用"
    BiometricGate.Capability.SECURITY_UPDATE_REQUIRED -> "系统安全补丁需更新"
}
