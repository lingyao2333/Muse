// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// InferencePath — 推理路径枚举

package com.muse.inference

/**
 * 推理路径
 *
 * 详细决策表见 .harness/docs/inference-routing.md §2.2
 * (云端路径 CLOUD_PATH 已于 2026-09-29 随云端推理档退役删除)
 */
enum class InferencePath {
    /** 本地推理(Phase C mock 走 HongyuanSDK.Complete;Phase E 接 llama.cpp) */
    FAST_PATH,

    /** 鸿元 AgentRun 编排(工具调用/多步规划;Phase C mock) */
    ORCHESTRATION_PATH,

    /** 推理路径都不可用,失败 */
    FALLBACK_ERROR;

    /** 用户可见路径标签 */
    val displayName: String
        get() = when (this) {
            FAST_PATH -> "本地快路径 (fast_path)"
            ORCHESTRATION_PATH -> "基座编排 (orchestration_path)"
            FALLBACK_ERROR -> "不可用 (fallback_error)"
        }
}
