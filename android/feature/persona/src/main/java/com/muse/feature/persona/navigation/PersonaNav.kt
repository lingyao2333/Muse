// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PersonaNav — Persona Screen 注册到 NavGraph 的扩展函数

package com.muse.feature.persona.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.muse.feature.persona.PersonaScreen

fun NavGraphBuilder.personaScreen() {
    composable("personas") {
        PersonaScreen()
    }
}
