// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// CloudSyncViewModel — Cloud Sync Screen 的 ViewModel
//
// 责任:
//   - 暴露 CloudSyncUiState(从 controller.state 收集)
//   - 触发 controller 命令(enableCloud / disableCloud / toggleConsent / revoke)
//   - 把 CloudSyncResult 转成 UI 一次性事件(Toast)
//
// 设计要点:
//   - 默认状态:cloudEnabled=false,所有 upload consent=false(隐私优先)
//   - 任何 toggle 操作前 controller 已强制检查 cloudEnabled
//   - 撤销立即生效,清空所有

package com.muse.feature.settings.cloud

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.plugin.cloud.CloudSyncController
import com.muse.plugin.cloud.CloudSyncResult
import com.muse.plugin.cloud.CloudSyncUiState
import com.muse.plugin.cloud.DataType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * UI 一次性事件(toast/snackbar)
 */
sealed class CloudSyncEvent {
    data class Message(val text: String) : CloudSyncEvent()
    data class Error(val text: String) : CloudSyncEvent()
}

@HiltViewModel
class CloudSyncViewModel @Inject constructor(
    private val controller: CloudSyncController,
) : ViewModel() {

    /** UI 状态 — 直接转发 controller.state */
    val uiState: StateFlow<CloudSyncUiState> = controller.state
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            controller.state.value
        )

    /** 输入框的 endpoint 草稿(独立于 controller 状态) */
    private val _endpointDraft = MutableStateFlow(controller.state.value.endpoint)
    val endpointDraft: StateFlow<String> = _endpointDraft.asStateFlow()

    private val _events = Channel<CloudSyncEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    fun updateEndpointDraft(value: String) {
        _endpointDraft.value = value
    }

    fun enableCloud() {
        val endpoint = _endpointDraft.value.trim()
        if (endpoint.isEmpty()) {
            viewModelScope.launch {
                _events.send(CloudSyncEvent.Error("请填写云端 endpoint"))
            }
            return
        }
        viewModelScope.launch {
            when (val r = controller.enableCloud(endpoint)) {
                is CloudSyncResult.Success ->
                    _events.send(CloudSyncEvent.Message(r.message ?: "云端已启用"))
                is CloudSyncResult.Denied ->
                    _events.send(CloudSyncEvent.Error(r.reason))
                is CloudSyncResult.Failed ->
                    _events.send(CloudSyncEvent.Error(r.error.message ?: "未知错误"))
            }
        }
    }

    fun disableCloud() {
        viewModelScope.launch {
            when (val r = controller.disableCloud()) {
                is CloudSyncResult.Success ->
                    _events.send(CloudSyncEvent.Message(r.message ?: "云端已禁用"))
                is CloudSyncResult.Denied ->
                    _events.send(CloudSyncEvent.Error(r.reason))
                is CloudSyncResult.Failed ->
                    _events.send(CloudSyncEvent.Error(r.error.message ?: "未知错误"))
            }
        }
    }

    fun toggleConsent(dt: DataType, enabled: Boolean) {
        viewModelScope.launch {
            when (val r = controller.toggleConsent(dt, enabled)) {
                is CloudSyncResult.Success -> {
                    _events.send(
                        CloudSyncEvent.Message(
                            "${DataTypeLabel.nameOf(dt)}: ${if (enabled) "✓ 启用" else "✗ 关闭"}"
                        )
                    )
                }
                is CloudSyncResult.Denied ->
                    _events.send(CloudSyncEvent.Error(r.reason))
                is CloudSyncResult.Failed ->
                    _events.send(CloudSyncEvent.Error(r.error.message ?: "未知错误"))
            }
        }
    }

    fun revoke() {
        viewModelScope.launch {
            when (val r = controller.revoke()) {
                is CloudSyncResult.Success ->
                    _events.send(CloudSyncEvent.Message(r.message ?: "云端已撤销"))
                is CloudSyncResult.Denied ->
                    _events.send(CloudSyncEvent.Error(r.reason))
                is CloudSyncResult.Failed ->
                    _events.send(CloudSyncEvent.Error(r.error.message ?: "未知错误"))
            }
        }
    }

    fun clearError() {
        controller.clearError()
    }
}

/**
 * DataType UI 标签(中英对照)
 */
object DataTypeLabel {
    fun nameOf(dt: DataType): String = when (dt) {
        DataType.RECEIVE_PUSH -> "接收推送"
        DataType.KAPPA_UPLOAD -> "κ 度量上报"
        DataType.LORA_UPLOAD -> "LoRA 适配器上传"
        DataType.MEMORY_BACKUP -> "记忆备份"
        DataType.PERSONA_SHARE -> "人格共享"
        DataType.CROSS_DEVICE -> "跨设备同步"
    }

    fun descriptionOf(dt: DataType): String = when (dt) {
        DataType.RECEIVE_PUSH -> "允许 Muse 推送通知 / 更新(可选)"
        DataType.KAPPA_UPLOAD -> "上传本地自反思的 κ 度量(用于改进推荐)"
        DataType.LORA_UPLOAD -> "上传本地训练的 LoRA 适配器"
        DataType.MEMORY_BACKUP -> "加密备份记忆到云端"
        DataType.PERSONA_SHARE -> "分享人格模板(脱敏)"
        DataType.CROSS_DEVICE -> "多设备同步数据"
    }
}