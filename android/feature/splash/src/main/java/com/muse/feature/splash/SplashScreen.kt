// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SplashScreen — Product X 1:1 还原 (Screen #1 启动屏)
//
// 紫青渐变背景 + 居中品牌 Logo(sparkles icon)+ animate-pulse + Loading spinner
// 3 秒后由 SplashViewModel 决定跳 Chat / Onboarding / Login
//
// 优化(2026-09-12 第二轮):
//   - Logo 96dp → 128dp,加 neon glow
//   - 主标题 letter-spacing +0.5 让"Product X"更品牌化
//   - 副标题加 tagline + version label 填补视觉空旷
//   - 整体内容垂直居中而非偏上

package com.muse.feature.splash

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.muse.designsystem.MuseGradientBackground
import com.muse.designsystem.neonGlow

@Composable
fun SplashScreen(
    onNavigateToChat: () -> Unit,
    onNavigateToOnboarding: () -> Unit,
    onNavigateToLogin: () -> Unit,
    onNavigateToMnemonicBackup: () -> Unit = {},
    onNavigateToMnemonicRestore: () -> Unit = {},
    viewModel: SplashViewModel = hiltViewModel(),
) {
    val destination by viewModel.destination.collectAsState()

    LaunchedEffect(destination) {
        when (destination) {
            SplashDestination.Chat -> onNavigateToChat()
            SplashDestination.Onboarding -> onNavigateToOnboarding()
            SplashDestination.Login -> onNavigateToLogin()
            SplashDestination.MnemonicBackup -> onNavigateToMnemonicBackup()
            SplashDestination.MnemonicRestore -> onNavigateToMnemonicRestore()
            null -> Unit
        }
    }

    MuseGradientBackground {
        // 中部内容(垂直居中)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        ) {
            // pulse 动画
            val transition = rememberInfiniteTransition(label = "logo-pulse")
            val scale by transition.animateFloat(
                initialValue = 0.96f,
                targetValue = 1.04f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1400),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "logo-scale",
            )

            // Logo Box(加大到 128dp,加 neon glow)
            Box(
                modifier = Modifier
                    .size(128.dp)
                    .clip(RoundedCornerShape(32.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.tertiary,
                                MaterialTheme.colorScheme.secondary,
                            ),
                        ),
                    )
                    .neonGlow(
                        color = MaterialTheme.colorScheme.primary,
                        cornerRadius = 32.dp,
                        blurRadius = 28.dp,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(108.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .background(MaterialTheme.colorScheme.background),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(56.dp),
                    )
                }
            }

            Spacer(Modifier.height(36.dp))

            Text(
                text = "Product X",
                style = MaterialTheme.typography.displayMedium.copy(
                    fontSize = 44.sp,
                    letterSpacing = 1.5.sp,
                ),
                color = MaterialTheme.colorScheme.onBackground,
            )

            Spacer(Modifier.height(10.dp))

            Text(
                text = "Local-First AI Companion",
                style = MaterialTheme.typography.titleSmall.copy(
                    letterSpacing = 0.5.sp,
                ),
                color = MaterialTheme.colorScheme.primary,
            )

            Spacer(Modifier.height(6.dp))

            // tagline 填补视觉空旷
            Text(
                text = "你的对话 · 只属于你",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(48.dp))

            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.secondary,
                strokeWidth = 3.dp,
                modifier = Modifier.size(28.dp),
            )

            Spacer(Modifier.height(12.dp))

            Text(
                text = "v1.0 · 初始化本地引擎…",
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp),
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }
}
