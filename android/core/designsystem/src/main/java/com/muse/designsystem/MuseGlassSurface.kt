// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseGlassSurface — 玻璃拟态 Surface
// API 31+ 用 RenderEffect BlurEffect 真背景模糊;
// API < 31 fallback 到半透明 surfaceColorAtElevation 容器色

package com.muse.designsystem

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 玻璃拟态容器:半透明 + (API 31+) 背景模糊
 *
 * @param modifier 外层 Modifier
 * @param cornerRadius 圆角(默认 20dp)
 * @param tint 玻璃颜色,默认 surfaceColorAtElevation(3.dp) alpha=0.65
 * @param blurRadius 模糊半径(API < 31 忽略)
 * @param content 内容
 */
@Composable
fun MuseGlassSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    tint: Color = MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp).copy(alpha = 0.65f),
    blurRadius: Dp = 20.dp,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    val base = modifier.clip(shape).background(tint)
    val withBlur = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        base.then(Modifier.graphicsLayer {
            renderEffect = BlurEffect(blurRadius.toPx(), blurRadius.toPx(), TileMode.Decal)
            clip = true
        })
    } else base
    Box(modifier = withBlur) { content() }
}

/**
 * 仅 API 31+ 用的强类型版本,显式 @RequiresApi。
 * 想在旧版本上直接编出 @Composable 调用就选这个。
 */
@RequiresApi(31)
@Composable
fun MuseGlassSurfaceApi31(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    tint: Color = MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp).copy(alpha = 0.65f),
    blurRadius: Dp = 20.dp,
    content: @Composable () -> Unit,
) {
    MuseGlassSurface(modifier, cornerRadius, tint, blurRadius, content)
}
