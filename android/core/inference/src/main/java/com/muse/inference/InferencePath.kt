// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// InferencePath — 三路推理路径枚举

package com.muse.inference

/**
 * 三路推理路径
 *
 * 详细决策表见 .harness/docs/inference-routing.md §2.2
 */
enum class InferencePath {
    /** 本地推理(Phase C mock 走 HongyuanSDK.Complete;Phase E 接 llama.cpp) */
    FAST_PATH,

    /** 鸿元 AgentRun 编排(工具调用/多步规划;Phase C mock) */
    ORCHESTRATION_PATH,

    /** muse-cloud 云端路径(M4 实现,Phase C 抛 NotImplementedError) */
    CLOUD_PATH,

    /** 三路都不可用,推理失败 */
    FALLBACK_ERROR;

    /** 用户可见路径标签 */
    val displayName: String
        get() = when (this) {
            FAST_PATH -> "本地快路径 (fast_path)"
            ORCHESTRATION_PATH -> "基座编排 (orchestration_path)"
            CLOUD_PATH -> "云端路径 (cloud_path)"
            FALLBACK_ERROR -> "不可用 (fallback_error)"
        }
}
