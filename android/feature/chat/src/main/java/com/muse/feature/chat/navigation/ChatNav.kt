// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ChatNav — Chat Screen 注册到 NavGraph 的扩展函数
//
// 遗留 1(2026-09-10): 加 onOpenAuth 参数 — ChatScreen 顶部 menu 加"账户"项
// 跳到 Screen.Auth(实际是 login 子路由),让已登录用户可触发重新 backup / 切换账户

package com.muse.feature.chat.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.muse.feature.chat.ChatScreen

/**
 * 注册 chat 路由
 *
 * app 模块的 MuseNavGraph 调用此扩展,把 ChatScreen 挂到 NavHost
 *
 * @param onOpenPersonaSwitch 顶部"切换人格" menu → Screen.Personas
 * @param onOpenAuth 顶部"账户" menu → Screen.Auth(login 屏,可重置 / 重新 backup)
 */
fun NavGraphBuilder.chatScreen(
    onOpenPersonaSwitch: () -> Unit = {},
    onOpenAuth: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    composable("chat") {
        ChatScreen(
            onOpenPersonaSwitch = onOpenPersonaSwitch,
            onOpenAuth = onOpenAuth,
            onOpenSettings = onOpenSettings,
        )
    }
}
