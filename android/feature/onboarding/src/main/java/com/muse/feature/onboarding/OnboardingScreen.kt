// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// OnboardingScreen — Product X 1:1 还原 (Screen #2 引导页)
//
// 3 步轮播:
//   1. Bot icon + "和你聊得来的 AI 朋友"
//   2. Shield icon + "你的对话只属于你"
//   3. Sparkles + "准备好开启旅程了吗?" + 双按钮(创建 / 恢复)
// 右上"跳过",底部点状 indicator

package com.muse.feature.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.muse.designsystem.MusePrimaryButton
import com.muse.designsystem.MuseSecondaryButton

@Composable
fun OnboardingScreen(
    onComplete: (goToRegister: Boolean) -> Unit,
    onSkip: () -> Unit,
    viewModel: OnboardingViewModel = hiltViewModel(),
) {
    val step by viewModel.step.collectAsState()
    val pages = listOf(
        OnboardingPage(
            icon = Icons.Outlined.SmartToy,
            title = "和你聊得来的 AI 朋友",
            subtitle = "打造拥有独立人格与记忆的多样化 AI 陪伴伙伴。",
            iconTint = MaterialTheme.colorScheme.primary,
            iconBg = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
            buttonText = "下一步",
        ),
        OnboardingPage(
            icon = Icons.Outlined.Shield,
            title = "你的对话只属于你",
            subtitle = "本地优先存储,对数据拥有完整控制权与导出能力。",
            iconTint = MaterialTheme.colorScheme.secondary,
            iconBg = MaterialTheme.colorScheme.secondary.copy(alpha = 0.15f),
            buttonText = "下一步",
        ),
        OnboardingPage(
            icon = Icons.Outlined.AutoAwesome,
            title = "准备好开启旅程了吗?",
            subtitle = "立即创建账户并开启独立上下文陪伴。",
            iconTint = MaterialTheme.colorScheme.tertiary,
            iconBg = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.15f),
            buttonText = "创建新账户",
        ),
    )
    val page = pages[step]
    val isLastStep = step == 2

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
    ) {
        // 右上跳过(明显 chip + close icon)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            if (!isLastStep) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .clickable { onSkip() }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.size(4.dp))
                    Text(
                        text = "跳过",
                        style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.3.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // 中部内容
        Column(
            modifier = Modifier
                .fillMaxSize()
                .weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(page.iconBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = page.icon,
                    contentDescription = null,
                    tint = page.iconTint,
                    modifier = Modifier.size(40.dp),
                )
            }
            Spacer(Modifier.height(24.dp))
            Text(
                text = page.title,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontSize = 26.sp,
                    letterSpacing = 0.3.sp,
                ),
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = page.subtitle,
                style = MaterialTheme.typography.bodyMedium.copy(
                    lineHeight = 22.sp,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }

        // 点状 indicator(加 glow + 间距加大)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(3) { i ->
                val isActive = i == step
                Box(
                    modifier = Modifier
                        .padding(horizontal = 6.dp)
                        .size(if (isActive) 12.dp else 8.dp)
                        .clip(CircleShape)
                        .background(
                            if (isActive) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        ),
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        if (!isLastStep) {
            MusePrimaryButton(
                text = page.buttonText,
                onClick = { viewModel.next() },
            )
        } else {
            Column {
                MusePrimaryButton(
                    text = "创建新账户",
                    onClick = { onComplete(true) },
                )
                Spacer(Modifier.height(8.dp))
                MuseSecondaryButton(
                    text = "已有账户恢复",
                    onClick = { onComplete(false) },
                )
            }
        }
    }
}

private data class OnboardingPage(
    val icon: ImageVector,
    val title: String,
    val subtitle: String,
    val iconTint: androidx.compose.ui.graphics.Color,
    val iconBg: androidx.compose.ui.graphics.Color,
    val buttonText: String,
)
