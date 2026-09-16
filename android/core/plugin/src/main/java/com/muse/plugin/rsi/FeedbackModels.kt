// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Feedback 数据模型 + 收集器(Sprint 27.8)
//
// 用户行为反馈是 RSI L1 的输入:
//   - 接受 Persona 推荐 → accept (positive)
//   - 拒绝 Persona 推荐 → reject (negative)
//   - 修改 Persona 推荐 → edit (mixed)
//   - 跳过 → skip (neutral)
//   - 路由选择 → route_decision
//   - κ 度量数据 → kappa
//
// 反馈加密存在本地(App 沙箱内),不离开设备。

package com.muse.plugin.rsi

import com.muse.plugin.FeedbackBatch
import com.muse.plugin.FeedbackEntry
import kotlinx.serialization.Serializable

/**
 * 反馈类型(对齐 sdkshared)
 *
 * 用户的隐式/显式行为分类
 */
enum class FeedbackType(val wire: String) {
    ACCEPT("accept"),
    REJECT("reject"),
    EDIT("edit"),
    SKIP("skip");

    companion object {
        fun fromWire(wire: String): FeedbackType =
            values().firstOrNull { it.wire == wire } ?: SKIP
    }
}

/**
 * 反馈目标类型
 */
enum class FeedbackTarget(val wire: String) {
    PERSONA_RESPONSE("persona_response"),
    ROUTE_DECISION("route_decision"),
    KAPPA("kappa"),
    MEMORY_RECORD("memory_record");

    companion object {
        fun fromWire(wire: String): FeedbackTarget =
            values().firstOrNull { it.wire == wire } ?: PERSONA_RESPONSE
    }
}

/**
 * 单条反馈(本地表示)
 */
@Serializable
data class LocalFeedback(
    val id: String,
    val sessionId: String,
    val userId: String,
    val type: String,            // FeedbackType.wire
    val targetType: String,      // FeedbackTarget.wire
    val targetId: String,
    val value: Double,           // 0.0-1.0
    val context: Map<String, String> = emptyMap(),
    val timestamp: Long = System.nanoTime()
) {
    fun toWire(): FeedbackEntry = FeedbackEntry(
        type = type,
        targetId = targetId,
        targetType = targetType,
        value = value,
        timestamp = timestamp
    )
}

/**
 * RSI 配置(Sprint 27.8 主路径参数 + Sprint 27.8 修订)
 *
 * 隐私优先(privacy-first):
 *   - cloudEnabled 默认 false(用户必须显式 opt-in)
 *   - cloudSyncOptInAt 记录授权时间(null = 未授权)
 *   - cloudRequiresReauth 重启 app 是否需要重新授权
 *
 * Muse 端用户可在 Settings > Privacy & RSI 修改
 */
@Serializable
data class RSIConfig(
    // === 本地引擎开关 ===
    val enabled: Boolean = true,

    // 累积 N 条 feedback 触发一次 RSI 训练
    val feedbackThreshold: Int = 100,

    // κ 度量阈值:overall >= 0.7 才考虑 promote
    val kappaPromoteThreshold: Double = 0.7,

    // κ 方差阈值:variance < 0.2 才考虑 promote
    // (避免不稳定反馈触发误升级)
    val kappaVarianceThreshold: Double = 0.2,

    // 是否允许后台训练(用户禁用时跳过)
    val allowBackgroundTraining: Boolean = true,

    // 仅在充电时训练(默认开)
    val requireCharging: Boolean = true,

    // 仅在 Wi-Fi 时训练(默认关,数据小)
    val requireWifi: Boolean = false,

    // === 云端开关(隐私优先:默认 false)===
    /** 云端同步总开关 — 用户必须显式 opt-in 启用 */
    val cloudEnabled: Boolean = false,

    /** 用户授权云端的时间戳(null = 未授权) */
    val cloudSyncOptInAt: Long? = null,

    /** 云端地址(用户可配,默认空) */
    val cloudEndpoint: String = "",

    /** 重启 app 是否需要重新授权(默认 true) */
    val cloudRequiresReauth: Boolean = true
) {
    companion object {
        val DEFAULT = RSIConfig()
    }
}
