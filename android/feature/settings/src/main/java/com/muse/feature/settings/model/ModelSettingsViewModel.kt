// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ModelSettingsViewModel — 模型设置页 VM(Sprint 41)
//
// 聚合:
//   - LocalModelManager(本地 GGUF 列表 / 选中 / SAF 导入 / 删除)
//   - PrivacySettingsStore(BYO BaseURL + 模型名)
//   - ApiKeyStore(Keystore 加密的 BYO API key,只暴露 hasKey 标志)
//
// 暴露 ModelSettingsUiState 给 Compose。

package com.muse.feature.settings.model

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.local.LocalModelManager
import com.muse.remote.ApiKeyStore
import com.muse.remote.ByoConfig
import com.muse.remote.PrivacySettingsStore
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
    val byo: ByoConfig = ByoConfig(),
    val apiKeyConfigured: Boolean = false,
    val toast: String? = null,
)

@HiltViewModel
class ModelSettingsViewModel @Inject constructor(
    private val manager: LocalModelManager,
    private val privacyStore: PrivacySettingsStore,
    private val apiKeyStore: ApiKeyStore,
) : ViewModel() {

    private val toastFlow = MutableStateFlow<String?>(null)
    private val apiKeyFlagFlow = MutableStateFlow(apiKeyStore.hasKey())

    val uiState: StateFlow<ModelSettingsUiState> = combine(
        manager.selectedModelName,
        privacyStore.config,
        apiKeyFlagFlow,
        toastFlow,
    ) { selected, byo, hasKey, toast ->
        val models = manager.listModels().map { it.copy(isSelected = it.name == selected) }
        ModelSettingsUiState(
            models = models,
            selectedModelName = selected,
            byo = byo,
            apiKeyConfigured = hasKey,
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

    /**
     * 保存 BYO 配置 + API key。
     * apiKey 留空 → 仅清空 key(BaseURL/Model 不变)。
     * 三项任一为 blank 视作部分保存。
     */
    fun saveByoConfig(baseUrl: String, modelName: String, apiKey: String) = viewModelScope.launch {
        privacyStore.setByoConfig(baseUrl, modelName)
        apiKeyStore.save(apiKey)
        apiKeyFlagFlow.value = apiKeyStore.hasKey()
        val parts = buildList {
            if (baseUrl.isNotBlank() && modelName.isNotBlank()) add("BaseURL/模型名")
            if (apiKey.isNotBlank()) add("API key(Keystore 加密)")
            if (apiKey.isBlank() && apiKeyFlagFlow.value) add("API key 已清空")
        }
        toastFlow.value = if (parts.isEmpty()) "✓ 配置已清空" else "✓ 已保存:${parts.joinToString("、")}"
    }
}
