// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseNavGraph — Navigation Compose (Product X 1:1 2026-09-12 升级)
//
// 启动流程:
//   Splash (3s)
//     ├─ 已登录 (AuthSessionStore.peekLastResponse() != null) → Chat
//     └─ 未登录 → Onboarding
//           ├─ 第 3 步"创建新账户" → login (注册态)
//           └─ 第 3 步"已有账户恢复" → mnemonic_restore
//
// Bottom Bar 3 Tab:对话 / 人格 / AI 朋友
// Settings:hidden route,通过 ChatScreen 顶部 menu 进

package com.muse.app.ui.nav

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.muse.crypto.AuthSessionStore
import com.muse.app.ui.inference.InferenceStatusScreen
import com.muse.feature.chat.navigation.chatScreen
import com.muse.feature.contact.navigation.contactScreen
import com.muse.feature.onboarding.navigation.onboardingScreen
import com.muse.feature.persona.navigation.personaScreen
import com.muse.feature.settings.navigation.settingsScreen
import com.muse.feature.splash.navigation.splashScreen
import com.muse.feature.sync.api.AuthSession
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

private data class BottomTab(
    val screen: Screen,
    val label: String,
    val icon: ImageVector,
)

private val bottomTabs = listOf(
    BottomTab(Screen.Chat, "对话", Icons.Outlined.Chat),
    BottomTab(Screen.Personas, "人格", Icons.Outlined.Person),
    BottomTab(Screen.Contact, "AI 朋友", Icons.Outlined.AutoAwesome),
)

@HiltViewModel
class StartRouteVm @Inject constructor(
    val authSessionStore: AuthSessionStore,
    val authSession: AuthSession,
) : androidx.lifecycle.ViewModel()

@Composable
fun MuseNavGraph(
    navController: NavHostController = rememberNavController(),
) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val startRouteVm: StartRouteVm = hiltViewModel()
    val startDestination = remember {
        // 启动始终走 Splash;SplashScreen 内部判定登录态再跳
        Screen.Splash.route
    }

    // 运行期监听 AuthSession.state — token 变空 + 当前不在 login 路由 → 跳 login
    val sessionState by startRouteVm.authSession.state.collectAsState()
    LaunchedEffect(sessionState.accessToken) {
        val tokenEmpty = sessionState.accessToken.isBlank()
        // Sprint 50:splash 自己负责按登录态导航,监听器不抢;仅在主流程区域才兜底跳 login
        val notInAuth = currentRoute != Screen.Auth.route && currentRoute != Screen.Splash.route
        if (tokenEmpty && notInAuth) {
            navController.navigate(Screen.Auth.route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    inclusive = true
                    saveState = false
                }
                launchSingleTop = true
            }
        }
    }

    Scaffold(
        bottomBar = {
            if (currentRoute in listOf(Screen.Chat.route, Screen.Personas.route, Screen.Contact.route)) {
                NavigationBar {
                    bottomTabs.forEach { tab ->
                        NavigationBarItem(
                            selected = currentRoute == tab.screen.route,
                            onClick = {
                                navController.navigate(tab.screen.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.padding(padding),
        ) {
            // 启动屏
        splashScreen(
            onNavigateToChat = {
                navController.navigate(Screen.Chat.route) {
                    popUpTo(Screen.Splash.route) { inclusive = true }
                }
            },
            onNavigateToOnboarding = {
                navController.navigate(Screen.Onboarding.route) {
                    popUpTo(Screen.Splash.route) { inclusive = true }
                }
            },
            onNavigateToLogin = {
                navController.navigate(Screen.Auth.route) {
                    popUpTo(Screen.Splash.route) { inclusive = true }
                }
            },
            onNavigateToMnemonicBackup = {
                navController.navigate("mnemonic_backup") {
                    popUpTo(Screen.Splash.route) { inclusive = true }
                }
            },
            onNavigateToMnemonicRestore = {
                navController.navigate("mnemonic_restore") {
                    popUpTo(Screen.Splash.route) { inclusive = true }
                }
            },
        )
            // 引导页
            onboardingScreen(
                onComplete = { goToRegister ->
                    if (goToRegister) {
                        navController.navigate(Screen.Auth.route) {
                            popUpTo(Screen.Onboarding.route) { inclusive = true }
                        }
                    } else {
                        // 走 mnemonic_restore 路由
                        navController.navigate("mnemonic_restore") {
                            popUpTo(Screen.Onboarding.route) { inclusive = true }
                        }
                    }
                },
                onSkip = {
                    navController.navigate(Screen.Auth.route) {
                        popUpTo(Screen.Onboarding.route) { inclusive = true }
                    }
                },
            )
            // 主 Tab 1:对话
            chatScreen(
                onOpenPersonaSwitch = { navController.navigate(Screen.Personas.route) },
                onOpenAuth = { navController.navigate(Screen.Auth.route) },
                onOpenSettings = { navController.navigate(Screen.Settings.route) },
            )
            // 主 Tab 2:人格管理
            personaScreen()
            // 主 Tab 3:AI 朋友
            contactScreen()
            // Settings (hidden route)
            settingsScreen(
                navController = navController,
                onNavigateToMain = {
                    navController.navigate(Screen.Chat.route) {
                        popUpTo(navController.graph.findStartDestination().id) {
                            inclusive = false
                            saveState = false
                        }
                            launchSingleTop = true
                    }
                },
            )
            // 2026-09-28: 鸿元基座推理状态页(设置 → "基座 SDK"行进入)
            composable("inference_status") {
                InferenceStatusScreen(onBack = { navController.popBackStack() })
            }
        }
    }
}
