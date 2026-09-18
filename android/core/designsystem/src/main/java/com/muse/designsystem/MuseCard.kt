// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseCard — 标准 / 激活 / 玻璃 三态卡片

package com.muse.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Muse 通用卡片。
 *
 * @param variant active=紫边框+neon glow | danger=红边框 | glass=半透明玻璃
 */
@Composable
fun MuseCard(
    modifier: Modifier = Modifier,
    variant: CardVariant = CardVariant.Default,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val baseModifier = modifier.fillMaxWidth()
    when (variant) {
        CardVariant.Default -> Card(
            onClick = onClick ?: {},
            enabled = onClick != null,
            modifier = baseModifier,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
            ),
        ) { content() }
        CardVariant.Active -> Card(
            onClick = onClick ?: {},
            enabled = onClick != null,
            modifier = baseModifier.then(
                Modifier.neonGlow(MaterialTheme.colorScheme.primary, cornerRadius = 16.dp, blurRadius = 16.dp),
            ),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
        ) { content() }
        CardVariant.Danger -> Card(
            onClick = onClick ?: {},
            enabled = onClick != null,
            modifier = baseModifier,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
            ),
            border = BorderStroke(2.dp, MaterialTheme.colorScheme.error),
        ) { content() }
        CardVariant.Glass -> MuseGlassSurface(modifier = baseModifier, cornerRadius = 16.dp) { content() }
    }
}

enum class CardVariant { Default, Active, Danger, Glass }
