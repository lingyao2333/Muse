// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SplashViewModel — 启动屏逻辑
// 3s delay 后根据登录态决定跳转:
//   - 已登录 → Chat
//   - 未登录 + 首次(无 backup_done 标记) → Onboarding
//   - 未登录 + 非首次 → Auth(login)

package com.muse.feature.splash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.crypto.AuthSessionStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class SplashDestination {
    Chat, Onboarding, Login, MnemonicBackup, MnemonicRestore,
}

@HiltViewModel
class SplashViewModel @Inject constructor(
    private val authSessionStore: AuthSessionStore,
    private val authSession: com.muse.feature.sync.api.AuthSession,
) : ViewModel() {

    private val _destination = MutableStateFlow<SplashDestination?>(null)
    val destination: StateFlow<SplashDestination?> = _destination.asStateFlow()

    init {
        viewModelScope.launch {
            delay(3000) // 启动屏停留 3 秒
            // Sprint 50:改用 AuthSession.isLoggedIn()(EncryptedSharedPreferences 持久化,
            // bootstrap() 已在 MuseApp.onCreate 恢复)。原 peekLastResponse() 是纯内存态,
            // 进程重启后恒为 null → 每次重启都被强制重走 onboarding+login+backup
            _destination.value = if (authSession.isLoggedIn() || authSessionStore.peekLastResponse() != null) {
                SplashDestination.Chat
            } else {
                SplashDestination.Onboarding
            }
        }
    }
}
