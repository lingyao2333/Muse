// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseButton — 4 类按钮 + 霓虹发光阴影
//   Primary (紫青渐变 + purple glow) | Secondary (青色边框) | Tertiary (文字)
//   Destructive (红色)

package com.muse.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp

/**
 * Primary 按钮 — 紫青横向渐变 + purple neon glow
 *
 * 实现:Box(渐变 + glow + 点击 + 文字)单层 — 不叠加 Button 避免 Z-order 拦截
 */
@Composable
fun MusePrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    fullWidth: Boolean = true,
) {
    val gradient = Brush.horizontalGradient(
        listOf(
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.tertiary,
        ),
    )
    val bgBrush = if (enabled) gradient else Brush.horizontalGradient(
        listOf(MaterialTheme.colorScheme.outlineVariant, MaterialTheme.colorScheme.outlineVariant),
    )
    val baseModifier = modifier.let { if (fullWidth) it.fillMaxWidth() else it }
    val finalModifier = if (enabled) {
        baseModifier
            .clip(RoundedCornerShape(12.dp))
            .background(bgBrush)
            .neonGlow(MaterialTheme.colorScheme.primary, cornerRadius = 12.dp, blurRadius = 16.dp)
            .clickable(enabled = enabled, onClick = onClick)
    } else {
        baseModifier
            .clip(RoundedCornerShape(12.dp))
            .background(bgBrush)
            .clickable(enabled = enabled, onClick = onClick)
    }
    Box(
        modifier = finalModifier,
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                color = MaterialTheme.colorScheme.onPrimary,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/**
 * Secondary 按钮 — 青色边框 + cyan glow
 */
@Composable
fun MuseSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    fullWidth: Boolean = true,
) {
    val mod = modifier.let { if (fullWidth) it.fillMaxWidth() else it }
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = mod,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MaterialTheme.colorScheme.secondary,
        ),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * Tertiary 按钮 — 仅文字(链接/次要操作)
 */
@Composable
fun MuseTertiaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        colors = ButtonDefaults.textButtonColors(
            contentColor = MaterialTheme.colorScheme.primary,
        ),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

/**
 * Destructive 按钮 — 红色(退出账户 / 清空数据)
 */
@Composable
fun MuseDestructiveButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    fullWidth: Boolean = true,
) {
    val mod = modifier.let { if (fullWidth) it.fillMaxWidth() else it }
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = mod,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        ),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}
