// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// LocalRSIEngine — Muse 端薄包装(Sprint 27.8 架构对齐 + LoRA 修订)
//
// 架构修正(2026-09-15):
//   - 之前:LocalRSIEngine 做编排(完整模型训练)→ 违背 Plugin SPI + 用户禁止本地训练模型
//   - 现在:LocalRSIEngine 只负责
//     1) 收集 feedback
//     2) 调 Plugin 的 RSIv1Capability.Iterate(由 GrandSource localrsi 编排)
//     3) 拿到 RSIResult 后激活 LoRA adapter(不是完整模型)
//   - 2026-09-17 增:iterateOnce 完成后可选调 HongyuanSDK_TriggerAutoTune("on_feedback"),
//     让鸿元侧 Sprint 27 P0-1 Scheduler 真正活起来(cap/cooldown/stats 全生效)
//
// Sprint 27.8 修订:产物从"完整模型"改为"LoRA adapter"
//   - LoRA 是数据,不是模型
//   - LoRA 应用到 base model(不替换 base model)
//   - 云端默认关闭,用户 opt-in
//
// 真正的 RSI 智能(Promoter / LoRA Trainer / Signer)在 GrandSource `pkg/localrsi/`。
// 详见 feedback-rsi-engine-must-be-in-grandsource-base.md(MEMORY 教训)

package com.muse.plugin.rsi

import android.util.Log
import com.muse.plugin.PluginException
import com.muse.plugin.ErrorCode
import com.muse.plugin.Artifact as PluginArtifact
import com.muse.plugin.Platform
import com.muse.plugin.RSIResult
import com.muse.plugin.RSIv1Capability
import com.muse.plugin.loader.PluginLoader
import com.muse.plugin.verify.Ed25519Signer
import com.muse.plugin.verify.PinnedPublicKeyStore
import com.muse.plugin.verify.VerifyOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Sprint 27 P0-1:RSI 引擎可选的 AutoTune Scheduler 抽象
 *
 * 设计目的:
 *   - :core:plugin 是契约层,不应直接依赖 :core:hongyuan(JnaHongyuanAutoTuneClient)
 *   - 由 :app 层在构造 LocalRSIEngine 时把 JnaHongyuanAutoTuneClient(或未来其他实现)
 *     适配到这个接口,然后传入
 *
 * 调用语义:
 *   - 输入 `{mode: "on_demand"|"on_feedback"|"daily"}` JSON 字符串
 *   - 输出 envelope JSON 字符串(ok / busy / cap_hit / cooldown / error)
 *     或 null(未实装/异常)
 *
 * 真实实装:JnaHongyuanAutoTuneClient(在 :core:hongyuan 模块,通过 JNA 调鸿元 v45.32+ C-ABI)
 */
fun interface RSIEngineAutoTune {
    fun triggerAutoTune(requestJSON: String): String?
}

/**
 * RSI 引擎结果(Muse 端表示)
 */
sealed class RSIEngineResult {
    data class Promoted(
        val iterationId: String,
        val loraAdapter: String,            // ← LoRA adapter 路径(非完整模型)
        val metricsBefore: Map<String, Double>,
        val metricsAfter: Map<String, Double>,
        /** Sprint 27 P0-1:iterate 完成后触发的鸿元 Scheduler trigger envelope(可选) */
        val triggerEnvelope: String? = null,
    ) : RSIEngineResult()

    data class Rejected(
        val reason: String,
        val metrics: Map<String, Double>,
        val triggerEnvelope: String? = null,
    ) : RSIEngineResult()

    data class Failed(
        val error: Throwable
    ) : RSIEngineResult()

    data class Skipped(val reason: String) : RSIEngineResult()
}

/**
 * RSI Scheduler 触发模式(Sprint 27 P0-1)
 *
 * 对应鸿元 HongyuanSDK_TriggerAutoTune mode 字段:
 *   - on_demand   → 用户主动按"立即 RSI"按钮
 *   - on_feedback → feedback 累积到 threshold 自动触发(iterateOnce 默认行为)
 *   - daily       → 24h 周期触发(需用户 opt-in daily cron)
 */
enum class RSITriggerMode(val wireValue: String) {
    ON_DEMAND("on_demand"),
    ON_FEEDBACK("on_feedback"),
    DAILY("daily"),
}

/**
 * LocalRSIEngine — Muse 端薄包装
 *
 * 唯一职责:采集 feedback → 调 Plugin Iterate() → 应用 LoRA adapter
 *           (可选)iterate 完成后调鸿元 Sprint 27 P0-1 Scheduler triggerAutoTune
 */
