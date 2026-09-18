// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseGradientBackground — 紫青径向渐变背景(Splash / Onboarding 用)

package com.muse.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.MaterialTheme

/**
 * 深空紫蓝径向渐变背景。
 * 中心 #1E2338 → 边缘 #0C0E1A;Splash/Onboarding 用。
 */
@Composable
fun MuseGradientBackground(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val center = if (isDark) Color(0xFF1E2338) else Color(0xFFEDE7F1)
    val edge = if (isDark) Color(0xFF0C0E1A) else Color(0xFFFDFCFF)
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(center, edge),
                    radius = 1200f,
                ),
            ),
    ) { content() }
}

// Compose UI 没公开 Color.luminance() 顶层函数,用 androidx 自带
private fun Color.luminance(): Float {
    val r = red; val g = green; val b = blue
    return 0.2126f * r + 0.7152f * g + 0.0722f * b
}
