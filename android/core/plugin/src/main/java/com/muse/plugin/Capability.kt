// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Capability 通用接口 + 9 个子接口定义
// Sprint 27.1:对齐 sdkshared/capabilities.go

package com.muse.plugin

/**
 * Capability 通用接口
 *
 * 每个 Capability 实例代表 Plugin 提供的某种能力。
 * 通过 Manifest.capabilities 列表声明,通过 Plugin.capabilities() 方法返回实例。
 */
interface Capability {
    /** 能力名(用于 Loader 路由匹配) */
    val name: String

    /** 能力版本(独立于 Plugin 版本) */
    val version: String
}

/**
 * InferenceCapability 同步推理能力
 *
 * 对应 Manifest capability: "infer"
 */
interface InferenceCapability : Capability {
    suspend fun infer(req: InferenceRequest): InferenceResponse
}

/**
 * InferenceStreamCapability 流式推理能力
 *
 * 对应 Manifest capability: "infer_stream"
 */
interface InferenceStreamCapability : Capability {
    suspend fun inferStream(
        req: InferenceRequest,
        onChunk: suspend (StreamChunk) -> Unit
    ): String  // 返回 inference id,用于 cancel

    suspend fun cancel(id: String): Boolean
}

/**
 * MemoryCapability 记忆能力
 *
 * 对应 Manifest capability: "memory_store" / "memory_retrieve" / "memory_evolve"
 */
interface MemoryCapability : Capability {
    suspend fun store(entry: MemoryEntry): Boolean
    suspend fun retrieve(query: Query): List<MemoryEntry>
    suspend fun evolve(threshold: Int): Boolean
}

/**
 * DecideCapability 双模型决策能力(GAP-5)
 *
 * 对应 Manifest capability: "decide"
 */
interface DecideCapability : Capability {
    suspend fun decide(req: DecisionRequest): DecisionResponse
}

/**
 * KappaCapability κ 度量计算能力
 *
 * 对应 Manifest capability: "kappa_compute"
 */
interface KappaCapability : Capability {
    suspend fun compute(batch: FeedbackBatch): KappaResult
}

/**
 * RSIv1Capability RSI L1 闭环能力(Sprint 27.8 本地 RSI 主路径)
 *
 * 对应 Manifest capability: "rsil1_iterate"
 *
 * 注意:训练可能耗时较长(分钟级),应支持超时控制
 */
interface RSIv1Capability : Capability {
    suspend fun iterate(batch: FeedbackBatch): RSIResult
}

/**
 * CancelCapability 通用取消能力
 *
 * 对应 Manifest capability: "cancel"
 */
interface CancelCapability : Capability {
    suspend fun cancel(id: String): Boolean
}

/**
 * LoRATrainingCapability LoRA 端侧训练能力(Sprint 27.11)
 *
 * 不训练完整模型,只训练 LoRA adapter(数据级)
 * LoRA 是适配知识,不是 IQ
 *
 * 对应 Manifest capability: "lora_train"
 */
interface LoRATrainingCapability : Capability {
    override val name: String get() = "lora_train"
    override val version: String get() = "1.0"

    suspend fun trainLoRA(req: LoRATrainRequest): LoRATrainResult
}

/**
 * LoRAApplyCapability LoRA 应用能力(Sprint 27.11)
 *
 * 应用 LoRA adapter 到当前 base model
 * LoRA 是"叠加"在 base model 上的知识,不影响 base model
 *
 * 对应 Manifest capability: "lora_apply"
 */
interface LoRAApplyCapability : Capability {
    override val name: String get() = "lora_apply"
    override val version: String get() = "1.0"

    suspend fun applyLoRA(loraFile: String)
    fun listAdapters(): List<LoRAInfo>
    suspend fun selectAdapter(name: String)
    fun currentAdapter(): LoRAInfo?
}
