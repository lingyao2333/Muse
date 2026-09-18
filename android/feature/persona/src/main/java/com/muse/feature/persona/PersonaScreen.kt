// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PersonaScreen — Product X 1:1 还原 (Screen #7 人格管理)
//
// 业务逻辑不变 (Phase D / C 沿用):
//   - 切换确认 AlertDialog (SPEC §5 禁止静默漂移)
//   - PRIVATE 类型红色警告
//   - 创建子人格对话框 (类型 + 命名)
//
// UI 升级:
//   - MusePersonaCard 2 列网格(替代原 inline PersonaCard)
//   - PRIVATE 红徽章 + 激活紫边框 + neon glow
//   - 顶部右上 + 创建按钮(MusePrimaryButton)

package com.muse.feature.persona

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.muse.designsystem.MusePersonaCard
import com.muse.designsystem.MusePrimaryButton
import com.muse.protocol.Persona
import com.muse.protocol.PersonaType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonaScreen(
    viewModel: PersonaViewModel = hiltViewModel(),
) {
    val personas by viewModel.personas.collectAsState()
    val activePersona by viewModel.activePersona.collectAsState()
    val pendingSwitch by viewModel.pendingSwitch.collectAsState()
    val showCreateChildDialog by viewModel.showCreateChildDialog.collectAsState()
    val error by viewModel.error.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "我的 Persona 库",
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                actions = {
                    Row(
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    ) {
                        androidx.compose.material3.Surface(
                            onClick = viewModel::requestCreateChild,
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primary,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Outlined.Add,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(Modifier.size(4.dp))
                                Text(
                                    text = "创建",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            items(personas, key = { it.id }) { persona ->
                MusePersonaCard(
                    name = persona.name,
                    subtitle = persona.type.name + " · 本地",
                    avatarLetter = persona.name.firstOrNull()?.toString() ?: "?",
                    isActive = persona.id == activePersona?.id,
                    isPrivate = persona.type == PersonaType.PRIVATE,
                    onClick = { viewModel.requestSwitch(persona) },
                )
            }
        }
    }

    // 切换确认对话框(SPEC §5 禁止静默漂移)
    pendingSwitch?.let { pending ->
        AlertDialog(
            onDismissRequest = viewModel::cancelSwitch,
            title = { Text("切换人格") },
            text = {
                Column {
                    Text("确认切换到「${pending.target.name}」(${pending.target.type.name})?")
                    if (pending.target.type == PersonaType.PRIVATE) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "⚠️ PRIVATE 强制本地禁云,数据不出设备;需先关闭 muse-cloud 同步",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmSwitch) { Text("确认切换") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelSwitch) { Text("取消") }
            },
        )
    }

    // 创建子人格对话框
    if (showCreateChildDialog) {
        CreateChildPersonaDialog(
            onDismiss = viewModel::dismissCreateChild,
            onConfirm = { type, name -> viewModel.createChild(type, name) },
        )
    }

    error?.let { msg ->
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            title = { Text("错误") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = viewModel::dismissError) { Text("好") } },
        )
    }
}

@Composable
private fun CreateChildPersonaDialog(
    onDismiss: () -> Unit,
    onConfirm: (PersonaType, String?) -> Unit,
) {
    var selectedType by remember { mutableStateOf(PersonaType.WORK) }
    var nameInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("创建子人格") },
        text = {
            Column {
                Text("选择类型:", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(PersonaType.WORK, PersonaType.LIFE, PersonaType.PRIVATE).forEach { type ->
                        FilterChip(
                            selected = selectedType == type,
                            onClick = { selectedType = type },
                            label = { Text(type.name) },
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    label = { Text("显示名(可选)") },
                    placeholder = {
                        Text(
                            when (selectedType) {
                                PersonaType.WORK -> "Work"
                                PersonaType.LIFE -> "Life"
                                PersonaType.PRIVATE -> "Private"
                                else -> ""
                            },
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (selectedType == PersonaType.PRIVATE) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "⚠️ PRIVATE 强制本地禁云,数据不出设备;需配 X25519 公钥(M3 接入)",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(selectedType, nameInput.ifBlank { null }) },
            ) { Text("创建") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
