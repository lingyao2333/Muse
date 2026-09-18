// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MnemonicRestoreScreen — Product X 第四轮优化 (Screen #5 助记词恢复)
//
// 流程不变;UI 升级:
//   - 顶部渐变品牌区(盾牌 icon + "恢复账户" + 副标题)
//   - 进度圆环 0/12 → 12/12,实时显示已填词数
//   - "一键粘贴"按钮升级为高亮渐变 chip
//   - 实时校验:12 个全填后高亮"恢复"按钮

package com.muse.feature.settings

import android.content.Context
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
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.muse.crypto.MnemonicBackupService
import com.muse.crypto.MnemonicPhrase
import com.muse.crypto.wordlist.MnemonicWordlist
import com.muse.designsystem.MuseMnemonicInputGrid
import com.muse.designsystem.MusePrimaryButton
import com.muse.designsystem.neonGlow
import com.muse.feature.sync.keystore.SyncKeyPairStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MnemonicRestoreViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val backupService: MnemonicBackupService,
    private val syncKeyPairStore: SyncKeyPairStore,
) : androidx.lifecycle.ViewModel() {

    var words by mutableStateOf(List(12) { "" })
    var errorMessage by mutableStateOf<String?>(null)
    var success by mutableStateOf(false)
    var onCompleted: (() -> Unit)? = null

    fun onWordChange(index: Int, value: String) {
        words = words.toMutableList().also { it[index] = value }
    }

    fun pasteFromClipboard(text: String) {
        val tokens = text.trim().lowercase().split(Regex("\\s+")).take(12)
        words = List(12) { idx -> tokens.getOrNull(idx) ?: "" }
    }

    fun restore() {
        if (words.any { it.isBlank() }) {
            errorMessage = "需要 12 个完整单词"
            return
        }
        viewModelScope.launch {
            try {
                val phrase = MnemonicPhrase(words, MnemonicWordlist.ENGLISH)
                try {
                    backupService.restoreFromFile(phrase)
                } catch (e: Throwable) {
                    errorMessage = "恢复失败: backup 文件不存在或 MAC 不匹配(${e.message})"
                    return@launch
                }
                val privKey = backupService.restoreFromFile(phrase) ?: run {
                    errorMessage = "backup 文件不存在(可能从未备份过)"
                    return@launch
                }
                syncKeyPairStore.writeRawKey(privKey)
                success = privKey.size == 32
                if (success) onCompleted?.invoke()
            } catch (e: Throwable) {
                errorMessage = "恢复失败: ${e.message ?: e::class.java.simpleName}"
            }
        }
    }
}

@Composable
fun MnemonicRestoreScreen(
    viewModel: MnemonicRestoreViewModel,
    onCompleted: () -> Unit,
) {
    LaunchedEffect(viewModel) { viewModel.onCompleted = onCompleted }
    val clipboard = LocalClipboardManager.current
    val scrollState = rememberScrollState()
    val filledCount = viewModel.words.count { it.isNotBlank() }
    val progress = filledCount / 12f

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
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f),
                            MaterialTheme.colorScheme.background,
                        ),
                    ),
                )
                .padding(top = 32.dp, bottom = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    MaterialTheme.colorScheme.secondary,
                                    MaterialTheme.colorScheme.primary,
                                ),
                            ),
                        )
                        .neonGlow(
                            color = MaterialTheme.colorScheme.secondary,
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
                    text = "恢复你的 Muse 账户",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "按顺序输入 12 个助记词以还原本地身份",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // ──── 进度 + 一键粘贴 ────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 进度环 + 数字
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "$filledCount",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (filledCount == 12) MaterialTheme.colorScheme.secondary
                        else MaterialTheme.colorScheme.onSurface,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(
                        text = "已输入 $filledCount / 12 词",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Box(
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .height(3.dp)
                            .width(120.dp)
                            .clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progress)
                                .height(3.dp)
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(
                                            MaterialTheme.colorScheme.primary,
                                            MaterialTheme.colorScheme.secondary,
                                        ),
                                    ),
                                ),
                        )
                    }
                }
            }

            // 一键粘贴 chip(渐变)
            Surface(
                onClick = {
                    clipboard.getText()?.text?.let { viewModel.pasteFromClipboard(it) }
                },
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .height(36.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentPaste,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "一键粘贴 12 词",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // ──── 12 格输入网格 ────
        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
            MuseMnemonicInputGrid(
                words = viewModel.words,
                onWordChange = viewModel::onWordChange,
                columns = 2,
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

        Spacer(Modifier.height(24.dp))

        MusePrimaryButton(
            text = if (viewModel.success) "✓ 已恢复,进入 Product X" else "恢复并进入 Product X",
            onClick = { viewModel.restore() },
            enabled = filledCount == 12 && !viewModel.success,
        )

        Spacer(Modifier.height(40.dp))
    }
}
