// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SplashNav — 启动屏 NavGraph 扩展函数

package com.muse.feature.splash.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.muse.feature.splash.SplashScreen

fun NavGraphBuilder.splashScreen(
    onNavigateToChat: () -> Unit,
    onNavigateToOnboarding: () -> Unit,
    onNavigateToLogin: () -> Unit,
    onNavigateToMnemonicBackup: () -> Unit = {},
    onNavigateToMnemonicRestore: () -> Unit = {},
) {
    composable("splash") {
        SplashScreen(
            onNavigateToChat = onNavigateToChat,
            onNavigateToOnboarding = onNavigateToOnboarding,
            onNavigateToLogin = onNavigateToLogin,
            onNavigateToMnemonicBackup = onNavigateToMnemonicBackup,
            onNavigateToMnemonicRestore = onNavigateToMnemonicRestore,
        )
    }
}
