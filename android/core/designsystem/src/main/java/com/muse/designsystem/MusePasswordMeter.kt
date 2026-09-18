// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MusePasswordMeter — 3 段密码强度条
// Weak / Medium / Strong,色随强度切换

package com.muse.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

enum class PasswordStrength(val label: String) {
    Empty(""), Weak("弱"), Medium("中"), Strong("强"),
}

/**
 * @param strength 当前强度(由调用方计算;组件只负责显示)
 */
@Composable
fun MusePasswordMeter(
    strength: PasswordStrength,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "密码强度",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (strength != PasswordStrength.Empty) {
                Text(
                    text = "${strength.label} (${when (strength) { PasswordStrength.Weak -> "Weak"; PasswordStrength.Medium -> "Medium"; PasswordStrength.Strong -> "Strong"; PasswordStrength.Empty -> "" }})",
                    style = MaterialTheme.typography.labelSmall,
                    color = colorForStrength(strength),
                )
            }
        }
        Box(modifier = Modifier.padding(top = 6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(3) { i ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(5.dp)
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (i < activeSegments(strength)) colorForStrength(strength)
                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            ),
                    )
                }
            }
        }
    }
}

private fun activeSegments(s: PasswordStrength): Int = when (s) {
    PasswordStrength.Empty -> 0
    PasswordStrength.Weak -> 1
    PasswordStrength.Medium -> 2
    PasswordStrength.Strong -> 3
}

private fun colorForStrength(s: PasswordStrength): Color = when (s) {
    PasswordStrength.Weak -> Color(0xFFEF4444) // red
    PasswordStrength.Medium -> Color(0xFFFBBF24) // amber
    PasswordStrength.Strong, PasswordStrength.Empty -> Color(0xFF06B6D4) // cyan
}

/**
 * 计算密码强度的工具(给 LoginScreen 用)。
 */

/**
 * 计算密码强度的工具(给 LoginScreen 用)。
 */
fun calculatePasswordStrength(pwd: String): PasswordStrength {
    if (pwd.isEmpty()) return PasswordStrength.Empty
    var score = 0
    if (pwd.length >= 8) score++
    if (pwd.any { it.isDigit() } && pwd.any { it.isLetter() }) score++
    if (pwd.length >= 12 || pwd.any { !it.isLetterOrDigit() }) score++
    return when (score) {
        0 -> PasswordStrength.Weak
        1 -> PasswordStrength.Weak
        2 -> PasswordStrength.Medium
        else -> PasswordStrength.Strong
    }
}
