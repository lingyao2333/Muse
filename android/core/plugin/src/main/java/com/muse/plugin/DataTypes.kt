// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// 请求/响应数据类型(对齐 sdkshared/capabilities.go)
// Sprint 27.1:契约层

package com.muse.plugin

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

// ============================================================================
// Inference
// ============================================================================

@Serializable
data class InferenceRequest(
    val id: String,
    val model: String,
    val messages: List<ChatMessage>,
    val tools: List<Tool> = emptyList(),
    val temperature: Double = 0.7,
    val maxTokens: Int = 2048,
    val stream: Boolean = false,
    val extra: JsonElement? = null
)

@Serializable
data class InferenceResponse(
    val id: String,
    val model: String,
    val content: String,
    val toolCalls: List<ToolCall> = emptyList(),
    val usage: Usage = Usage(),
    val stopReason: String = "end_turn",
    val cached: Boolean = false
)

@Serializable
data class StreamChunk(
    val id: String,
    val delta: String,
    val done: Boolean = false,
    val stopReason: String? = null
)

@Serializable
data class ChatMessage(
    val role: String,  // "system" / "user" / "assistant" / "tool"
    val content: String,
    val name: String? = null,
    val toolCallId: String? = null
)

@Serializable
data class Tool(
    val name: String,
    val description: String,
    val parameters: JsonElement
)

@Serializable
data class ToolCall(
    val id: String,
    val name: String,
    val arguments: String  // JSON string
)

@Serializable
data class Usage(
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val totalTokens: Int = 0
)

// ============================================================================
// Decide(GAP-5)
// ============================================================================

@Serializable
data class DecisionRequest(
    val id: String,
    val prompt: String,
    val privacyLevel: Int,            // 0-100,越高越私有
    val complexity: Int,              // 0-100,越高越复杂
    val latencyBudgetMs: Int = 5000,
    val costBudgetUsd: Double = 0.01,
    val extra: JsonElement? = null
)

@Serializable
data class DecisionResponse(
    val shouldDelegate: Boolean,
    val strategy: String,             // "LOCAL_FIRST" / "OFFLINE_ONLY" / "REMOTE_FIRST" / "HYBRID_AUTO"
    val confidence: Double,
    val reason: String,
    val fallbackRule: String? = null,
    val fallbackChain: List<String> = emptyList(),
    val matchedRule: String? = null,
    val intent: String? = null,
    val mode: String? = null
)

// ============================================================================
// Memory(GAP-3)
// ============================================================================

@Serializable
data class MemoryEntry(
    val entryUuid: String,
    val namespace: String,            // "user:preference:coding_style"
    val content: String,
    val mimeType: String = "text/plain",
    val embedding: List<Float> = emptyList(),
    val metadata: JsonElement? = null,
    val trustLevel: Int = 80,         // 0-100,反投毒
    val createdAt: Long = 0,          // unix nano
    // GAP-3 retrieve 字段
    val matchType: String? = null,
    val score: Double? = null,
    val rank: Int? = null
)

@Serializable
data class Query(
    val namespace: String,
    val topK: Int = 10,
    val threshold: Double = 0.7,
    val embedding: List<Float> = emptyList(),
    val text: String? = null
)

// ============================================================================
// Feedback / Kappa / RSI
// ============================================================================

@Serializable
data class FeedbackBatch(
    val sessionId: String,
    val userId: String,
    val entries: List<FeedbackEntry>,
    val collectedAt: Long = 0
)

@Serializable
data class FeedbackEntry(
    val type: String,                 // "accept" / "reject" / "edit" / "skip"
    val targetId: String,
    val targetType: String,           // "persona_response" / "route_decision" / "kappa"
    val value: Double,                // 0.0-1.0
    val context: JsonElement? = null,
    val timestamp: Long = 0
)

@Serializable
data class KappaResult(
    val sessionId: String,
    val overall: Double,              // 0.0-1.0
    val perAxis: Map<String, Double> = emptyMap(),
    val computedAt: Long = 0
)

@Serializable
data class RSIResult(
    val iterationId: String,
    val artifacts: List<Artifact> = emptyList(),
    val metricsBefore: Map<String, Double> = emptyMap(),
    val metricsAfter: Map<String, Double> = emptyMap(),
    val durationMs: Long = 0,
    val shouldPromote: Boolean = false
)

// ============================================================================
// LoRA(Sprint 27.11)
// ============================================================================

@Serializable
data class LoRAHyperParams(
    val learningRate: Double = 0.001,
    val batchSize: Int = 4,
    val epochs: Int = 3,
    val rank: Int = 8,
    val alpha: Double = 16.0
)

@Serializable
data class LoRATrainRequest(
    val baseModelId: String,
    val currentLoraFile: String? = null,
    val feedback: FeedbackBatch,
    val outputDir: String,
    val hyperParams: LoRAHyperParams = LoRAHyperParams(),
    /** 记忆 4.2:所属人格作用域(如 "persona-MASTER"),null = 全局 */
    val personaId: String? = null
)

@Serializable
data class LoRATrainResult(
    val loraFile: String,
    val baseModelId: String,
    val trainingLoss: Double = 0.0,
    val trainingDurationMs: Long = 0,
    val metricsAfter: Map<String, Double> = emptyMap()
)

@Serializable
data class LoRAInfo(
    val name: String,
    val file: String,
    val sizeBytes: Long = 0,
    val createdAt: Long = 0,
    val source: String = "local_train",  // "local_train" / "user_import" / "cloud_pushed"
    val baseModelId: String = "",
    val kappa: Double = 0.0,
    /** 记忆 4.2:绑定的人格作用域(如 "persona-MASTER"),null = 全局未绑定 */
    val personaId: String? = null
) {
    companion object {
        const val SOURCE_LOCAL_TRAIN = "local_train"
        const val SOURCE_USER_IMPORT = "user_import"
        const val SOURCE_CLOUD_PUSHED = "cloud_pushed"
    }
}
