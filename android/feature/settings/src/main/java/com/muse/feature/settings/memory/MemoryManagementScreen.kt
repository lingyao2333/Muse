// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemoryManagementScreen — 记忆 4.1 用户记忆管理 + 4.2 人格画像

package com.muse.feature.settings.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.muse.memory.repo.PersonaProfile
import com.muse.protocol.MemoryItem

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun MemoryManagementScreen(
    viewModel: MemoryManagementViewModel = hiltViewModel(),
    onNavigateBack: () -> Unit = {},
) {
    val memories by viewModel.memories.collectAsState()
    val profile by viewModel.profile.collectAsState()
    val activeType by viewModel.activeType.collectAsState()
    val message by viewModel.message.collectAsState()

    var search by remember { mutableStateOf("") }
    var showClearConfirm by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<MemoryItem?>(null) }

    val filtered = memories.filter {
        search.isBlank() || it.value.contains(search, ignoreCase = true) || it.key.contains(search, ignoreCase = true)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("记忆管理 · ${activeType.name}", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    TextButton(onClick = onNavigateBack) { Text("← 返回") }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            message?.let { msg ->
                item {
                    Text(
                        text = msg,
                        color = if (msg.startsWith("✓")) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            // ===== 人格画像(4.2) =====
            item {
                PersonaProfileCard(
                    profile = profile,
                    onSave = { style, pref, boundary -> viewModel.saveProfile(style, pref, boundary) },
                )
            }

            // ===== 用户记忆列表(4.1) =====
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Text(
                        text = "记忆列表 (${filtered.size}/${memories.size})",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { showClearConfirm = true }, enabled = memories.isNotEmpty()) {
                        Text("清空当前人格", color = MaterialTheme.colorScheme.error)
                    }
                }
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text("搜索记忆内容 / key") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (filtered.isEmpty()) {
                item {
                    Text(
                        text = if (memories.isEmpty()) "当前人格还没有记忆" else "没有匹配的记忆",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            } else {
                items(filtered, key = { "${it.personaId}|${it.key}" }) { item ->
                    MemoryItemCard(
                        item = item,
                        onEdit = { editing = item },
                        onDelete = { viewModel.delete(item) },
                    )
                }
            }
        }
    }

    editing?.let { item ->
        var value by remember(item) { mutableStateOf(item.value) }
        var salienceText by remember(item) { mutableStateOf(item.salience.toString()) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("编辑记忆") },
            text = {
                Column {
                    OutlinedTextField(
                        value = value,
                        onValueChange = { value = it },
                        label = { Text("内容") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = salienceText,
                        onValueChange = { salienceText = it },
                        label = { Text("显著度 (0-1)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.edit(item, value, salienceText.toFloatOrNull() ?: item.salience)
                    editing = null
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { editing = null }) { Text("取消") }
            },
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("清空当前人格记忆?") },
            text = { Text("将删除 ${activeType.name} 作用域下全部记忆(保留人格画像),不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearAll()
                    showClearConfirm = false
                }) { Text("确认清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun PersonaProfileCard(
    profile: PersonaProfile,
    onSave: (String, String, String) -> Unit,
) {
    var style by remember(profile) { mutableStateOf(profile.style) }
    var preferences by remember(profile) { mutableStateOf(profile.preferences) }
    var boundaries by remember(profile) { mutableStateOf(profile.boundaries) }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text("人格画像", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                "经你确认保存,注入当前人格的 prompt 角色段",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = style,
                onValueChange = { style = it },
                label = { Text("风格(如:简洁专业、耐心)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(
                value = preferences,
                onValueChange = { preferences = it },
                label = { Text("偏好(如:回答先给结论)") },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(
                value = boundaries,
                onValueChange = { boundaries = it },
                label = { Text("边界(如:不主动给医疗建议)") },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(onClick = { onSave(style, preferences, boundaries) }) { Text("保存人格画像") }
            }
        }
    }
}

@Composable
private fun MemoryItemCard(
    item: MemoryItem,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(item.value, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "key=${item.key} · salience=${"%.2f".format(item.salience)} · ${item.provenance ?: "-"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onEdit) { Text("编辑") }
                TextButton(onClick = onDelete) { Text("删除", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}
