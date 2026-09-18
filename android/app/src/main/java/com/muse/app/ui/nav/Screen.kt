// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Screen — 路由表
// Phase D 双 Tab 入口(Chat / Personas) + Settings 进 NavHost 但不在 bottom bar
// 2026-09-12 Product X 1:1: +Splash +Onboarding +Contact(进入 bottom bar 3 Tab)

package com.muse.app.ui.nav

sealed class Screen(val route: String) {
    data object Splash : Screen("splash")
    data object Onboarding : Screen("onboarding")
    data object Chat : Screen("chat")
    data object Personas : Screen("personas")
    data object Contact : Screen("contact")
    data object Settings : Screen("settings")
    /**
     * Auth 入口(login 屏)
     * route "login" 与 feature/settings/SettingsNav.kt 内的 "login" composable 对齐
     */
    data object Auth : Screen("login")
}