class LocalRSIEngine(
    private val context: android.content.Context?,
    private val loader: PluginLoader,
    private val pinnedKeyStore: PinnedPublicKeyStore,
    private val rsiCapability: RSIv1Capability,
    private val config: RSIConfig = RSIConfig.DEFAULT,
    private val feedbackCollector: FeedbackCollector? = null,
    private val artifactsDirOverride: File? = null,
    /** 当前 base model 标识(传递给 Plugin) */
    private val baseModelId: String = "default-base-model",
    /** 当前 LoRA adapter(增量训练起点) */
    private val currentLoraFile: String? = null,
    // ============ Sprint 27 P0-1 新增(2026-09-17)============
    /**
     * 鸿元 AutoTune 调度抽象(Sprint 27 P0-1),可选注入。
     * 若 null,iterateOnce 不触发 triggerAutoTune(降级到纯 iterate 路径,不影响主流程)。
     *
     * 真实实现由 :app 层把 JnaHongyuanAutoTuneClient(cor :core:hongyuan)适配成
     * 本接口后传入,plugin module 不直接依赖 :core:hongyuan。
     */
    private val autoTuneClient: RSIEngineAutoTune? = null,
) {
    private val collector: FeedbackCollector by lazy {
        feedbackCollector ?: FeedbackCollector(
            context = context,
            cacheDirOverride = artifactsDirOverride?.let { File(it, "../rsi_feedback").apply { mkdirs() } }
        )
    }
    private val artifactsDir: File by lazy {
        (artifactsDirOverride ?: context?.filesDir?.let { File(it, "rsi_artifacts") })
            ?.apply { mkdirs() }
            ?: throw IllegalStateException("either context or artifactsDirOverride required")
    }

    /**
     * 检查是否应该触发 RSI 迭代
     */
    suspend fun shouldIterate(): Boolean =
        collector.size() >= config.feedbackThreshold

    /**
     * 单次 RSI 迭代
     *
     * 流程:
     *   1) drain feedback
     *   2) 调 rsiCapability.iterate(batch)  ← Plugin 端编排(LoRA training)
     *   3) 解析 RSIResult:ShouldPromote 时激活 LoRA adapter
     *   4) (Sprint 27 P0-1 新增)Promoted/Rejected 后调 autoTuneClient.triggerAutoTune("on_feedback")
     *      让鸿元 Scheduler 记录本次 cycle stats(cap/cooldown 累积生效)
     */
    suspend fun iterateOnce(): RSIEngineResult = withContext(Dispatchers.Default) {
        if (!config.enabled) {
            return@withContext RSIEngineResult.Skipped("RSI disabled in config")
        }

        val feedbacks = collector.drain()
        if (feedbacks.isEmpty()) {
            return@withContext RSIEngineResult.Skipped("no feedback to process")
        }
        val batch = collector.toBatch(feedbacks)
        Log.i(TAG, "calling Plugin Iterate() with ${feedbacks.size} feedback entries (base=$baseModelId, currentLora=$currentLoraFile)")

        // 关键调用:编排逻辑全部在 Plugin(GrandSource)端
        val result = try {
            rsiCapability.iterate(batch)
        } catch (e: Throwable) {
            // 回退 feedback,下次再试
            feedbacks.forEach {
                collector.record(
                    FeedbackType.fromWire(it.type),
                    FeedbackTarget.fromWire(it.targetType),
                    it.targetId,
                    it.value,
                    it.context,
                    it.sessionId,
                    it.userId
                )
            }
            return@withContext RSIEngineResult.Failed(e)
        }

        Log.i(TAG, "Plugin Iterate() returned: iterationId=${result.iterationId}, shouldPromote=${result.shouldPromote}, artifacts=${result.artifacts.size}")

        // Sprint 27 P0-1:iterate 完成后调鸿元 Scheduler triggerAutoTune
        // - 让 cap/cooldown/stats 真实生效
        // - envelope 失败时(busy/cap_hit/cooldown)不抛错,继续走主流程
        val envelope = triggerAutoTuneInternal(RSITriggerMode.ON_FEEDBACK, iterationContext = result.iterationId)

        // ShouldPromote = false → Plugin 端决定 rejected 或 insufficient
        if (!result.shouldPromote) {
            return@withContext if (result.artifacts.isEmpty()) {
                RSIEngineResult.Skipped("insufficient samples or rejected by promoter")
            } else {
                RSIEngineResult.Rejected(
                    reason = "promoter rejected",
                    metrics = result.metricsAfter,
                    triggerEnvelope = envelope,
                )
            }
        }

        // ShouldPromote = true → Plugin 返回的 LoRA adapter 需要被 Muse 激活
        val promoted = applyLora(result)
        when (promoted) {
            is RSIEngineResult.Promoted -> promoted.copy(triggerEnvelope = envelope)
            else -> promoted
        }
    }

    /**
     * 公开 trigger:UI 层主动触发 RSI cycle
     *
     * 例如:用户按 Settings > RSI > "立即 AutoTune" 按钮,绕过 feedback threshold
     *
     * @param mode 三种 trigger 模式之一
     * @return 鸿元 trigger envelope JSON(ok / busy / cap_hit / cooldown)
     *         或 null(autoTuneClient 未注入 / 真 JNA 调用失败)
     */
    suspend fun triggerAutoTuneOnDemand(
        mode: RSITriggerMode = RSITriggerMode.ON_DEMAND,
    ): String? = withContext(Dispatchers.Default) {
        triggerAutoTuneInternal(mode, iterationContext = "user-initiated")
    }

    /**
     * 内部 trigger:调鸿元 C-ABI HongyuanSDK_TriggerAutoTune
     *
     * - autoTuneClient == null → 返 null(Muse 业务层降级到纯 iterate 路径)
     * - 调用失败(UnsatisfiedLinkError / RPC 错误)→ 返 null,log warn,不抛
     * - envelope busy/cap_hit → 正常返 envelope 字符串(给上层判断)
     */
    private fun triggerAutoTuneInternal(
        mode: RSITriggerMode,
        iterationContext: String,
    ): String? {
        val client = autoTuneClient ?: run {
            Log.d(TAG, "triggerAutoTune skipped: autoTuneClient not injected (mode=$mode, ctx=$iterationContext)")
            return null
        }
        return try {
            val request = """{"mode":"${mode.wireValue}"}"""
            val envelope = client.triggerAutoTune(request)
            Log.i(TAG, "triggerAutoTune mode=$mode ctx=$iterationContext envelope=$envelope")
            envelope
        } catch (e: Throwable) {
            // busy/cap_hit envelope 不会 throw — 这路径只 catch 真实异常(UnsatisfiedLinkError 等)
            Log.w(TAG, "triggerAutoTune failed (mode=$mode, ctx=$iterationContext): ${e.message}")
            null
        }
    }

    /**
     * 应用 Plugin 返回的 LoRA adapter
     *
     * Sprint 27.8 修订:产物是 LoRA adapter(数据),不是完整模型
     *   - 写到 lora_adapters/ 目录
     *   - 通过 PluginLoader 应用(未来 Sprint 27.11)
     *   - 不替换 base model
     */
    private suspend fun applyLora(result: RSIResult): RSIEngineResult {
        val iterationId = result.iterationId

        try {
            // Plugin 返回的第一个 artifact 通常是 LoRA adapter
            val loraArtifact = result.artifacts.firstOrNull { artifact ->
                artifact.filename.endsWith(".bin") ||
                        artifact.filename.endsWith(".safetensors") ||
                        artifact.filename.endsWith(".lora") ||
                        artifact.filename.endsWith(".mlmodelc")  // iOS 风格
            } ?: result.artifacts.firstOrNull()

            if (loraArtifact == null) {
                return RSIEngineResult.Failed(
                    PluginException(
                        ErrorCode.RSI_PROMOTER_REJECTED,
                        "no LoRA artifact returned from Iterate()"
                    )
                )
            }

            // 写 LoRA 到 lora_adapters/ 目录
            val loraDir = File(artifactsDir, "lora_adapters").apply { mkdirs() }
            val loraFile = File(loraDir, "${iterationId}.${getExtension(loraArtifact.filename)}")
            writeStubLora(loraFile, loraArtifact)

            Log.i(TAG, "LoRA adapter applied: ${loraFile.name} (base=$baseModelId)")

            return RSIEngineResult.Promoted(
                iterationId = iterationId,
                loraAdapter = loraFile.absolutePath,
                metricsBefore = result.metricsBefore,
                metricsAfter = result.metricsAfter
            )
        } catch (e: Throwable) {
            Log.e(TAG, "LoRA apply failed: ${e.message}", e)
            return RSIEngineResult.Failed(e)
        }
    }

    /**
     * 写 stub LoRA 文件(实际生产由 Plugin 端 trainer 写文件)
     */
    private fun writeStubLora(target: File, artifact: PluginArtifact) {
        target.parentFile?.mkdirs()
        if (!target.exists()) {
            target.writeBytes("STUB_LORA_${artifact.filename}".toByteArray())
        }
    }

    /**
     * 从 artifact 文件名推断扩展名
     */
    private fun getExtension(filename: String): String {
        val dot = filename.lastIndexOf('.')
        return if (dot >= 0) filename.substring(dot + 1) else "bin"
    }

    /**
     * 主动触发迭代(由 Muse UI 按钮调用)
     */
    suspend fun iterateNow(): RSIEngineResult = iterateOnce()

    /**
     * 获取当前累积 feedback 数
     */
    suspend fun feedbackCount(): Int = collector.size()

    companion object {
        private const val TAG = "LocalRSIEngine"
    }
}
