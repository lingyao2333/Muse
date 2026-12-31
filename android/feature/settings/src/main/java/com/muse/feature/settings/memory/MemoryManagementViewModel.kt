// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemoryManagementViewModel — 记忆 4.1 用户记忆管理 + 4.2 人格画像编辑

package com.muse.feature.settings.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.memory.repo.MemoryRepository
import com.muse.memory.repo.MemoryScope
import com.muse.memory.repo.PersonaProfile
import com.muse.memory.repo.PersonaProfileStore
import com.muse.persona.PersonaEngine
import com.muse.persona.PersonaState
import com.muse.protocol.MemoryItem
import com.muse.protocol.PersonaType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MemoryManagementViewModel @Inject constructor(
    private val memoryRepository: MemoryRepository,
    private val profileStore: PersonaProfileStore,
    private val personaEngine: PersonaEngine,
) : ViewModel() {

    val activeType: StateFlow<PersonaType> = personaEngine.observe()
        .map { (it as? PersonaState.Active)?.persona?.type ?: PersonaType.MASTER }
        .stateIn(viewModelScope, SharingStarted.Eagerly, PersonaType.MASTER)

    /** 当前人格命名空间的记忆(已解密) */
    val memories: StateFlow<List<MemoryItem>> = activeType
        .flatMapLatest { type -> memoryRepository.observeByPersona(MemoryScope.personaId(type)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _profile = MutableStateFlow(PersonaProfile())
    val profile: StateFlow<PersonaProfile> = _profile.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        viewModelScope.launch {
            activeType.collect { type ->
                _profile.value = runCatching { profileStore.load(type) }.getOrDefault(PersonaProfile())
            }
        }
    }

    fun delete(item: MemoryItem) {
        viewModelScope.launch {
            val ok = runCatching { memoryRepository.delete(item.personaId, item.key) }.getOrDefault(false)
            _message.value = if (ok) "✓ 已删除" else "✗ 删除失败"
        }
    }

    fun edit(item: MemoryItem, newValue: String, newSalience: Float) {
        viewModelScope.launch {
            val ok = runCatching {
                memoryRepository.edit(
                    personaId = item.personaId,
                    key = item.key,
                    newValue = newValue,
                    newSalience = newSalience.coerceIn(0f, 1f),
                )
            }.getOrDefault(false)
            _message.value = if (ok) "✓ 已保存" else "✗ 保存失败"
        }
    }

    fun clearAll() {
        viewModelScope.launch {
            // 2026-12-24:清空记忆保留人格画像(profile.*),避免误删用户确认过的画像
            val n = runCatching {
                memoryRepository.clearAll(MemoryScope.personaId(activeType.value), keepProfile = true)
            }.getOrDefault(0)
            _message.value = "✓ 已清空 $n 条记忆(保留人格画像)"
        }
    }

    fun saveProfile(style: String, preferences: String, boundaries: String) {
        viewModelScope.launch {
            val p = PersonaProfile(style = style, preferences = preferences, boundaries = boundaries)
            runCatching { profileStore.save(activeType.value, p) }
                .onSuccess {
                    _profile.value = p
                    _message.value = "✓ 人格画像已保存"
                }
                .onFailure { _message.value = "✗ 保存失败: ${it.message}" }
        }
    }

    fun consumeMessage() {
        _message.value = null
    }
}
