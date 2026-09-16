// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// CloudSyncScreen — 云端同步 UI(Sprint 27.15 实装)
//
// 设计原则:
//   - 默认折叠(cloudEnabled=false 时只显示全局开关)
//   - 启用后展开:endpoint + 6 个 DataType toggle
//   - 撤销按钮红色 Destructive(立即生效,清空所有)
//   - 不与外部 SDK 强耦合,只消费 CloudSyncController 的 StateFlow
//
// 隐私边界(UI 强化):
//   - 顶部红字提示:"云端功能默认关闭,所有数据本地优先"
//   - 启用云端后,每个 DataType toggle 都有风险说明

package com.muse.feature.settings.cloud

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.muse.designsystem.MuseDestructiveButton
import com.muse.designsystem.MusePrimaryButton
import com.muse.designsystem.MuseSecondaryButton
import com.muse.plugin.cloud.DataType

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun CloudSyncScreen(
    viewModel: CloudSyncViewModel = hiltViewModel(),
    onNavigateBack: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsState()
    val endpointDraft by viewModel.endpointDraft.collectAsState()
    val context = LocalContext.current
    var showRevokeDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            val msg = when (event) {
                is CloudSyncEvent.Message -> event.text
                is CloudSyncEvent.Error -> "⚠ ${event.text}"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("云端同步", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    TextButton(onClick = onNavigateBack) { Text("← 返回") }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PrivacyWarningBanner(revoked = state.revoked)

            GlobalSwitchCard(
                cloudEnabled = state.cloudEnabled,
                onDisable = viewModel::disableCloud,
                onEnable = viewModel::enableCloud,
                enabled = !state.revoked,
            )

            if (state.cloudEnabled) {
                EndpointCard(
                    endpoint = endpointDraft,
                    onChange = viewModel::updateEndpointDraft,
                    savedEndpoint = state.endpoint,
                )

                ConsentCard(
                    consents = state.consents,
                    onToggle = viewModel::toggleConsent,
                )
            }

            RevokeCard(
                cloudEnabled = state.cloudEnabled,
                auditLogSize = state.auditLogSize,
                onRevoke = { showRevokeDialog = true },
            )

            Spacer(Modifier.height(40.dp))
        }
    }

    if (showRevokeDialog) {
        AlertDialog(
            onDismissRequest = { showRevokeDialog = false },
            title = { Text("撤销云端?") },
            text = { Text("将清空所有同意记录,所有云端功能立即停用。已上传的数据保留在云端,但不再同步新的。") },
            confirmButton = {
                TextButton(onClick = {
                    showRevokeDialog = false
                    viewModel.revoke()
                }) { Text("撤销", color = Color.Red) }
            },
            dismissButton = {
                TextButton(onClick = { showRevokeDialog = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun PrivacyWarningBanner(revoked: Boolean) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (revoked) Color(0xFFFEE2E2) else Color(0xFFFEF3C7)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                if (revoked) "⛔ 已撤销" else "⚠️ 隐私优先",
                fontWeight = FontWeight.Bold,
                color = if (revoked) Color(0xFFB91C1C) else Color(0xFF92400E)
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (revoked)
                    "云端已被撤销,所有同意记录已清空。需要重新启用并显式同意每一项。"
                else
                    "云端功能默认关闭,所有数据本地优先。启用前请仔细评估每一类数据的敏感性。",
                fontSize = 13.sp,
                color = Color(0xFF374151)
            )
        }
    }
}

@Composable
private fun GlobalSwitchCard(
    cloudEnabled: Boolean,
    onEnable: () -> Unit,
    onDisable: () -> Unit,
    enabled: Boolean,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "启用云端",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    if (cloudEnabled) "已启用 — 下方各 DataType 单独同意后才会真正上传"
                    else "未启用 — 所有数据仅保留在本机",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = cloudEnabled,
                onCheckedChange = { checked -> if (!checked) onDisable() else onEnable() },
                enabled = enabled,
            )
        }
    }
}

@Composable
private fun EndpointCard(
    endpoint: String,
    onChange: (String) -> Unit,
    savedEndpoint: String,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                "云端 Endpoint",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = endpoint,
                onValueChange = onChange,
                placeholder = { Text("https://sync.muse.app/v1") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (savedEndpoint.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "已保存: $savedEndpoint",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ConsentCard(
    consents: Map<DataType, Boolean>,
    onToggle: (DataType, Boolean) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                "数据类别(分别同意)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            DataType.ALL_TYPES.forEachIndexed { idx, dt ->
                if (idx > 0) HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                ConsentRow(
                    dt = dt,
                    enabled = consents[dt] ?: false,
                    onToggle = { onToggle(dt, it) }
                )
            }
        }
    }
}

@Composable
private fun ConsentRow(
    dt: DataType,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                DataTypeLabel.nameOf(dt),
                fontWeight = FontWeight.Medium
            )
            Text(
                DataTypeLabel.descriptionOf(dt),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = enabled, onCheckedChange = onToggle)
    }
}

@Composable
private fun RevokeCard(
    cloudEnabled: Boolean,
    auditLogSize: Int,
    onRevoke: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFFFEF2F2)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                "撤销云端",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFB91C1C)
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "撤销后所有同意记录立即清空,审计日志保留在本地($auditLogSize 条)。",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            MuseDestructiveButton(
                onClick = onRevoke,
                text = "撤销云端",
                enabled = cloudEnabled,
            )
        }
    }
}

// (无 spText helper — 直接用 androidx.compose.ui.unit.sp 字面)