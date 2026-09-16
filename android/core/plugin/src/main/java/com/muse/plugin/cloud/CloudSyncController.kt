// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// CloudSyncController — 云端同步状态机(Sprint 27.12)
//
// 责任:
//   - 暴露 StateFlow<CloudSyncUiState>(UI 可观察)
//   - 提供 6 个 DataType 独立 toggle 的命令
//   - 强制隐私边界(每次操作前检查)
//   - 撤销立即生效
//
// UI 集成:
//   - :feature:settings 模块消费此 Controller 的 StateFlow
//   - 用 Compose collectAsState() 渲染
//   - 用户点击 → Controller.handle*() 命令
//
// 不依赖 Compose,纯逻辑层 — UI 在 :feature:settings 实装

package com.muse.plugin.cloud

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 云端同步 UI 状态(UI 渲染用)
 */
data class CloudSyncUiState(
    val cloudEnabled: Boolean = false,
    val endpoint: String = "",
    val consents: Map<DataType, Boolean> = DataType.ALL_TYPES
        .associate { it to (it == DataType.RECEIVE_PUSH) },
    val revoked: Boolean = false,
    val auditLogSize: Int = 0,
    val loading: Boolean = false,
    val errorMessage: String? = null
) {
    val activeUploadConsents: List<DataType>
        get() = DataType.ALL_UPLOAD_TYPES.filter { consents[it] == true }

    val isAnyUploadActive: Boolean
        get() = activeUploadConsents.isNotEmpty()
}

/**
 * 云端同步命令结果
 */
sealed class CloudSyncResult {
    data class Success(val message: String? = null) : CloudSyncResult()
    data class Denied(val reason: String) : CloudSyncResult()
    data class Failed(val error: Throwable) : CloudSyncResult()
}

/**
 * CloudSyncController — 云端同步状态机
 *
 * 关键保证:
 *   - 隐私边界:任何操作前 check cloudEnabled + consent
 *   - 撤销立即生效
 *   - 操作审计:每次操作写本地审计
 */
class CloudSyncController(
    private var config: CloudConfig = CloudConfig.DEFAULT,
    private val auditLog: CloudAuditLog? = null
) {
    private val _state = MutableStateFlow(toUiState(config))
    val state: StateFlow<CloudSyncUiState> = _state.asStateFlow()

    private val mutex = Mutex()

    /**
     * 启用云端(全局开关)
     */
    suspend fun enableCloud(endpoint: String): CloudSyncResult = mutex.withLock {
        config = config.enableCloud(endpoint)
        publish()
        audit("enable_cloud", null, "success")
        CloudSyncResult.Success("云端已启用")
    }

    /**
     * 禁用云端(全局开关 + 撤销所有 consent)
     */
    suspend fun disableCloud(): CloudSyncResult = mutex.withLock {
        config = config.disableCloud()
        publish()
        audit("disable_cloud", null, "success")
        CloudSyncResult.Success("云端已禁用")
    }

    /**
     * 切换某个 DataType 的同意(UI toggle 直接调用)
     */
    suspend fun toggleConsent(dt: DataType, enabled: Boolean): CloudSyncResult = mutex.withLock {
        if (!config.enabled) {
            return@withLock CloudSyncResult.Denied("cloud_disabled")
        }
        config = if (enabled) {
            config.enableConsent(dt)
        } else {
            config.disableConsent(dt)
        }
        publish()
        audit(
            if (enabled) "enable_consent" else "disable_consent",
            dt,
            "success"
        )
        CloudSyncResult.Success()
    }

    /**
     * 撤销云端(立即生效,清空所有)
     */
    suspend fun revoke(): CloudSyncResult = mutex.withLock {
        config = config.disableCloud()
        publish()
        audit("revoke", null, "success")
        CloudSyncResult.Success("云端已撤销,所有数据停止上传")
    }

    /**
     * 获取当前 CloudConfig(供其他模块用)
     */
    fun getConfig(): CloudConfig = config

    /**
     * 手动覆盖 config(用于从持久化恢复)
     */
    fun restoreConfig(cfg: CloudConfig) {
        config = cfg
        publish()
    }

    /**
     * 清除错误消息
     */
    fun clearError() {
        _state.value = _state.value.copy(errorMessage = null)
    }

    /**
     * 发布当前状态到 StateFlow
     */
    private fun publish() {
        _state.value = toUiState(config)
    }

    /**
     * 写审计日志
     */
    private fun audit(action: String, dt: DataType?, result: String) {
        if (auditLog == null) return
        auditLog.append(AuditEntry(
            action = action,
            dataType = dt?.wire,
            result = result
        ))
    }

    companion object {
        private fun toUiState(cfg: CloudConfig): CloudSyncUiState =
            CloudSyncUiState(
                cloudEnabled = cfg.enabled,
                endpoint = cfg.endpoint,
                consents = cfg.consents.entries.associate { (k, v) ->
                    DataType.values().firstOrNull { it.wire == k }?.let { it to v.enabled }
                        ?: (DataType.entries.first { wireToString(it) == k } to v.enabled)
                },
                revoked = cfg.revokedAt > 0,
                auditLogSize = 0  // 实际从 auditLog 读(可选)
            )

        private fun wireToString(dt: DataType): String = dt.wire
    }
}
