// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// AuthSession — 当前 Muse App 登录态缓存(StateFlow + 持久化)
//
// J 步(2026-09-10): 增加持久化 + 启动恢复
//   - 注入 AuthSessionPersistence
//   - `bootstrap()`:App 启动时调,从 EncryptedSharedPreferences 读出 State 注入 StateFlow
//   - `update(state)`:写 StateFlow + debounce 500ms 写盘(避免高频写)
//   - `signOut()`:同步清空 StateFlow + 立即写盘清空 prefs
//
// A 步(2026-09-10): 由 LoginViewModel.submit() 成功后调 `update(state)` 写入
//   (补齐 Q 步遗留 — AuthSession 全仓 0 caller)
//
// 生命周期:
//   - MuseApp.onCreate() → authSession.bootstrap()(读 prefs → StateFlow)
//   - LoginScreen submit → authSession.update(state)(立即写 StateFlow,debounce 写 prefs)
//   - SignOut / 401 不可 refresh → authSession.signOut()(同步清)
//
// 设计取舍:
//   - **没把 AuthInterceptor 改成 StateFlow 监听**:AuthInterceptor 用 `state.value` 同步读,
//     这是必要性能(每 HTTP 请求调一次)。state 是热数据,不需要 reactive 订阅
//   - **debounce 500ms 写盘**:每次 update 都写盘会高频 IO(J 步 D.1 401 refresh 也会触发 update),
//     debounce 合并连续更新,token 真落到磁盘

package com.muse.feature.sync.api

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthSession @Inject constructor(
    private val persistence: AuthSessionPersistence,
) {

    companion object {
        private const val TAG = "AuthSession"
        private const val DEBOUNCE_WRITE_MS = 500L
    }

    data class State(
        val accessToken: String = "",
        val refreshToken: String = "",
        val userId: String = "",
        val deviceId: String = "",
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** debounce 写盘 coroutine(独立 scope,不绑 lifecycle — App 全程可用) */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var debounceJob: Job? = null

    /**
     * J 步:App 启动时调一次,从 EncryptedSharedPreferences 读出 State 注入 StateFlow
     */
    fun bootstrap() {
        val loaded = persistence.read()
        if (loaded.accessToken.isNotBlank()) {
            _state.value = loaded
            Log.i(TAG, "bootstrap: restored user=${loaded.userId.take(8)}...")
        } else {
            Log.i(TAG, "bootstrap: no persisted session, starting EMPTY")
        }
    }

    /**
     * 更新 State(供 LoginViewModel.submit() 成功 / AuthInterceptor refresh 成功 / 其他 token 更新场景)
     */
    fun update(state: State) {
        _state.value = state
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(DEBOUNCE_WRITE_MS)
            persistence.write(state)
        }
    }

    /**
     * 只更新 access_token(供 D 步 AuthInterceptor 401 → refresh 成功后调)
     */
    fun updateAccessToken(token: String) {
        update(_state.value.copy(accessToken = token))
    }

    fun isLoggedIn(): Boolean = _state.value.accessToken.isNotBlank()

    /**
     * J 步:同步清空(供 signOut / 401 refresh_token 过期场景)
     */
    fun signOut() {
        debounceJob?.cancel()
        _state.value = State()
        persistence.clear()
        Log.i(TAG, "signOut: cleared")
    }
}
