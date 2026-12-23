// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// LoRAService — LoRA Capability Service(Sprint 27.11)
//
// 职责:
//   - LoRATrainingCapability 实现(Mock 训练)
//   - LoRAApplyCapability 实现(Mock 应用)
//   - 协调 LoRARepository + Plugin SPI
//
// Sprint 27.11 当前:MOCK 实现(单元测试用)
// Sprint 27.11+:对接真实 ML framework
//   - iOS:CoreML MLUpdateTask
//   - Android:TFLite IncrementalTraining
//   - Desktop:ONNX Runtime

package com.muse.plugin.rsi

import android.util.Log
import com.muse.plugin.LoRAApplyCapability
import com.muse.plugin.LoRAHyperParams
import com.muse.plugin.LoRAInfo
import com.muse.plugin.LoRATrainRequest
import com.muse.plugin.LoRATrainResult
import com.muse.plugin.LoRATrainingCapability
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * LoRAService — Muse 端 LoRA capability 服务
 *
 * 当前:MOCK 实现(Sprint 27.11 完成架构)
 * 后续:对接 CoreML/TFLite/ONNX 真实 ML framework
 */
class LoRAService(
    private val repository: LoRARepository,
    private val mockMode: Boolean = true
) : LoRATrainingCapability, LoRAApplyCapability {

    override val name: String = "lora_service"
    override val version: String = "1.0"

    @Volatile
    private var currentActiveLora: LoRAInfo? = null

    // ============ LoRATrainingCapability ============

    /**
     * 端侧 LoRA 训练(Mock)
     *
     * 实装后接 CoreML MLUpdateTask / TFLite
     */
    override suspend fun trainLoRA(req: LoRATrainRequest): LoRATrainResult =
        withContext(Dispatchers.Default) {
            if (!mockMode) {
                throw NotImplementedError(
                    "Real LoRA training requires platform-specific ML framework. " +
                    "Use mockMode=true for testing."
                )
            }

            Log.i(TAG, "trainLoRA start: baseModelId=${req.baseModelId}, " +
                "feedbackCount=${req.feedback.entries.size}, " +
                "hyperParams=${req.hyperParams}")

            // 1) Mock:模拟训练耗时(根据 epochs 估算)
            val mockTrainingMs = (req.hyperParams.epochs * req.feedback.entries.size * 0.5).toLong()

            // 2) Mock:写一个 stub LoRA 文件到 outputDir
            val outputDir = File(req.outputDir).apply { mkdirs() }
            val loraFile = File(outputDir, "lora_${System.currentTimeMillis()}.bin")
            loraFile.writeBytes(
                "MOCK_LORA_ADAPTER\nbase=${req.baseModelId}\nepochs=${req.hyperParams.epochs}".toByteArray()
            )

            // 3) Mock:模拟训练指标
            val metricsAfter = mapOf(
                "accuracy" to 0.78,
                "kappa" to 0.75,
                "loss" to 0.05
            )

            // 4) 注册到 repository
            val source = LoRAInfo.SOURCE_LOCAL_TRAIN
            val info = repository.register(
                loraFile = loraFile,
                source = source,
                baseModelId = req.baseModelId,
                kappa = 0.75,
                personaId = req.personaId,
            )

            LoRATrainResult(
                loraFile = info.file,
                baseModelId = req.baseModelId,
                trainingLoss = 0.05,
                trainingDurationMs = mockTrainingMs,
                metricsAfter = metricsAfter
            ).also {
                Log.i(TAG, "trainLoRA done: ${it.loraFile}, duration=${it.trainingDurationMs}ms")
            }
        }

    // ============ LoRAApplyCapability ============

    /**
     * 应用 LoRA(切换激活的 LoRA)
     */
    override suspend fun applyLoRA(loraFile: String) {
        withContext(Dispatchers.Default) {
            // 1) 找到对应的 LoRA
            val all = repository.listAll()
            val target = all.firstOrNull { it.file == loraFile }
                ?: throw IllegalArgumentException("LoRA not found: $loraFile")

            // 2) 注册/激活
            // 实际生产:这里需要调用 ML framework 的 ApplyLoRA API
            // 当前 mock:仅切换注册表状态
            val entry = all.indexOfFirst { it.file == loraFile }
            if (entry < 0) {
                throw IllegalStateException("LoRA disappeared")
            }
            currentActiveLora = target
            repository.setActive(target.name)  // 用 name 作为 id

            Log.i(TAG, "applyLoRA: ${target.name} (${target.source})")
        }
    }

    /**
     * 列出所有可用 LoRA
     */
    override fun listAdapters(): List<LoRAInfo> {
        return repository.listAll()
    }

    /**
     * 选择激活的 LoRA(可热切换)
     */
    override suspend fun selectAdapter(name: String) {
        withContext(Dispatchers.Default) {
            val all = repository.listAll()
            val target = all.firstOrNull { it.name == name }
                ?: throw IllegalArgumentException("LoRA not found by name: $name")
            applyLoRA(target.file)
        }
    }

    /**
     * 当前激活的 LoRA
     */
    override fun currentAdapter(): LoRAInfo? {
        return currentActiveLora ?: repository.getActive()
    }

    // ============ 记忆 4.2:人格作用域绑定 ============

    /** 列出该人格可用的 LoRA(绑定该人格或全局未绑定) */
    fun listAdaptersForPersona(personaId: String): List<LoRAInfo> =
        repository.listByPersona(personaId)

    /** 把 LoRA 绑定到人格作用域 */
    fun bindAdapterToPersona(name: String, personaId: String): LoRAInfo {
        val target = repository.listAll().firstOrNull { it.name == name }
            ?: throw IllegalArgumentException("LoRA not found by name: $name")
        return repository.bindPersonaByFile(target.file, personaId)
    }

    /** 为指定人格激活 LoRA(不跨人格串用) */
    suspend fun selectAdapterForPersona(name: String, personaId: String) {
        withContext(Dispatchers.Default) {
            val target = repository.listAll().firstOrNull { it.name == name }
                ?: throw IllegalArgumentException("LoRA not found by name: $name")
            repository.setActiveForPersonaByFile(target.file, personaId)
        }
    }

    /** 查询指定人格当前激活的 LoRA */
    fun currentAdapterFor(personaId: String): LoRAInfo? =
        repository.getActiveForPersona(personaId)

    companion object {
        private const val TAG = "LoRAService"
    }
}
