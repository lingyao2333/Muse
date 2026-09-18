// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ContactNav — 好友档案屏接入 NavGraph 的扩展函数
// 2026-09-12 Product X 1:1 还原时新增,之前 ContactListScreen 没接 NavGraph

package com.muse.feature.contact.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.muse.feature.contact.ContactListScreen

fun NavGraphBuilder.contactScreen() {
    composable("contact") {
        ContactListScreen()
    }
}
