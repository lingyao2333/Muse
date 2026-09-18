// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// AuthSessionStore — 进程内 LoginResponse 暂存(Q 步引入,遗留 3 完成提取)
//
// 用途:
//   - LoginService.register/login 成功后由外部 setLastResponse 暂存
//   - SettingsNav / MuseNavGraph 在 mnemonic_backup composable 内 consumeLastResponse
//   - MuseNavGraph 在启动时 peekLastResponse 判断是否已登录
//
// 为什么需要独立类(遗留 3,2026-09-10):
//   - 早期在 LoginService 内部持有 carrier,让 LoginService 同时承担 "HTTP 客户端" + "session 缓存"
//     两个职责,违反 SRP(Single Responsibility)
//   - 提取后:
//       - LoginService:只做 HTTP register/login(纯 stateless)
//       - AuthSessionStore:只做 LoginResponse 暂存(纯 stateful)
//   - 边界更清晰,单测可独立 mock AuthSessionStore
//
// 为什么是 @Singleton 而非 @ActivityRetainedScoped:
//   - MuseNavGraph 启动判定 startDestination 发生在 MuseNavGraph composable 顶层,
//     比 ActivityRetained 早;需要 process 内单例才能在 Activity 创建前访问
//   - 进程被杀 → 自动销毁 → token 丢失(M4 阶段可接受;M5+ 加 EncryptedSharedPreferences 持久化)
//
// 安全考虑:
//   - access_token 仅在进程内存中,其他 app 拿不到(进程隔离)
//   - 不持久化到磁盘,避免明文 token 泄漏(M5+ 接 EncryptedSharedPreferences + MasterKey)
//
// @see <a href="https://en.wikipedia.org/wiki/Single_responsibility_principle">SRP</a>

package com.muse.crypto

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Q 步(2026-09-10):跨 NavBackStackEntry 共享 LoginResponse 的载体
 * 遗留 3 完成(2026-09-10):从 LoginService 提取,职责单一
 */
@Singleton
class AuthSessionStore @Inject constructor() {

    /**
     * 最近一次成功的 LoginResponse(register/login)
     *
     * 注:仅进程内 volatile,无持久化
     */
    @Volatile
    private var lastResponse: LoginResponse? = null

    /**
     * LoginViewModel.register/login 成功后调用
     */
    fun setLastResponse(response: LoginResponse) {
        lastResponse = response
    }

    /**
     * mnemonic_backup 屏启动时调用,**清掉并返回**
     *
     * consume 语义:防止 backup 屏 reload 时拿到旧 token
     *
     * @return 最近 LoginResponse,或 null(从未登录 / 已 consume)
     */
    fun consumeLastResponse(): LoginResponse? {
        val r = lastResponse
        lastResponse = null
        return r
    }

    /**
     * 只读 peek,用于 MuseNavGraph 启动判定 startDestination:
     * - peekLastResponse() != null → 已登录 → startDestination = chat
     * - peekLastResponse() == null → 未登录 → startDestination = auth(login)
     *
     * 注意:peek 不消费,多次 peek 都拿到同一份(直到下次 setLastResponse 覆盖)
     */
    fun peekLastResponse(): LoginResponse? = lastResponse

    /**
     * 清空(M5+ 切换账户 / 退出登录时用)
     */
    fun clear() {
        lastResponse = null
    }
}
