// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// RSISchedulerService — Sprint 27 P0-1 鸿元 Scheduler UI 入口
//
// 职责:把 Muse UI(Settings → "立即 RSI")触发转成对鸿元 HongyuanSDK_TriggerAutoTune
// C-ABI 调用,通过 JnaHongyuanAutoTuneClient + RSIEngineAutoTune adapter 实现。
//
// 架构:
//   UI Button → SettingsViewModel.triggerRsiOnDemand()
//     → RSISchedulerService.triggerOnDemand()
//       → JnaHongyuanAutoTuneClient.triggerAutoTune("""{"mode":"on_demand"}""")
//         → 鸿元 C-ABI HongyuanSDK_TriggerAutoTune
//
// 任务 6.2 实装:Sprint 27 P0-1 鸿元 Scheduler 在 Muse Android UI 层首次端到端接通。
//   - 真 JNA round-trip 在 13 + 25 + 8 = 46 个 instrumentedTest 验证过(任务 4.1 + 8.6 + 9.1)
//   - 本 commit 让 UI 按钮可以真触发,而不是 mock 路径
//
// 容错:
//   - JNA 调用失败(UnsatisfiedLinkError / 真 JNA 不可用)→ 返 TriggerResult(false, reason, null)
//   - 鸿元 Scheduler 返 envelope busy/cap_hit → 不抛,让 UI 显示具体状态
//   - 全程不阻塞 UI 线程(IO dispatcher)
//
// 设计决策:放在 :feature:settings 模块而不是 :app,避免跨模块 Hilt KSP 解析问题。
//   SettingsViewModel 在 :feature:settings,RSISchedulerService 也在 :feature:settings,
//   KSP 单模块内完整解析。

package com.muse.feature.settings.rsi

import com.hongyuan.sdk.HongyuanInstance
import com.hongyuan.sdk.HongyuanSDK
import com.hongyuan.sdk.v45.JnaHongyuanAutoTuneClient
import com.muse.plugin.rsi.RSIEngineAutoTune
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RSISchedulerService @Inject constructor(
    private val autoTuneClient: JnaHongyuanAutoTuneClient,
) {

    suspend fun triggerOnDemand(): TriggerResult = withContext(Dispatchers.IO) {
        try {
            val envelope = autoTuneClient.triggerAutoTune("""{"mode":"on_demand"}""")
            envelope?.let { parseEnvelope(it) } ?: TriggerResult(
                ok = false,
                reason = "鸿元未返回 envelope(Sprint 27.7+ 待实装或 .so 缺失)",
                rawEnvelope = null,
            )
        } catch (e: UnsatisfiedLinkError) {
            // 用 System.err 而非 android.util.Log:unit test 不 mock Log,后者会抛 Stub! RuntimeException
            System.err.println("[$TAG] JNA UnsatisfiedLinkError: ${e.message}")
            TriggerResult(
                ok = false,
                reason = "鸿元 SDK 未加载(emulator 上需先确保 hongyuan-sdk.aar 注入)",
                rawEnvelope = null,
            )
        } catch (e: Throwable) {
            System.err.println("[$TAG] triggerOnDemand failed: ${e.message}")
            e.printStackTrace()
            TriggerResult(
                ok = false,
                reason = e.message ?: e.javaClass.simpleName,
                rawEnvelope = null,
            )
        }
    }

    /**
     * Sprint 59.3:daily 档(每 UTC 天一次,基座按当天是否已跑判定,
     * 重复请求返 cooldown 软拒绝)—— RSIAutoScheduler 宿主观察循环用。
     */
    suspend fun triggerDaily(): TriggerResult =
        withContext(Dispatchers.IO) {
            try {
                val envelope = autoTuneClient.triggerAutoTune("""{"mode":"daily"}""")
                envelope?.let { parseEnvelope(it) } ?: TriggerResult(false, "鸿元未返回 envelope", null)
            } catch (e: UnsatisfiedLinkError) {
                System.err.println("[$TAG] JNA UnsatisfiedLinkError: ${e.message}")
                TriggerResult(false, "鸿元 SDK 未加载", null)
            } catch (e: Throwable) {
                System.err.println("[$TAG] triggerDaily failed: ${e.message}")
                TriggerResult(false, e.message ?: e.javaClass.simpleName, null)
            }
        }

    suspend fun triggerOnFeedback(iterationContext: String = "iterate-once"): TriggerResult =
        withContext(Dispatchers.IO) {
            try {
                val envelope = autoTuneClient.triggerAutoTune("""{"mode":"on_feedback"}""")
                envelope?.let { parseEnvelope(it) } ?: TriggerResult(
                    ok = false,
                    reason = "鸿元未返回 envelope",
                    rawEnvelope = null,
                )
            } catch (e: UnsatisfiedLinkError) {
                System.err.println("[$TAG] JNA UnsatisfiedLinkError: ${e.message}")
                TriggerResult(false, "鸿元 SDK 未加载", null)
            } catch (e: Throwable) {
                System.err.println("[$TAG] triggerOnFeedback failed: ${e.message}")
                e.printStackTrace()
                TriggerResult(false, e.message ?: e.javaClass.simpleName, null)
            }
        }

    private fun parseEnvelope(envelope: String): TriggerResult {
        val ok = Regex(""""ok"\s*:\s*true""").containsMatchIn(envelope)
        val status = Regex(""""trigger_status"\s*:\s*"([^"]+)"""")
            .find(envelope)?.groupValues?.get(1) ?: "unknown"
        return TriggerResult(
            ok = ok,
            reason = status,
            rawEnvelope = envelope,
        )
    }

    data class TriggerResult(
        val ok: Boolean,
        val reason: String,
        val rawEnvelope: String?,
    )

    companion object {
        private const val TAG = "RSISchedulerService"
    }
}

/**
 * Hilt module:provide JnaHongyuanAutoTuneClient + RSIEngineAutoTune 给 :feature:settings
 *
 * 注意:这里直接创建 HongyuanSDK V1 instance(用 localhost 测试 baseURL),
 * Sprint 27.7+ PluginEntry 鸿元端实装后改为纯 Plugin SPI 路径。
 */
@Module
@InstallIn(SingletonComponent::class)
object RsiHiltModule {

    @Provides
    @Singleton
    fun provideHongyuanInstance(): HongyuanInstance =
        HongyuanSDK("hongyuan-sdk").newInstance("muse-android-key", "https://localhost")

    @Provides
    @Singleton
    fun provideAutoTuneClient(instance: HongyuanInstance): JnaHongyuanAutoTuneClient =
        JnaHongyuanAutoTuneClient.fromInstance(instance)

    /**
     * RSIEngineAutoTune interface : LocalRSIEngine 也用这个(任务 6.1 设计)
     * fun interface 单方法,允许 RSISchedulerService 和 LocalRSIEngine 共享同一适配
     */
    @Provides
    @Singleton
    fun provideRSIEngineAutoTune(
        autoTuneClient: JnaHongyuanAutoTuneClient,
    ): RSIEngineAutoTune =
        RSIEngineAutoTune { req -> autoTuneClient.triggerAutoTune(req) }
}