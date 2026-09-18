// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseNeonGlow — 霓虹发光阴影 Modifier
// drawBehind + BlurMaskFilter 实现,单次 draw call,比叠 N 个 Modifier.shadow 更便宜

package com.muse.designsystem

import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 给 Composable 加一圈霓虹光晕(向外发光)。
 *
 * 实现:drawBehind + 原生 Paint + BlurMaskFilter(Blur.NORMAL)。
 *  - 比叠 3 个 Modifier.shadow 更便宜(单次 draw call)
 *  - 比 Modifier.graphicsLayer+RenderEffect 更轻(无 offscreen layer)
 *  - 适合静态发光(按钮、激活状态);动画发光用 graphicsLayer
 *
 * @param color 发光颜色(取自 MaterialTheme.colorScheme.primary/secondary/tertiary/error)
 * @param cornerRadius 控件圆角,影响发光外缘形状
 * @param blurRadius 模糊半径 4-24dp 为佳
 * @param spreadRadius 向外扩散半径 0-4dp
 */
fun Modifier.neonGlow(
    color: Color,
    cornerRadius: Dp = 16.dp,
    blurRadius: Dp = 20.dp,
    spreadRadius: Dp = 0.dp,
): Modifier = composed {
    val density = LocalDensity.current
    val blurPx = with(density) { blurRadius.toPx() }
    val spreadPx = with(density) { spreadRadius.toPx() }
    val cornerPx = with(density) { cornerRadius.toPx() }
    val paint = remember(color, blurPx, spreadPx, cornerPx) {
        android.graphics.Paint().apply {
            this.color = color.toArgb()
            this.maskFilter = android.graphics.BlurMaskFilter(
                blurPx,
                android.graphics.BlurMaskFilter.Blur.NORMAL,
            )
            this.style = android.graphics.Paint.Style.FILL
        }
    }
    drawBehind {
        drawIntoCanvas { canvas ->
            val w = size.width
            val h = size.height
            // 圆角矩形外扩
            val r = cornerPx + spreadPx
            canvas.nativeCanvas.drawRoundRect(
                -spreadPx,
                -spreadPx,
                w + spreadPx,
                h + spreadPx,
                r,
                r,
                paint,
            )
        }
    }
}
