// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PersonaState — 人格引擎对外状态
// 用于 ViewModel/UI 观察当前活跃人格,避免直接读 StateFlow<Persona>

package com.muse.persona

import com.muse.protocol.Persona

/**
 * 人格引擎状态
 *
 * 三态机:Loading → Active | Error
 * - Loading:引擎未初始化或初始化中
 * - Active:有当前活跃人格
 * - Error:初始化失败(数据库不可用等)
 */
sealed interface PersonaState {

    /** 引擎启动中,尚未读取到当前人格 */
    data object Loading : PersonaState

    /** 有当前活跃人格 */
    data class Active(val persona: Persona) : PersonaState

    /** 引擎错误(通常不可恢复,需重启 App) */
    data class Error(val message: String) : PersonaState
}
