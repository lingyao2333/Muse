// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// HongyuanDualModelClient — 鸿元基座 dual_model 决策客户端接口契约
//
// 背景:鸿元 SDK v45.x `core/dual_model/rule_engine.go` 内部已实现 8 类规则 ×
// 6 类意图 × 4 级隐私 × 5 种策略的完整决策表,但 sdkshared 没有 C-ABI 导出
// (C-ABI 缺口 GAP-5)。
//
// Muse 这边按"目标态"先实现接口契约,等鸿元 v45.3+ 暴露
// HongyuanSDK_DualModelDecide C-ABI 后直接 swap 实现
// (InferenceRouter 改调 dual_client.decide() 拿 strategy/reason/privacyLevel/complexity,
// 删除 4 条硬编码规则)。
//
// 短期 Muse 实现:MuseDualModelClient implements HongyuanDualModelClient,
// 背后走 InferenceRouter 现有 4 条规则(InferenceRouter.kt:53-78)
// — 工作流:UI → InferenceRouter.route() → 内部先调 dual_client.decide()
//   拿 strategy → 转发对应 backend(fast/orchestration/cloud)。
//
// 决策延迟预算:< 10ms(纯规则引擎,不能调 LLM)

package com.muse.protocol.hongyuan

import kotlinx.serialization.Serializable

/**
 * 鸿元 dual_model 决策客户端接口契约(Muse 端)
 *
 * 实现这个接口 = Muse 端把"双模型路由决策"能力暴露给上层
 *
 * 对应 C-ABI 缺口 GAP-5:
 * ```
 * int32_t HongyuanSDK_DualModelDecide(
 *     uint64_t handle,
 *     const char* query_text,
 *     const char* persona_json,
 *     int32_t cloud_enabled,
 *     int32_t is_offline,
 *     int32_t requires_memory,
 *     int32_t requires_tools
 * );
 * // 返回 JSON: {"strategy":"LocalFirst","reason":"complexity_low_privacy_high",
 * //            "privacyLevel":2,"complexity":"SIMPLE"}
 * ```
 */
interface HongyuanDualModelClient {

    /**
     * 决策主入口
     *
     * @param query 决策输入(query / persona / 设备状态 / 隐私约束)
     * @return 决策结果含 strategy / reason / privacyLevel / complexity
     */
    suspend fun decide(query: DualModelQuery): DualModelDecision
}

/**
 * 决策输入(8 字段,对应 C-ABI HongyuanSDK_DualModelDecide 入参)
 */
@Serializable
data class DualModelQuery(
    /** 自然语言查询 */
    val queryText: String,

    /** 完整 persona 描述(JSON,鸿元内部解析 6 类意图) */
    val personaJson: String,

    /** muse-cloud 是否启用(M4 同步开启时为 true) */
    val cloudEnabled: Boolean = false,

    /** 是否离线(断网强制走 local) */
    val isOffline: Boolean = false,

    /** 是否需要记忆库上下文(影响路径决策) */
    val requiresMemory: Boolean = true,

    /** 是否需要工具调用(影响路径决策) */
    val requiresTools: Boolean = false,
)

/**
 * 决策输出(对应 C-ABI 返回 JSON 5 字段)
 */
@Serializable
data class DualModelDecision(
    /** 策略枚举(鸿元 5 种策略) */
    val strategy: Strategy,

    /** 决策原因(便于 UI 显示 + 调试) */
    val reason: String,

    /** 隐私等级 0-3(对应鸿元 4 级隐私;与 InferenceRouter 隐私等级表一一对应) */
    val privacyLevel: Int,

    /** 输入复杂度(SIMPLE / MEDIUM / COMPLEX) */
    val complexity: ComplexityLevel,

    /** 备选策略列表(降级链;非空时 UI 可显示) */
    val fallbackChain: List<Strategy> = emptyList(),
) {
    init {
        require(privacyLevel in 0..3) { "privacyLevel 必须在 [0,3],实际: $privacyLevel" }
    }
}

/**
 * 决策策略枚举(鸿元 5 种,对应 HybridMode 0-4)
 */
@Serializable
enum class Strategy {
    /** 本地优先(cache miss 时才升级) */
    LOCAL_FIRST,

    /** 远程优先(本地弱信号才降级) */
    REMOTE_FIRST,

    /** 仅缓存(零推理代价) */
    CACHE_ONLY,

    /** 鸿元 dispatcher 自动调度 */
    HYBRID_AUTO,

    /** 仅离线(local-only;cloudEnabled=false 仍走 local) */
    OFFLINE_ONLY,

    ;

    companion object {
        /**
         * 与鸿元 HybridMode 互转(便于 Muse InferenceRouter 复用现有 HybridMode 枚举)
         *
         * HybridMode:0=auto / 1=online-only / 2=offline-only / 3=offline-first / 4=online-first
         */
        fun fromHybridMode(mode: Int): Strategy = when (mode) {
            0 -> HYBRID_AUTO
            1 -> REMOTE_FIRST
            2 -> OFFLINE_ONLY
            3 -> LOCAL_FIRST
            4 -> REMOTE_FIRST
            else -> HYBRID_AUTO
        }
    }
}

/**
 * 输入复杂度(Muse 现有 Complexity 枚举对齐)
 */
@Serializable
enum class ComplexityLevel {
    /** 简单问答、单步推理 */
    SIMPLE,

    /** 中等(多轮对话、上下文相关) */
    MEDIUM,

    /** 复杂(工具调用、多步推理) */
    COMPLEX,
    ;

    companion object {
        /**
         * 与 Muse `Complexity` 互转
         *
         * Muse Complexity 含 Simple + Complex(2 个),无 Medium;
         * 鸿元 3 级更细,Muse 这里把 SIMPLE→SIMPLE / COMPLEX→MEDIUM or COMPLEX 启发式映射
         */
        fun fromMuseComplexity(c: String?): ComplexityLevel = when (c) {
            "SIMPLE", "Simple" -> SIMPLE
            "COMPLEX", "Complex" -> COMPLEX
            else -> MEDIUM
        }
    }
}