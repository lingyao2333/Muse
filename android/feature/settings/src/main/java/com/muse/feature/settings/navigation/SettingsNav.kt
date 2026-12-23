// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SettingsNav — Settings Screen 注册到 NavGraph 的扩展函数
// M4.5-B: 加 login / mnemonic restore destination,backup 屏通过 LoginScreen.onNavigateToMnemonic 链式触发
// Q 步(2026-09-10):首启动强制 backup 流程接入 navigation
//   - LoginScreen 成功后 → AuthSessionStore.setLastResponse(resp) 暂存 → navigate("mnemonic_backup")
//   - MnemonicBackupScreen 完成 backup → onNavigateToMain 跳 chat(不再回 login)
//   - onNavigateToMain 由 MuseNavGraph 注入
// 遗留 3(2026-09-10):LoginService 拆出 AuthSessionStore,本文件从 AuthSessionStoreHolderVm 借壳

package com.muse.feature.settings.navigation

import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.muse.crypto.AuthSessionStore
import com.muse.crypto.LoginResponse
import com.muse.feature.settings.LoginScreen
import com.muse.feature.settings.LoginViewModel
import com.muse.feature.settings.MnemonicBackupScreen
import com.muse.feature.settings.MnemonicBackupViewModel
import com.muse.feature.settings.MnemonicRestoreScreen
import com.muse.feature.settings.MnemonicRestoreViewModel
import com.muse.feature.settings.SettingsScreen
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

fun NavGraphBuilder.settingsScreen(
    navController: NavHostController,
    onNavigateToMain: () -> Unit = {},
) {
    composable("settings") {
        SettingsScreen(
            onNavigateToLogin = { navController.navigate("login") },
            // Sprint 27.15: 加 Cloud Sync + Self Reflection 入口
            onNavigateToCloudSync = { navController.navigate("cloud_sync") },
            onNavigateToSelfReflection = { navController.navigate("self_reflection") },
            // Sprint 41: AI 模型设置(本地模型 + 远程配置)
            onNavigateToModelSettings = { navController.navigate("model_settings") },
            // 2026-09-28: 鸿元基座推理状态页(destination 在 :app MuseNavGraph 注册)
            onNavigateToInferenceStatus = { navController.navigate("inference_status") },
            // 2026-12-23(B4): RSI 建议审阅屏
            onNavigateToRsiSuggestions = { navController.navigate("rsi_suggestions") },
            // 2026-12-23(记忆 4.1/4.2): 记忆管理 + 人格画像
            onNavigateToMemoryManagement = { navController.navigate("memory_management") },
        )
    }
    composable("login") {
        val vm: LoginViewModel = hiltViewModel()
        LoginScreen(
            viewModel = vm,
            onNavigateToMnemonic = { _ ->
                // AuthSessionStore 内部已 setLastResponse(resp)(LoginViewModel.submit() 负责),
                // 这里只 navigate
                navController.navigate("mnemonic_backup")
            },
        )
    }
    composable("mnemonic_backup") {
        val vm: MnemonicBackupViewModel = hiltViewModel()
        // 遗留 3(2026-09-10):通过 AuthSessionStoreHolderVm 借壳取 AuthSessionStore
        val authSessionStore: AuthSessionStore = hiltViewModel<AuthSessionStoreHolderVm>().authSessionStore
        val resp = authSessionStore.consumeLastResponse() ?: LoginResponse("", "", "", "", 0)
        MnemonicBackupScreen(
            viewModel = vm,
            loginResponse = resp,
            onBackupCompleted = {
                // **Q 步**:backup 完成 → 跳 main(chat),不再回 login
                onNavigateToMain()
            },
        )
    }
    composable("mnemonic_restore") {
        val vm: MnemonicRestoreViewModel = hiltViewModel()
        MnemonicRestoreScreen(
            viewModel = vm,
            onCompleted = { navController.popBackStack() },
        )
    }
    // Sprint 27.15: 云端同步 + 自反思 UI
    composable("cloud_sync") {
        com.muse.feature.settings.cloud.CloudSyncScreen(
            onNavigateBack = { navController.popBackStack() },
        )
    }
    composable("self_reflection") {
        com.muse.feature.settings.reflection.SelfReflectionScreen(
            onNavigateBack = { navController.popBackStack() },
        )
    }
    // Sprint 41: AI 模型设置
    composable("model_settings") {
        com.muse.feature.settings.model.ModelSettingsScreen(
            onNavigateBack = { navController.popBackStack() },
        )
    }
    // 2026-12-23(B4): RSI 建议审阅
    composable("rsi_suggestions") {
        com.muse.feature.settings.rsi.RsiSuggestionsScreen(
            onNavigateBack = { navController.popBackStack() },
        )
    }
    // 2026-12-23(记忆 4.1/4.2): 记忆管理 + 人格画像
    composable("memory_management") {
        com.muse.feature.settings.memory.MemoryManagementScreen(
            onNavigateBack = { navController.popBackStack() },
        )
    }
}

/**
 * 遗留 3(2026-09-10): 借 @HiltViewModel 取 @Singleton AuthSessionStore
 */
@HiltViewModel
class AuthSessionStoreHolderVm @Inject constructor(
    val authSessionStore: AuthSessionStore,
) : androidx.lifecycle.ViewModel()
