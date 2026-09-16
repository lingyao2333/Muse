// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// JnaCapabilityAdapters — 6 个 Capability 适配器(Sprint 27.3)
//
// 每个适配器把 JnaSdkBridge 的方法包装为 Plugin SPI Capability 接口

package com.muse.plugin.loader.jna

import com.muse.plugin.DecideCapability
import com.muse.plugin.DecisionRequest
import com.muse.plugin.DecisionResponse
import com.muse.plugin.FeedbackBatch
import com.muse.plugin.InferenceCapability
import com.muse.plugin.InferenceRequest
import com.muse.plugin.InferenceResponse
import com.muse.plugin.InferenceStreamCapability
import com.muse.plugin.KappaCapability
import com.muse.plugin.KappaResult
import com.muse.plugin.MemoryCapability
import com.muse.plugin.MemoryEntry
import com.muse.plugin.PluginException
import com.muse.plugin.ErrorCode
import com.muse.plugin.Query
import com.muse.plugin.RSIResult
import com.muse.plugin.RSIv1Capability
import com.muse.plugin.StreamChunk

class JnaInferenceCapability(private val bridge: JnaSdkBridge) : InferenceCapability {
    override val name = "infer"
    override val version = "1.0"
    override suspend fun infer(req: InferenceRequest): InferenceResponse =
        try {
            bridge.inferSync(req)
        } catch (e: Throwable) {
            throw PluginException(
                ErrorCode.INTERNAL_ERROR,
                "infer failed: ${e.message}",
                e
            )
        }
}

class JnaInferenceStreamCapability(private val bridge: JnaSdkBridge) : InferenceStreamCapability {
    override val name = "infer_stream"
    override val version = "1.0"
    override suspend fun inferStream(
        req: InferenceRequest,
        onChunk: suspend (StreamChunk) -> Unit
    ): String {
        var firstError: Throwable? = null
        val id = bridge.inferStream(req) { chunk ->
            try {
                // 桥接同步回调 → suspend 回调
                // 注:此处简化,实际需要 Coroutine 上下文
            } catch (e: Throwable) {
                firstError = e
            }
        }
        firstError?.let { throw it }
        return id
    }

    override suspend fun cancel(id: String): Boolean = bridge.cancelInference(id)
}

class JnaMemoryCapability(private val bridge: JnaSdkBridge) : MemoryCapability {
    override val name = "memory"
    override val version = "1.0"

    override suspend fun store(entry: MemoryEntry): Boolean {
        if (!bridge.storeMemory(entry)) {
            throw PluginException(ErrorCode.MEMORY_QUOTA_EXCEEDED, "store failed")
        }
        return true
    }

    override suspend fun retrieve(query: Query): List<MemoryEntry> =
        bridge.retrieveMemory(query)

    override suspend fun evolve(threshold: Int): Boolean = bridge.evolveMemory(threshold)
}

class JnaDecideCapability(private val bridge: JnaSdkBridge) : DecideCapability {
    override val name = "decide"
    override val version = "1.0"
    override suspend fun decide(req: DecisionRequest): DecisionResponse =
        try {
            bridge.decide(req)
        } catch (e: Throwable) {
            throw PluginException(
                ErrorCode.INTERNAL_ERROR,
                "decide failed: ${e.message}",
                e
            )
        }
}

class JnaKappaCapability(private val bridge: JnaSdkBridge) : KappaCapability {
    override val name = "kappa_compute"
    override val version = "1.0"
    override suspend fun compute(batch: FeedbackBatch): KappaResult =
        try {
            bridge.computeKappa(batch)
        } catch (e: Throwable) {
            throw PluginException(
                ErrorCode.INTERNAL_ERROR,
                "kappa compute failed: ${e.message}",
                e
            )
        }
}

class JnaRSIv1Capability(private val bridge: JnaSdkBridge) : RSIv1Capability {
    override val name = "rsil1_iterate"
    override val version = "1.0"
    override suspend fun iterate(batch: FeedbackBatch): RSIResult =
        try {
            bridge.rsiIterate(batch)
        } catch (e: PluginException) {
            throw e
        } catch (e: Throwable) {
            throw PluginException(
                ErrorCode.INTERNAL_ERROR,
                "rsi iterate failed: ${e.message}",
                e
            )
        }
}
