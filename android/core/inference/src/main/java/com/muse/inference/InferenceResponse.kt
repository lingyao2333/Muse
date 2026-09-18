// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// InferenceResponse — 推理响应
//
// Phase M redesign: 加 source 字段(鸿元 HybridDispatcher 实际命中的 provider 类别)
//   - "cache": 缓存命中
//   - "local": 本地真推理(MuseLocalProvider / Qwen3.8 GGUF)
//   - "remote": 远程推理(MuseRemoteProvider / MuseCloud)
//   - "hybrid": 多 provider 组合(降级链)
//
// UI 用 source 显示小角标:`via 鸿元 本地` / `via 鸿元 缓存` / `via 鸿元 云端` / `via 鸿元 混合`

package com.muse.inference

/**
 * 推理响应(Backend → Router → ViewModel)
 *
 * @param path 实际走的推理路径(诊断/记账用)
 * @param content 推理输出内容
 * @param tokensUsed 推理消耗的 token 数(ASSISTANT 侧)
 * @param inferenceTimeMs 推理耗时(毫秒)
 * @param memoryKeysWritten 推理过程中自动写入记忆的 key 列表
 * @param source 鸿元 dispatcher 实际命中的 provider 类别(UI 显示用)
 */
data class InferenceResponse(
    val path: InferencePath,
    val content: String,
    val tokensUsed: Int,
    val inferenceTimeMs: Long,
    val memoryKeysWritten: List<String> = emptyList(),
    val source: String = "local",
)
