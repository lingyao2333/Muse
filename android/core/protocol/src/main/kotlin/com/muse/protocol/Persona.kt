// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Persona 模型 — 四人格协议
// 详细规范见 ../.harness/docs/persona-protocol.md §2.1 + SPEC.md §5

package com.muse.protocol

import kotlinx.serialization.Serializable

/** 人格类型枚举 */
@Serializable
enum class PersonaType {
    /** 主人格(唯一,不可创建/删除/重命名) */
    MASTER,

    /** 工作投影视图 */
    WORK,

    /** 生活投影视图 */
    LIFE,

    /** 私密投影视图(强制禁云,数据不出设备) */
    PRIVATE;

    /** 是否参与 muse-cloud 同步 */
    val syncEnabled: Boolean
        get() = this != PRIVATE
}

/**
 * 人格数据
 *
 * 主人格 MASTER 唯一,不可创建/删除/重命名;
 * 子人格(WORK/LIFE/PRIVATE)是 MASTER 的投影视图,共享记忆基础 + 各自偏好/上下文
 */
@Serializable
data class Persona(
    /** UUID */
    val id: String,
    /** 人格类型 */
    val type: PersonaType,
    /**
     * 用户可重命名(WORK/LIFE)
     * MASTER 不可重命名,PRIVATE 默认 "Private"
     */
    val name: String,
    /** 创建时间(UTC,epoch millis) */
    val createdAt: Long,
    /** 更新时间(UTC,epoch millis) */
    val updatedAt: Long,
    /**
     * 是否允许静默切换人格
     * 严格模式(SPEC §5):禁止静默漂移,人格变更必须用户确认 → 默认 false
     */
    val allowSilentDrift: Boolean = false,
    /** 信封加密用 X25519 公钥(可选,32 字节) */
    val publicKeyX25519: ByteArray? = null,
) {
    init {
        require(type != PersonaType.MASTER || name == "Master") {
            "MASTER 人格不可重命名"
        }
        require(type != PersonaType.PRIVATE || publicKeyX25519 != null) {
            "PRIVATE 人格必须配置 X25519 公钥(本地强加密)"
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Persona) return false
        return id == other.id
    }

    override fun hashCode(): Int = id.hashCode()
}
