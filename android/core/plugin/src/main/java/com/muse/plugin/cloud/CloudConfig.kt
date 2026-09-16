// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// CloudConfig — 颗粒化云端同意(Sprint 27.10)
//
// 隐私优先(4 层防护):
//   - 默认 cloudEnabled = false
//   - 每个 DataType 独立 consent
//   - receive_push 是唯一默认 enabled(无隐私风险)
//   - 上传类(kappa/lora/memory/persona/cross_device)全部默认关
//
// 对齐 GrandSource pkg/cloud/config.go

package com.muse.plugin.cloud

import kotlinx.serialization.Serializable

/**
 * 数据类型(颗粒化同意维度)
 */
enum class DataType(val wire: String) {
    RECEIVE_PUSH("receive_push"),

    /** κ 度量上报 */
    KAPPA_UPLOAD("kappa_upload"),

    /** LoRA adapter 上传 */
    LORA_UPLOAD("lora_upload"),

    /** Memory 备份 */
    MEMORY_BACKUP("memory_backup"),

    /** Persona 模板共享 */
    PERSONA_SHARE("persona_share"),

    /** 跨设备同步 */
    CROSS_DEVICE("cross_device");

    companion object {
        val ALL_UPLOAD_TYPES = listOf(KAPPA_UPLOAD, LORA_UPLOAD, MEMORY_BACKUP, PERSONA_SHARE, CROSS_DEVICE)
        val ALL_TYPES = entries.toList()
    }
}

/**
 * 单个数据类型的同意状态
 */
@Serializable
data class ConsentState(
    val dataType: String,
    val enabled: Boolean = false,
    val grantedAt: Long = 0L,
    val lastSentAt: Long = 0L,
    val lastSentBytes: Long = 0L
) {
    companion object {
        fun forType(dt: DataType) = ConsentState(
            dataType = dt.wire,
            enabled = dt == DataType.RECEIVE_PUSH  // 仅 receive_push 默认开
        )
    }
}

/**
 * 云端配置(隐私优先)
 */
@Serializable
data class CloudConfig(
    /** 全局开关 */
    val enabled: Boolean = false,

    /** 云端地址(用户可配) */
    val endpoint: String = "",

    /** 颗粒化同意 */
    val consents: Map<String, ConsentState> = DataType.ALL_TYPES
        .associate { it.wire to ConsentState.forType(it) },

    /** 撤销时间(0 = 未撤销) */
    val revokedAt: Long = 0L,

    /** 云端数据已删除时间(0 = 未删除) */
    val cloudDataDeletedAt: Long = 0L,

    /** 审计启用(本地保存) */
    val auditEnabled: Boolean = true,

    /** 端到端加密 */
    val encryptionEnabled: Boolean = true
) {
    companion object {
        val DEFAULT = CloudConfig()

        /** 所有上传类(用于批量检查) */
        val UPLOAD_TYPES = DataType.ALL_UPLOAD_TYPES.map { it.wire }.toSet()
    }

    /**
     * 检查某类数据是否允许发送
     * 必须:未撤销 + 全局 enabled + 颗粒化 enabled
     *
     * 撤销优先级最高(用户主动撤销,即使 enabled=true 也不能 send)
     */
    fun shouldSend(dt: DataType): Boolean {
        if (revokedAt > 0) return false
        if (!enabled) return false
        val consent = consents[dt.wire] ?: return false
        return consent.enabled
    }

    /**
     * 是否启用了某个数据同意(忽略全局开关)
     */
    fun isConsentEnabled(dt: DataType): Boolean =
        consents[dt.wire]?.enabled ?: false

    /**
     * 启用全局云端
     */
    fun enableCloud(endpoint: String): CloudConfig =
        copy(enabled = true, endpoint = endpoint, revokedAt = 0L)

    /**
     * 禁用全局云端 + 撤销所有 consent
     */
    fun disableCloud(): CloudConfig =
        copy(
            enabled = false,
            revokedAt = System.currentTimeMillis(),
            consents = consents.mapValues { (_, c) -> c.copy(enabled = false) }
        )

    /**
     * 启用某个数据类型的同意(必须先 enableCloud)
     */
    fun enableConsent(dt: DataType): CloudConfig {
        if (!enabled) return this  // 全局未开,操作无效
        return copy(
            consents = consents + (dt.wire to (consents[dt.wire] ?: ConsentState.forType(dt)).copy(
                enabled = true,
                grantedAt = System.currentTimeMillis()
            ))
        )
    }

    /**
     * 关闭某个数据类型的同意
     */
    fun disableConsent(dt: DataType): CloudConfig =
        copy(consents = consents + (dt.wire to (consents[dt.wire] ?: ConsentState.forType(dt)).copy(enabled = false)))

    /**
     * 标记云端数据已删除
     */
    fun markCloudDataDeleted(): CloudConfig =
        copy(cloudDataDeletedAt = System.currentTimeMillis())
}

/**
 * CloudConfig 异常
 */
class CloudConfigException(message: String) : RuntimeException(message)
