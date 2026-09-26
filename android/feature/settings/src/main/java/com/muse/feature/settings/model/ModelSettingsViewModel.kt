// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ModelSettingsViewModel — Sprint 42 简化:仅本地模型管理(无 BYO state)
//
// 撤销 BYO 化字段:
//   - byo: ByoConfig ✗
//   - apiKeyConfigured: Boolean ✗
//   - saveByoConfig() 方法 ✗
//   - PrivacySettingsStore + ApiKeyStore 注入 ✗
//
// Muse 端云模型透明化:
//   - 云 tier(MuseRemoteProvider)在 Muse 端无 UI 入口
//   - 登录 Muse 后 access_token 自动被 MuseRemoteProvider 读取
//   - 用户在 Settings 页**只能**管理本地 .gguf

package com.muse.feature.settings.model

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.local.LocalModelManager
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ModelSettingsUiState(
    val models: List<LocalModelManager.ModelFileInfo> = emptyList(),
    val selectedModelName: String? = null,
    val toast: String? = null,
)

@HiltViewModel
class ModelSettingsViewModel @Inject constructor(
    private val manager: LocalModelManager,
) : ViewModel() {

    private val toastFlow = MutableStateFlow<String?>(null)

    /** Sprint 53:是否允许云端(MuseCloud remote 档)参与调度 */
    val cloudEnabled = manager.cloudEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setCloudEnabled(on: Boolean) = manager.setCloudEnabled(on)

    val uiState: StateFlow<ModelSettingsUiState> = combine(
        manager.selectedModelName,
        toastFlow,
    ) { selected, toast ->
        val models = manager.listModels().map { it.copy(isSelected = it.name == selected) }
        ModelSettingsUiState(
            models = models,
            selectedModelName = selected,
            toast = toast,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ModelSettingsUiState())

    fun consumeToast() { toastFlow.value = null }

    fun selectModel(name: String) = viewModelScope.launch {
        manager.setSelectedModel(name)
        toastFlow.value = "✓ 已选中 $name"
    }

    fun deleteModel(name: String) = viewModelScope.launch {
        manager.deleteModel(name)
            .onSuccess { toastFlow.value = "✓ 已删除 $name" }
            .onFailure { toastFlow.value = "✗ 删除失败: ${it.message}" }
    }

    fun importFromUri(context: Context, uri: Uri) = viewModelScope.launch {
        manager.importFromUri(uri)
            .onSuccess { info ->
                manager.setSelectedModel(info.name)
                toastFlow.value = "✓ 已导入 ${info.name}"
            }
            .onFailure { toastFlow.value = "✗ 导入失败: ${it.message}" }
    }
}