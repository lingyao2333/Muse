// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Muse Compose 主题入口 (Product X 1:1 还原)
// 30+ M3 role 双套完整;WindowCompat 状态栏/导航栏前景跟随;支持 dynamicColor opt-in

package com.muse.app.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val LightColors = lightColorScheme(
    primary                  = md_theme_light_primary,
    onPrimary                = md_theme_light_onPrimary,
    primaryContainer         = md_theme_light_primaryContainer,
    onPrimaryContainer       = md_theme_light_onPrimaryContainer,
    inversePrimary           = md_theme_light_inversePrimary,
    secondary                = md_theme_light_secondary,
    onSecondary              = md_theme_light_onSecondary,
    secondaryContainer       = md_theme_light_secondaryContainer,
    onSecondaryContainer     = md_theme_light_onSecondaryContainer,
    tertiary                 = md_theme_light_tertiary,
    onTertiary               = md_theme_light_onTertiary,
    tertiaryContainer        = md_theme_light_tertiaryContainer,
    onTertiaryContainer      = md_theme_light_onTertiaryContainer,
    background               = md_theme_light_background,
    onBackground             = md_theme_light_onBackground,
    surface                  = md_theme_light_surface,
    onSurface                = md_theme_light_onSurface,
    surfaceVariant           = md_theme_light_surfaceVariant,
    onSurfaceVariant         = md_theme_light_onSurfaceVariant,
    surfaceTint              = md_theme_light_surfaceTint,
    inverseSurface           = md_theme_light_inverseSurface,
    inverseOnSurface         = md_theme_light_inverseOnSurface,
    error                    = md_theme_light_error,
    onError                  = md_theme_light_onError,
    errorContainer           = md_theme_light_errorContainer,
    onErrorContainer         = md_theme_light_onErrorContainer,
    outline                  = md_theme_light_outline,
    outlineVariant           = md_theme_light_outlineVariant,
    scrim                    = md_theme_light_scrim,
    surfaceBright                = md_theme_light_surfaceBright,
    surfaceDim                   = md_theme_light_surfaceDim,
    surfaceContainerLowest       = md_theme_light_surfaceContainerLowest,
    surfaceContainerLow          = md_theme_light_surfaceContainerLow,
    surfaceContainer             = md_theme_light_surfaceContainer,
    surfaceContainerHigh         = md_theme_light_surfaceContainerHigh,
    surfaceContainerHighest      = md_theme_light_surfaceContainerHighest,
)

private val DarkColors = darkColorScheme(
    primary                  = md_theme_dark_primary,
    onPrimary                = md_theme_dark_onPrimary,
    primaryContainer         = md_theme_dark_primaryContainer,
    onPrimaryContainer       = md_theme_dark_onPrimaryContainer,
    inversePrimary           = md_theme_dark_inversePrimary,
    secondary                = md_theme_dark_secondary,
    onSecondary              = md_theme_dark_onSecondary,
    secondaryContainer       = md_theme_dark_secondaryContainer,
    onSecondaryContainer     = md_theme_dark_onSecondaryContainer,
    tertiary                 = md_theme_dark_tertiary,
    onTertiary               = md_theme_dark_onTertiary,
    tertiaryContainer        = md_theme_dark_tertiaryContainer,
    onTertiaryContainer      = md_theme_dark_onTertiaryContainer,
    background               = md_theme_dark_background,
    onBackground             = md_theme_dark_onBackground,
    surface                  = md_theme_dark_surface,
    onSurface                = md_theme_dark_onSurface,
    surfaceVariant           = md_theme_dark_surfaceVariant,
    onSurfaceVariant         = md_theme_dark_onSurfaceVariant,
    surfaceTint              = md_theme_dark_surfaceTint,
    inverseSurface           = md_theme_dark_inverseSurface,
    inverseOnSurface         = md_theme_dark_inverseOnSurface,
    error                    = md_theme_dark_error,
    onError                  = md_theme_dark_onError,
    errorContainer           = md_theme_dark_errorContainer,
    onErrorContainer         = md_theme_dark_onErrorContainer,
    outline                  = md_theme_dark_outline,
    outlineVariant           = md_theme_dark_outlineVariant,
    scrim                    = md_theme_dark_scrim,
    surfaceBright                = md_theme_dark_surfaceBright,
    surfaceDim                   = md_theme_dark_surfaceDim,
    surfaceContainerLowest       = md_theme_dark_surfaceContainerLowest,
    surfaceContainerLow          = md_theme_dark_surfaceContainerLow,
    surfaceContainer             = md_theme_dark_surfaceContainer,
    surfaceContainerHigh         = md_theme_dark_surfaceContainerHigh,
    surfaceContainerHighest      = md_theme_dark_surfaceContainerHighest,
)

/**
 * MuseTheme — App 唯一主题入口
 *
 * @param darkTheme 跟随系统 (默认 isSystemInDarkTheme)
 * @param dynamicColor opt-in Material You 动态色 (默认 false, 品牌色胜出)
 * @param shapes M3 5 档圆角 (从 Shape.kt)
 * @param content @Composable 内容
 */
@Composable
fun MuseTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    shapes: Shapes = MuseShapes,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> DarkColors
        else -> LightColors
    }

    // 同步状态栏 / 导航栏前景色
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = Color.Transparent.toArgb()
            window.navigationBarColor = Color.Transparent.toArgb()
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = MuseTypography,
        shapes = shapes,
        content = content,
    )
}
