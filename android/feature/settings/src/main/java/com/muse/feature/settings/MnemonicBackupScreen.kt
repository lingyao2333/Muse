// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MnemonicBackupScreen — Product X 第四轮优化 (Screen #4 助记词备份)
//
// 流程不变;UI 升级:
//   - 顶部渐变品牌区:盾牌 icon + "备份你的 12 词" + 副标题
//   - 3 段进度 stepper(数字圆点 + 横线)+ 当前页高亮
//   - 黄色安全 banner 升级(更显眼)
//   - MuseMnemonicGrid 2 列分页(已有)
//   - 分页控制升级为左右 pill 按钮
//   - 勾选 + Primary 按钮(已沿用)

package com.muse.feature.settings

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.muse.crypto.LoginResponse
import com.muse.crypto.MnemonicBackupService
import com.muse.crypto.MnemonicPhrase
import com.muse.crypto.wordlist.MnemonicWordlist
import com.muse.designsystem.MuseMnemonicGrid
import com.muse.designsystem.MusePrimaryButton
import com.muse.designsystem.neonGlow
import com.muse.feature.sync.keystore.SyncKeyPairStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MnemonicBackupViewModel @Inject constructor(
    private val backupService: MnemonicBackupService,
    private val syncKeyPairStore: SyncKeyPairStore,
) : androidx.lifecycle.ViewModel() {

    var phrase by mutableStateOf<MnemonicPhrase?>(null)
    var confirmedBackup by mutableStateOf(false)
    var errorMessage by mutableStateOf<String?>(null)
    var backupCompleted by mutableStateOf(false)
    var onBackupCompleted: ((LoginResponse) -> Unit)? = null
    var onVerify: (() -> Unit)? = null

    suspend fun generateIfNeeded() {
        if (phrase == null) {
            phrase = backupService.generateMnemonic(MnemonicWordlist.ENGLISH)
        }
    }

    suspend fun isBackupDone(): Boolean = backupService.isBackupDone()

    fun confirm(loginResponse: LoginResponse) {
        if (!confirmedBackup) {
            errorMessage = "请先勾选'我已抄写'"
            return
        }
        val p = phrase ?: return
        viewModelScope.launch {
            try {
                val privKey = syncKeyPairStore.secretKey()
                backupService.backupToFile(p, privKey)
                backupService.markBackupDone()
                backupCompleted = true
                onBackupCompleted?.invoke(loginResponse)
            } catch (e: Throwable) {
                errorMessage = "备份失败: ${e.message ?: e::class.java.simpleName}"
            }
        }
    }
}

@Composable
fun MnemonicBackupScreen(
    viewModel: MnemonicBackupViewModel,
    loginResponse: LoginResponse,
    onBackupCompleted: () -> Unit,
) {
    LaunchedEffect(Unit) {
        // Sprint 50:已完成的备份屏不允许停留 —— 任何导航到此屏(误导航/返回键/震荡)
        // 都立即跳回 main。原缺陷:完成态按钮 enabled=false 无法点击,用户被困死,
        // 且每次重进都重新生成一套全新助记词
        if (viewModel.isBackupDone()) {
            onBackupCompleted()
            return@LaunchedEffect
        }
        viewModel.generateIfNeeded()
    }
    LaunchedEffect(viewModel) { viewModel.onBackupCompleted = { _ -> onBackupCompleted() } }

    val scrollState = rememberScrollState()
    var currentPage by remember { mutableIntStateOf(0) }
    val totalPages = 3

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(scrollState),
    ) {
        // ──── 顶部品牌渐变区 ────
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                            MaterialTheme.colorScheme.background,
                        ),
                    ),
                )
                .padding(top = 32.dp, bottom = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // 渐变圆形盾牌 icon
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.tertiary,
                                ),
                            ),
                        )
                        .neonGlow(
                            color = MaterialTheme.colorScheme.primary,
                            cornerRadius = 36.dp,
                            blurRadius = 20.dp,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Shield,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(36.dp),
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "备份你的 12 词助记词",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "这是恢复 Muse 数据的唯一凭证",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // ──── 3 段 stepper ────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(totalPages) { i ->
                StepNode(
                    index = i + 1,
                    active = i == currentPage,
                    completed = i < currentPage,
                )
                if (i < totalPages - 1) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(2.dp)
                            .background(
                                if (i < currentPage) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                                RoundedCornerShape(50),
                            ),
                    )
                    Spacer(Modifier.width(8.dp))
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // ──── 黄色安全 banner ────
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFFFFFBEB)),
            shape = RoundedCornerShape(14.dp),
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = Color(0xFFF59E0B),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "请抄写在安全地方!任何人获取这 12 个词均可控制你的本地数据。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFB45309),
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // ──── 当前页 4 词 ────
        val phrase = viewModel.phrase
        if (phrase != null) {
            val pageWords = phrase.words.chunked(4)[currentPage]
            Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                MuseMnemonicGrid(words = pageWords, columns = 2)
            }

            Spacer(Modifier.height(16.dp))

            // 分页控制(pill 按钮)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                PageButton(
                    text = "上一页",
                    enabled = currentPage > 0,
                    onClick = { currentPage-- },
                )
                Text(
                    text = "第 ${currentPage + 1} / $totalPages 页",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PageButton(
                    text = "下一页",
                    enabled = currentPage < totalPages - 1,
                    onClick = { currentPage++ },
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        // 勾选
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = viewModel.confirmedBackup,
                onCheckedChange = { viewModel.confirmedBackup = it },
            )
            Text(
                text = "我已用纸笔抄写这 12 个单词",
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        if (viewModel.errorMessage != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = viewModel.errorMessage!!,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        Spacer(Modifier.height(20.dp))

        MusePrimaryButton(
            text = if (viewModel.backupCompleted) "✓ 已备份,进入 Muse" else "我已抄写,进行抽查验证",
            onClick = { viewModel.confirm(loginResponse) },
            enabled = viewModel.confirmedBackup && viewModel.phrase != null && !viewModel.backupCompleted,
        )

        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun StepNode(index: Int, active: Boolean, completed: Boolean) {
    val bgColor = when {
        completed -> MaterialTheme.colorScheme.primary
        active -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val textColor = when {
        completed || active -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(bgColor),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "$index",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = textColor,
        )
    }
}

@Composable
private fun PageButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(50),
        color = if (enabled) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .height(36.dp),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.outline,
            )
        }
    }
}
