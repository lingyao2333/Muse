// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// HongyuanHybridProvider — 鸿元基座 HybridDispatcher Provider 接口契约
//
// 背景:鸿元 SDK v45.x `sdkshared/hybrid.go` 已实现 cache/local/remote 三 provider
// 调度架构,但 `RegisterHybridDispatcher` 仅 Go-side 内部 API(C-ABI 缺口 GAP-1)。
// Muse 这边按"目标态"先实现接口契约,等鸿元 v45.3+ 暴露 C-ABI 直接 swap 实现。
//
// 三 provider 语义:
// - cache: 缓存命中查询(零代价,50ms 超时)— Muse 用 core/memory TieredStore
// - local: 本地真推理 — Muse 用 core/llama + Qwen3.8 GGUF
// - remote: 远程推理 — Muse 用 MuseCloud HTTP / 用户第三方 API Key
//
// Muse 端短期实现:
// 1. MuseLocalProvider — 直接调 MuseLlamaRuntime(已有)
// 2. MuseCacheProvider — 查 Room MemoryItem Top-K
// 3. MuseRemoteProvider — 调 MuseCloud HTTP(Phase M4)
//
// 长期:这三个实现都通过鸿元 C-ABI 注入到 HongyuanSDK_HybridDispatcher,
// Muse 端 InferenceRouter/FastPathBackend 改为薄壳。

package com.muse.protocol.hongyuan

import com.muse.protocol.HybridResponse
import kotlinx.coroutines.flow.Flow

/**
 * 鸿元 HybridDispatcher Provider 接口契约(Muse 端)
 *
 * 实现这个接口 = Muse 端把自己的推理/检索能力暴露给鸿元 dispatcher
 */
interface HongyuanHybridProvider {

    /**
     * Provider 名称(用于 UI 显示 + 鸿元 dispatcher 日志)
     *
     * 例如: "muse-local-qwen3.8" / "muse-cache-memory" / "muse-remote-musecloud"
     */
    fun name(): String

    /**
     * Provider 当前是否可用
     *
     * 例: MuseLocalProvider 在 GGUF 未下载时返回 false
     */
    fun available(): Boolean

    /**
     * 同步推理(鸿元 dispatcher 在 cache miss / 强制 local / 强制 remote 时调)
     *
     * @param request 完整 Hybrid 请求(prefix, prompt, maxTokens, temperature, mode, ...)
     * @return HybridResponse 含 output / source / latencyMs;
     *         null = miss/unavailable,dispatcher 应降级到下一 provider
     */
    suspend fun complete(request: HybridRequest): HybridResponse?

    /**
     * 流式推理(鸿元 dispatcher 在 streaming 模式下调)
     *
     * 短期 Muse 不实现,返回 throw NotImplementedError;鸿元 dispatcher 走同步路径
     */
    fun stream(request: HybridRequest): Flow<String> {
        throw NotImplementedError("Provider ${name()} 暂不支持流式")
    }
}

/**
 * 鸿元 HybridRequest 协议(Muse 端)
 *
 * 短期在 Muse 内部流转;长期通过鸿元 C-ABI HybridComplete(prefix, input, mode) 桥接
 */
data class HybridRequest(
    /** 鸿元 dispatcher 识别 prefix,例如 "muse:fastpath" */
    val prefix: String,

    /** 完整 prompt(已含 system + 记忆 + 用户输入)— Muse 端拼好,鸿元不参与拼装 */
    val prompt: String,

    /** HybridMode 枚举 0-4 (auto / online / offline / offline-first / online-first) */
    val mode: Int,

    /** 推理参数 */
    val maxTokens: Int = 512,
    val temperature: Float = 0.7f,

    /** 上下文(可选,Muse 端用于元数据透传) */
    val personaId: String? = null,
    val sessionId: String? = null,

    /**
     * 当前 persona 是否 PRIVATE(Sprint 42 接入 GAP-1)
     *
     * 防御双层:MuseHybridDispatcher 按 mode=Offline 短路已经过滤一次;
     * 这里 MuseRemoteProvider 再做一次显式 check → PRIVATE 立即 return null
     * (PrivacyHint 铁律:PRIVATE 永远只走本地模型)
     *
     * 上层 FastPathBackend 拼 HybridRequest 时根据 request.personaType 填入
     */
    val isPrivate: Boolean = false,

    /**
     * 消息内容类型(对应 ContentType 的 ordinal:TEXT=0 / IMAGE=1 / VOICE=2)
     *
     * 采集层落地后新增:VOICE 的 prompt 里带的是音频 URI,不是文本,
     * MuseLocalProvider 需要知道该先做本地 ASR 再交给 LLM。
     */
    val contentType: Int = 0,

    /** 附件的 content:// 或 file:// URI;仅 IMAGE/VOICE 非空 */
    val attachmentUri: String? = null,
)
