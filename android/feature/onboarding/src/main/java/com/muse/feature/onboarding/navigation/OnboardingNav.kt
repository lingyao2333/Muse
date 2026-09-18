// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// OnboardingNav — 引导页 NavGraph 扩展函数

package com.muse.feature.onboarding.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.muse.feature.onboarding.OnboardingScreen

fun NavGraphBuilder.onboardingScreen(
    onComplete: (goToRegister: Boolean) -> Unit,
    onSkip: () -> Unit,
) {
    composable("onboarding") {
        OnboardingScreen(
            onComplete = onComplete,
            onSkip = onSkip,
        )
    }
}
