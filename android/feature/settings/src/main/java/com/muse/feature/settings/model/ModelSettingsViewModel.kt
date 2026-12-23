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
    /** Sprint 58:当前已解析并加载的模型(null=无可用模型) */
    val activeModelName: String? = null,
    /** Sprint 58:本地 llama.cpp 是否已就绪 */
    val localLoaded: Boolean = false,
)

/** 推荐模型预设(Sprint 58;URL 可编辑,失败如实显示) */
data class ModelPreset(val label: String, val url: String, val note: String)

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
    // 2026-12-23:对齐 Ghost Job「获取模型列表」
    val fetchingModels: Boolean = false,
    val modelOptions: List<String> = emptyList(),
    val modelFetchMessage: String? = null,
)

@HiltViewModel
class ModelSettingsViewModel @Inject constructor(
    private val manager: LocalModelManager,
    private val byoStore: ByoCloudConfigStore,
    private val remoteProvider: HongyuanRemoteProvider,
    private val localProvider: com.muse.local.MuseLocalProvider,
) : ViewModel() {

    private val toastFlow = MutableStateFlow<String?>(null)

    /**
     * 下载预设。
     *
     * ⚠️ 2026-10 修正:此前这里挂的是 **Qwen2.5-1.5B(标注"默认")+ TinyLlama**,
     * 而这两者早已不是生产选型 —— 端侧定版模型是 **Qwen3.5-0.8B Q4_K_M**
     * (LocalModelManager.DEFAULT_MODEL_NAME)。用户点"下载推荐模型"拿到的是
     * 一个被弃用的模型,下载完还会因为文件名不匹配默认名而落到兜底分支,
     * 与 app 里的定版模型对不上。这是"陈旧默认模型名"缺陷在 UI 侧的另一半。
     *
     * 体积为 2026-10-23 对 hf-mirror 直链 HEAD 实测值(x-linked-size):
     *   文本 532,517,120 B = 507.7 MiB
     *   投影器 207,345,952 B = 197.7 MiB(与视觉实测记录里的 0.20GB 吻合)
     */
    val presets = listOf(
        ModelPreset(
            label = "Qwen3.5-0.8B(默认 · 视觉兼容)",
            url = "https://hf-mirror.com/unsloth/Qwen3.5-0.8B-GGUF/resolve/main/Qwen3.5-0.8B-Q4_K_M.gguf",
            note = "508 MiB · 端侧定版模型;带视觉投影器,APK 内 41 题评测 75.6 分 / 831ms 每题",
        ),
        ModelPreset(
            label = "视觉投影器(配合上一条)",
            url = "https://hf-mirror.com/lmstudio-community/Qwen3.5-0.8B-GGUF/resolve/main/mmproj-Qwen3.5-0.8B-BF16.gguf",
            note = "198 MiB · 与主模型放同一目录即可自动配对;只吃图片,语音要用 ASR 包",
        ),
    )

    val uiState: StateFlow<ModelSettingsUiState> = combine(
        manager.selectedModelName,
        manager.downloadState,
        localProvider.loadedState,
        toastFlow,
    ) { selected, _, loaded, toast ->
        val models = manager.listModels().map { it.copy(isSelected = it.name == selected) }
        ModelSettingsUiState(
            models = models,
            selectedModelName = selected,
            toast = toast,
            activeModelName = manager.activeModelName.value,
            localLoaded = loaded,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ModelSettingsUiState())

    val downloadState: StateFlow<LocalModelManager.DownloadState> = manager.downloadState

    /** Sprint 59 C5:取消进行中的下载 */
    fun cancelDownload() = manager.cancelDownload()

/** Sprint 59 C5:清除已存 API key(云端档同步停用,避免无 key 的失效启用态) */
    fun clearApiKey() {
        byoStore.clearApiKey()
        byoStore.setEnabled(false)
        remoteProvider.invalidateRegistration()
        updateByo { it.copy(hasKey = false, enabled = false, apiKeyInput = "", testPassed = false, testMessage = null) }
        toastFlow.value = "已清除 API Key,云端档已停用"
    }

    /** Sprint 58:应用内下载 GGUF(完成自动激活) */
    fun startDownload(url: String) {
        if (url.isBlank()) {
            toastFlow.value = "✗ 请先填写模型 URL"
            return
        }
        viewModelScope.launch {
            manager.downloadFromUrl(url)
                .onSuccess { info ->
                    manager.setSelectedModel(info.name)
                    toastFlow.value = "✓ 已下载并激活 ${info.name}(重启应用生效)"
                }
                .onFailure { toastFlow.value = "✗ 下载失败: ${it.message}" }
        }
    }

    /**
     * 下载语音包(ASR 主模型 + 投影器)。
     *
     * 为什么单独一条通路而不用上面的通用 URL 下载:语音包的**本地文件名与上游
     * 文件名不同**(上游 `Qwen3-ASR-0.6B-Q8_0.gguf`,本地 `qwen3-asr-06b-q8.gguf`),
     * 通用下载按 URL 末段命名,下完了也判定为"未安装"。
     * manager.downloadPack 按清单规范名落盘,装完即可被语音链路识别。
     */
    fun downloadAsrPack() {
        val pack = com.muse.local.AsrModelCatalog.DEFAULT
        viewModelScope.launch {
            manager.downloadPack(pack)
                .onSuccess {
                    toastFlow.value = "✓ 已安装语音包 ${pack.displayName}(约 ${pack.approximateBytes / 1024 / 1024}MB,发语音消息时按需换入)"
                    refreshAsrPackState()
                }
                .onFailure { toastFlow.value = "✗ 语音包下载失败: ${it.message}" }
        }
    }

    private val _asrPackInstalled = MutableStateFlow(false)

    /** 语音包是否已完整安装(主模型 + 投影器) */
    val asrPackInstalled: StateFlow<Boolean> = _asrPackInstalled.asStateFlow()

    /** 刷新语音包安装状态(进页面 / 下载完成后调用) */
    fun refreshAsrPackState() {
        _asrPackInstalled.value = manager.isPackInstalled(com.muse.local.AsrModelCatalog.DEFAULT)
    }

    private val _byoForm = MutableStateFlow(
        ByoCloudForm(
            // 未配置时默认 OpenAI 兼容:只需填 端点 URL + API Key + 模型名 三项即可直连
            vendor = byoStore.config.value.vendor.ifBlank { "openai-compat" },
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

    private val modelListClient = CloudModelListClient()

    /** 端点 URL 归一化 + 厂商默认值(DeepSeek 可留空) */
    private fun resolveBaseUrl(f: ByoCloudForm): String {
        val raw = CloudModelListClient.normalizeBaseUrl(f.address)
        if (raw.isNotBlank()) return raw
        return when (f.vendor) {
            "deepseek" -> "https://api.deepseek.com/v1"
            else -> ""
        }
    }

    private fun requireBaseUrl(f: ByoCloudForm): Boolean =
        f.vendor != "openai-compat" && f.vendor != "ollama" || f.address.isNotBlank()

    /** 对齐 Ghost Job「获取模型列表」:GET {baseURL}/models,成功后可选模型 */
    fun fetchByoModels() {
        val f = _byoForm.value
        val base = resolveBaseUrl(f)
        if (base.isBlank()) {
            updateByo {
                it.copy(
                    fetchingModels = false,
                    modelOptions = emptyList(),
                    modelFetchMessage = "✗ 请先填写端点 URL",
                )
            }
            return
        }
        val key = f.apiKeyInput.ifBlank { byoStore.loadApiKey().orEmpty() }
        if (f.vendor != "ollama" && key.isBlank()) {
            updateByo {
                it.copy(
                    fetchingModels = false,
                    modelOptions = emptyList(),
                    modelFetchMessage = "✗ 请先填写 API Key",
                )
            }
            return
        }
        updateByo {
            it.copy(fetchingModels = true, modelOptions = emptyList(), modelFetchMessage = null)
        }
        viewModelScope.launch {
            runCatching { modelListClient.fetchModels(base, key) }
                .onSuccess { list ->
                    updateByo {
                        it.copy(
                            fetchingModels = false,
                            modelOptions = list,
                            modelFetchMessage = if (list.isEmpty()) {
                                "接口未返回模型列表,请手动填写模型名"
                            } else {
                                "✓ 获取到 ${list.size} 个模型,点下方选择"
                            },
                        )
                    }
                }
                .onFailure { e ->
                    updateByo {
                        it.copy(
                            fetchingModels = false,
                            modelOptions = emptyList(),
                            modelFetchMessage = "✗ 获取失败: ${e.message}",
                        )
                    }
                }
        }
    }

    /** 保存 BYO 配置(启用状态不变;保存即作废注册,下次使用重新注册) */
    fun saveByoConfig() {
        val f = _byoForm.value
        if (f.vendor.isBlank() || f.model.isBlank()) {
            toastFlow.value = "✗ 厂商与模型名必填"
            return
        }
        if (!requireBaseUrl(f)) {
            toastFlow.value = "✗ 该厂商需填写端点 URL"
            return
        }
        val cfg = ByoCloudConfig(
            vendor = f.vendor,
            model = f.model,
            address = resolveBaseUrl(f),
            enabled = f.enabled,
        )
        byoStore.save(cfg, f.apiKeyInput.ifBlank { null })  // 输入为空 = 保留已存 key
        remoteProvider.invalidateRegistration()
        updateByo {
            it.copy(
                address = cfg.address,
                hasKey = byoStore.hasApiKey(),
                apiKeyInput = "",
                testPassed = false,
                testMessage = null,
            )
        }
        toastFlow.value = "✓ 云端配置已保存(key 仅存本机 Keystore)"
    }

    /** 测试连接:先落盘当前表单再走基座注册 + 一次 online-only 补全 */
    fun testByoConnection() {
        val f = _byoForm.value
        if (f.vendor.isBlank() || f.model.isBlank()) {
            updateByo { it.copy(testPassed = false, testMessage = "厂商与模型名必填") }
            return
        }
        if (!requireBaseUrl(f)) {
            updateByo { it.copy(testPassed = false, testMessage = "该厂商需填写端点 URL") }
            return
        }
        if (f.vendor != "ollama" && f.apiKeyInput.isBlank() && !f.hasKey) {
            updateByo { it.copy(testPassed = false, testMessage = "请先填写 API Key") }
            return
        }
        val base = resolveBaseUrl(f)
        byoStore.save(
            ByoCloudConfig(vendor = f.vendor, model = f.model, address = base, enabled = f.enabled),
            f.apiKeyInput.ifBlank { null },
        )
        remoteProvider.invalidateRegistration()
        updateByo { it.copy(address = base, testing = true, testPassed = false, testMessage = null) }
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