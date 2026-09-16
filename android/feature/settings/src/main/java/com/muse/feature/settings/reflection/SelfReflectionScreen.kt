// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SelfReflectionScreen — 自反思 UI(Sprint 27.15 实装)
//
// 功能:
//   - 显示当前 RSIConfig(kappa + variance 阈值)
//   - "立即反思"按钮(分析 + 调节)
//   - "仅分析"按钮(只看不调)
//   - "撤销调节"按钮(回滚最近一次)
//   - 调节历史时间线
//   - 决策日志大小(供 UI 知道数据量级)
//
// 设计:
//   - 默认折叠(纯展示)
//   - 展开后显示洞察卡片(pattern + suggestion + kappa/方差)
//   - 调节历史用 LazyColumn

package com.muse.feature.settings.reflection

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.muse.plugin.rsi.AdjustmentRecord
import com.muse.plugin.rsi.ReflectionPattern
import com.muse.plugin.rsi.ReflectionResult
import com.muse.plugin.rsi.RSIConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SelfReflectionScreen(
    viewModel: SelfReflectionViewModel = hiltViewModel(),
    onNavigateBack: () -> Unit = {},
) {
    val config by viewModel.config.collectAsState()
    val lastResult by viewModel.lastResult.collectAsState()
    val history by viewModel.history.collectAsState()
    val decisionLogSize by viewModel.decisionLogSize.collectAsState()
    val loading by viewModel.loading.collectAsState()
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            val msg = when (event) {
                is ReflectionEvent.Message -> event.text
                is ReflectionEvent.Error -> "⚠ ${event.text}"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("自反思", fontWeight = FontWeight.SemiBold) },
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
            CurrentConfigCard(config, decisionLogSize)

            ActionCard(
                loading = loading,
                canRollback = history.isNotEmpty(),
                onRunOnce = viewModel::runOnce,
                onReflectOnly = viewModel::reflectOnly,
                onRollback = viewModel::rollback,
            )

            lastResult?.let { InsightCard(it) }

            if (history.isNotEmpty()) {
                HistoryCard(history)
            }

            Spacer(Modifier.height(40.dp))
        }
    }
}

@Composable
private fun CurrentConfigCard(config: RSIConfig, logSize: Int) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                "当前自反思阈值",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            ThresholdRow("κ promote 阈值", config.kappaPromoteThreshold)
            ThresholdRow("κ 方差阈值", config.kappaVarianceThreshold)
            ThresholdRow("云端总开关", if (config.cloudEnabled) 1.0 else 0.0,
                labelOverride = if (config.cloudEnabled) "已启用" else "默认关闭(隐私优先)")
            Spacer(Modifier.height(8.dp))
            Text(
                "本地决策日志: $logSize 条",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ThresholdRow(label: String, value: Double, labelOverride: String? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Text(
            labelOverride ?: String.format(Locale.US, "%.2f", value),
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun ActionCard(
    loading: Boolean,
    canRollback: Boolean,
    onRunOnce: () -> Unit,
    onReflectOnly: () -> Unit,
    onRollback: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                "触发反思",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(12.dp))

            MusePrimaryButton(
                onClick = onRunOnce,
                enabled = !loading,
                text = if (loading) "反思中..." else "立即反思 + 调节"
            )
            Spacer(Modifier.height(8.dp))
            MuseSecondaryButton(
                onClick = onReflectOnly,
                enabled = !loading,
                text = "仅分析(不调节)"
            )
            Spacer(Modifier.height(8.dp))
            MuseDestructiveButton(
                onClick = onRollback,
                enabled = !loading && canRollback,
                text = "撤销最近调节"
            )

            if (loading) {
                Spacer(Modifier.height(12.dp))
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun InsightCard(result: ReflectionResult) {
    val color = when (result.pattern) {
        ReflectionPattern.ALL_ACCEPT -> Color(0xFF10B981)
        ReflectionPattern.ALL_REJECT -> Color(0xFFEF4444)
        ReflectionPattern.MIXED -> Color(0xFF3B82F6)
        ReflectionPattern.HIGH_VARIANCE -> Color(0xFFF59E0B)
        ReflectionPattern.INSUFFICIENT_SAMPLES -> Color(0xFF9CA3AF)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.06f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(color, CircleShape)
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    "模式: ${result.pattern.wire}",
                    fontWeight = FontWeight.SemiBold,
                    color = color
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                result.suggestion,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                Text("样本数: ${result.sampleSize}", modifier = Modifier.weight(1f), fontSize = 12.sp)
                Text(String.format(Locale.US, "κ=%.2f", result.overallKappa), modifier = Modifier.weight(1f), fontSize = 12.sp)
                Text(String.format(Locale.US, "σ²=%.3f", result.variance), modifier = Modifier.weight(1f), fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun HistoryCard(history: List<AdjustmentRecord>) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                "调节历史(${history.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            history.take(10).forEachIndexed { idx, rec ->
                if (idx > 0) HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                HistoryRow(rec)
            }
        }
    }
}

@Composable
private fun HistoryRow(rec: AdjustmentRecord) {
    val ts = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(rec.timestamp))
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(rec.pattern.wire, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(ts, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(rec.reason, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            String.format(
                Locale.US,
                "κ: %.2f → %.2f    σ²: %.3f → %.3f",
                rec.beforeKappa, rec.afterKappa, rec.beforeVariance, rec.afterVariance
            ),
            fontSize = 11.sp,
            fontWeight = FontWeight.Light
        )
    }
}