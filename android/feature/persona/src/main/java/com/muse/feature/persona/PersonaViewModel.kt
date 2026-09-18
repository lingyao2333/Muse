// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PersonaViewModel — 人格管理屏 ViewModel
//
// 设计要点(SPEC §5):
//   - 禁止静默漂移:requestSwitch → 弹确认 → confirmSwitch(显式 confirmed=true)
//   - PRIVATE 禁云:AlertDialog 内显式警告

package com.muse.feature.persona

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.memory.repo.PersonaRepository
import com.muse.persona.PersonaEngine
import com.muse.persona.PersonaState
import com.muse.protocol.Persona
import com.muse.protocol.PersonaType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class PersonaViewModel @Inject constructor(
    private val personaRepository: PersonaRepository,
    private val personaEngine: PersonaEngine,
) : ViewModel() {

    // ===== 状态 =====

    val personaState: StateFlow<PersonaState> = personaEngine.observe()

    /** 当前活跃 persona 快照(便于 UI 高亮;Loading 时为 null) */
    val activePersona: StateFlow<Persona?> = personaState
        .map { (it as? PersonaState.Active)?.persona }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** 所有人格列表(从 PersonaRepository 订阅) */
    val personas: StateFlow<List<Persona>> = personaRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 待确认的切换(AlertDialog 显示中) */
    private val _pendingSwitch = MutableStateFlow<PendingSwitch?>(null)
    val pendingSwitch: StateFlow<PendingSwitch?> = _pendingSwitch.asStateFlow()

    /** 子人格创建对话框显示标志 */
    private val _showCreateChildDialog = MutableStateFlow(false)
    val showCreateChildDialog: StateFlow<Boolean> = _showCreateChildDialog.asStateFlow()

    /** 错误展示 */
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    init {
        viewModelScope.launch {
            personaEngine.ensureInitialized()
        }
    }

    // ===== 用户事件 =====

    /**
     * 用户点人格卡片 → 设置 pendingSwitch 让 AlertDialog 显示
     *
     * 不直接切换;确认后才切(SPEC §5 禁止静默漂移)
     */
    fun requestSwitch(persona: Persona) {
        if (activePersona.value?.id == persona.id) return  // 同一目标不处理
        _pendingSwitch.value = PendingSwitch(persona)
    }

    /** 用户在 AlertDialog 确认 → 实际切换 */
    fun confirmSwitch() {
        val pending = _pendingSwitch.value ?: return
        _pendingSwitch.value = null
        viewModelScope.launch {
            val result = personaEngine.switchTo(
                target = pending.target.type,
                confirmed = true,
                cloudEnabled = false,
            )
            _error.value = result.exceptionOrNull()?.message
        }
    }

    fun cancelSwitch() {
        _pendingSwitch.value = null
    }

    /** 创建子人格(WORK/LIFE/PRIVATE 三选一) */
    fun requestCreateChild() {
        _showCreateChildDialog.value = true
    }

    fun dismissCreateChild() {
        _showCreateChildDialog.value = false
    }

    fun createChild(type: PersonaType, name: String?) {
        _showCreateChildDialog.value = false
        viewModelScope.launch {
            val result = personaEngine.createPersona(type = type, name = name)
            _error.value = result.exceptionOrNull()?.message
        }
    }

    fun dismissError() {
        _error.value = null
    }
}

/**
 * 待确认的切换(传给 AlertDialog 显示)
 */
data class PendingSwitch(val target: Persona)
