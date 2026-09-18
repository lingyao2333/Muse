// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Muse 主题色板 — Compose Color (Product X 1:1 还原)
// 品牌源色 2 行:深空紫 #8B5CF6 + 科技青 #06B6D4
// 其余 30+ M3 role 按 tonal palette T10/T20/T30/T40/T80/T90 机械派生

package com.muse.app.ui.theme

import androidx.compose.ui.graphics.Color

// ─────────────────────────────────────────────────────────────
// 品牌源色 (Brand seed colors) — 唯一手挑的 4 行
// ─────────────────────────────────────────────────────────────
internal val MuseSeedPrimary = Color(0xFF8B5CF6)   // deep-space purple
internal val MuseSeedSecondary = Color(0xFF06B6D4) // tech cyan
internal val MuseSeedTertiary = Color(0xFFEC4899)  // neon pink accent
internal val MuseSeedError = Color(0xFFEF4444)     // Tailwind red-500

// ─────────────────────────────────────────────────────────────
// Light scheme (M3 tonal palette T-key = primary)
// ─────────────────────────────────────────────────────────────
val md_theme_light_primary               = Color(0xFF6D28D9) // T40
val md_theme_light_onPrimary             = Color(0xFFFFFFFF)
val md_theme_light_primaryContainer      = Color(0xFFE9D5FF) // T90
val md_theme_light_onPrimaryContainer    = Color(0xFF2E1065) // T10
val md_theme_light_inversePrimary        = Color(0xFFD0BCFF) // T80

val md_theme_light_secondary             = Color(0xFF0891B2) // T40 cyan
val md_theme_light_onSecondary           = Color(0xFFFFFFFF)
val md_theme_light_secondaryContainer    = Color(0xFFCFFAFE) // T90 cyan
val md_theme_light_onSecondaryContainer  = Color(0xFF083344) // T10 cyan

val md_theme_light_tertiary              = Color(0xFFBE185D) // pink T40
val md_theme_light_onTertiary            = Color(0xFFFFFFFF)
val md_theme_light_tertiaryContainer     = Color(0xFFFCE7F3) // T90 pink
val md_theme_light_onTertiaryContainer   = Color(0xFF500724) // T10 pink

val md_theme_light_error                 = Color(0xFFB91C1C)
val md_theme_light_onError               = Color(0xFFFFFFFF)
val md_theme_light_errorContainer        = Color(0xFFFEE2E2)
val md_theme_light_onErrorContainer      = Color(0xFF7F1D1D)

val md_theme_light_background            = Color(0xFFFDFCFF)
val md_theme_light_onBackground          = Color(0xFF1C1B1F)
val md_theme_light_surface               = Color(0xFFFDFCFF)
val md_theme_light_onSurface             = Color(0xFF1C1B1F)
val md_theme_light_surfaceVariant        = Color(0xFFE7E0EC)
val md_theme_light_onSurfaceVariant      = Color(0xFF49454F)
val md_theme_light_surfaceTint           = md_theme_light_primary
val md_theme_light_inverseSurface        = Color(0xFF313033)
val md_theme_light_inverseOnSurface      = Color(0xFFF4EFF4)

val md_theme_light_outline               = Color(0xFF79747E)
val md_theme_light_outlineVariant        = Color(0xFFCAC4D0)
val md_theme_light_scrim                 = Color(0xFF000000)

// M3 1.4+ 新增的 6 个 surfaceContainer* 角色
val md_theme_light_surfaceBright                = Color(0xFFFDFCFF)
val md_theme_light_surfaceDim                   = Color(0xFFDED8E1)
val md_theme_light_surfaceContainerLowest       = Color(0xFFFFFFFF)
val md_theme_light_surfaceContainerLow          = Color(0xFFF7F2FA)
val md_theme_light_surfaceContainer             = Color(0xFFF3EDF7)
val md_theme_light_surfaceContainerHigh         = Color(0xFFEDE7F1)
val md_theme_light_surfaceContainerHighest      = Color(0xFFE7E1EC)

// ─────────────────────────────────────────────────────────────
// Dark scheme (暗 BG #141218, 亮 primary T80 #D0BCFF)
// ─────────────────────────────────────────────────────────────
val md_theme_dark_primary                = Color(0xFFD0BCFF) // T80
val md_theme_dark_onPrimary              = Color(0xFF381E72) // T20
val md_theme_dark_primaryContainer       = Color(0xFF4F378B) // T30
val md_theme_dark_onPrimaryContainer     = Color(0xFFEADDFF) // T90
val md_theme_dark_inversePrimary         = Color(0xFF6D28D9)

val md_theme_dark_secondary              = Color(0xFF67E8F9) // cyan-300 bright
val md_theme_dark_onSecondary            = Color(0xFF083344)
val md_theme_dark_secondaryContainer     = Color(0xFF155E75)
val md_theme_dark_onSecondaryContainer   = Color(0xFFCFFAFE)

val md_theme_dark_tertiary               = Color(0xFFF9A8D4) // pink bright
val md_theme_dark_onTertiary             = Color(0xFF500724)
val md_theme_dark_tertiaryContainer      = Color(0xFF831843)
val md_theme_dark_onTertiaryContainer    = Color(0xFFFCE7F3)

val md_theme_dark_error                  = Color(0xFFFCA5A5)
val md_theme_dark_onError                = Color(0xFF7F1D1D)
val md_theme_dark_errorContainer         = Color(0xFF991B1B)
val md_theme_dark_onErrorContainer       = Color(0xFFFEE2E2)

val md_theme_dark_background             = Color(0xFF141218) // near-black w/ purple cast
val md_theme_dark_onBackground           = Color(0xFFE6E1E5)
val md_theme_dark_surface                = Color(0xFF141218)
val md_theme_dark_onSurface              = Color(0xFFE6E1E5)
val md_theme_dark_surfaceVariant         = Color(0xFF49454F)
val md_theme_dark_onSurfaceVariant       = Color(0xFFCAC4D0)
val md_theme_dark_surfaceTint            = md_theme_dark_primary
val md_theme_dark_inverseSurface         = Color(0xFFE6E1E5)
val md_theme_dark_inverseOnSurface       = Color(0xFF313033)

val md_theme_dark_outline                = Color(0xFF938F99)
val md_theme_dark_outlineVariant         = Color(0xFF49454F)
val md_theme_dark_scrim                  = Color(0xFF000000)

val md_theme_dark_surfaceBright                = Color(0xFF3B383E)
val md_theme_dark_surfaceDim                   = Color(0xFF141218)
val md_theme_dark_surfaceContainerLowest       = Color(0xFF0F0D13)
val md_theme_dark_surfaceContainerLow          = Color(0xFF1C1B1F)
val md_theme_dark_surfaceContainer             = Color(0xFF201F23)
val md_theme_dark_surfaceContainerHigh         = Color(0xFF2B292D)
val md_theme_dark_surfaceContainerHighest      = Color(0xFF36343B)
