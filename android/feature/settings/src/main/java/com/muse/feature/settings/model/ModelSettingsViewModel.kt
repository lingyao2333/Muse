// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ModelSettingsViewModel — 仅本地模型管理(无 BYO state)
//
// 撤销 BYO 化字段:
//   - byo: ByoConfig ✗
//   - apiKeyConfigured: Boolean ✗
//   - saveByoConfig() 方法 ✗
//   - PrivacySettingsStore + ApiKeyStore 注入 ✗
//
// 2026-09-29 决策:云端推理档退役(Sprint 53 的云端开关/分区一并拆除),
// 本页只管理本地 .gguf;Muse 推理全走端侧。

package com.muse.feature.settings.model

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.inference.HongyuanRemoteProvider
import com.muse.local.ByoCloudConfig
import com.muse.local.ByoCloudConfigStore
import com.muse.local.LocalModelManager
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ModelSettingsUiState(
    val models: List<LocalModelManager.ModelFileInfo> = emptyList(),
    val selectedModelName: String? = null,
    val toast: String? = null,
)

/** BYO 云端档表单状态(apiKey 输入只在内存,不回显已存 key) */
data class ByoCloudForm(
    val vendor: String = "",
    val model: String = "",
    val address: String = "",
    val apiKeyInput: String = "",
    val enabled: Boolean = false,
    val hasKey: Boolean = false,
    val testing: Boolean = false,
    val testPassed: Boolean = false,
    val testMessage: String? = null,
)

@HiltViewModel
class ModelSettingsViewModel @Inject constructor(
    private val manager: LocalModelManager,
    private val byoStore: ByoCloudConfigStore,
    private val remoteProvider: HongyuanRemoteProvider,
) : ViewModel() {

    private val toastFlow = MutableStateFlow<String?>(null)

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

    private val _byoForm = MutableStateFlow(
        ByoCloudForm(
            vendor = byoStore.config.value.vendor,
            model = byoStore.config.value.model,
            address = byoStore.config.value.address,
            enabled = byoStore.config.value.enabled,
            hasKey = byoStore.hasApiKey(),
        ),
    )
    val byoForm: StateFlow<ByoCloudForm> = _byoForm.asStateFlow()

    fun updateByo(transform: (ByoCloudForm) -> ByoCloudForm) {
        _byoForm.value = transform(_byoForm.value)
    }

    fun consumeToast() { toastFlow.value = null }

    /** 保存 BYO 配置(启用状态不变;保存即作废注册,下次使用重新注册) */
    fun saveByoConfig() {
        val f = _byoForm.value
        if (f.vendor.isBlank() || f.model.isBlank()) {
            toastFlow.value = "✗ 厂商与模型名必填"
            return
        }
        val cfg = ByoCloudConfig(vendor = f.vendor, model = f.model, address = f.address, enabled = f.enabled)
        byoStore.save(cfg, f.apiKeyInput.ifBlank { null })  // 输入为空 = 保留已存 key
        remoteProvider.invalidateRegistration()
        updateByo { it.copy(hasKey = byoStore.hasApiKey(), apiKeyInput = "", testPassed = false, testMessage = null) }
        toastFlow.value = "✓ 云端配置已保存(key 仅存本机 Keystore)"
    }

    /** 测试连接:先落盘当前表单再走基座注册 + 一次 online-only 补全 */
    fun testByoConnection() {
        val f = _byoForm.value
        if (f.vendor.isBlank() || f.model.isBlank()) {
            updateByo { it.copy(testPassed = false, testMessage = "厂商与模型名必填") }
            return
        }
        if (f.vendor != "ollama" && f.apiKeyInput.isBlank() && !f.hasKey) {
            updateByo { it.copy(testPassed = false, testMessage = "请先填写 API Key") }
            return
        }
        byoStore.save(
            ByoCloudConfig(vendor = f.vendor, model = f.model, address = f.address, enabled = f.enabled),
            f.apiKeyInput.ifBlank { null },
        )
        remoteProvider.invalidateRegistration()
        updateByo { it.copy(testing = true, testPassed = false, testMessage = null) }
        viewModelScope.launch {
            val result = remoteProvider.testConnection()
            updateByo {
                it.copy(
                    testing = false,
                    hasKey = byoStore.hasApiKey(),
                    testPassed = result.isSuccess,
                    testMessage = result.fold(
                        onSuccess = { r -> "✓ 测通:$r" },
                        onFailure = { e -> "✗ ${e.message}" },
                    ),
                )
            }
        }
    }

    /**
     * 启用/停用云端档。启用前置条件:本次会话测试通过(确认模型名可用)。
     * PRIVATE 人格不受此开关影响(FastPathBackend OFFLINE 铁律)。
     */
    fun toggleByoEnabled(on: Boolean) {
        if (on) {
            val f = _byoForm.value
            if (!f.testPassed) {
                toastFlow.value = "请先\"测试连接\"确认配置可用"
                return
            }
            viewModelScope.launch {
                val ok = remoteProvider.ensureRegistered()
                if (ok) {
                    byoStore.setEnabled(true)
                    updateByo { it.copy(enabled = true) }
                    toastFlow.value = "✓ 云端档已启用(端侧优先,云端承接)"
                } else {
                    toastFlow.value = "✗ 基座注册失败:配置不完整或鸿元 SDK 未加载"
                }
            }
        } else {
            byoStore.setEnabled(false)
            updateByo { it.copy(enabled = false) }
            toastFlow.value = "云端档已停用(纯端侧)"
        }
    }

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