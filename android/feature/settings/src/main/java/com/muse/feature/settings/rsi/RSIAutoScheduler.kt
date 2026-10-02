// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// RSIAutoScheduler — RSI 自动调度(Sprint 59.3 对齐鸿元基座调度语义)
//
// 基座事实(core/learning/scheduler.go,读码确认):
//   三种触发模式:OnDemand(显式)/ OnFeedback(反馈批次过阈值)/ Daily(每 UTC 天一次);
//   三重守卫:重入锁 + 日 cap(默认 24)+ 最小间隔(默认 1min)——是保护上限,
//   不是"定时该跑"的节拍器。基座 Scheduler "has no background goroutines":
//   何时跑是**宿主**(Muse)的职责。
//
// Muse 端宿主职责(本类):
//   开关 ON = 宿主观察循环:
//     1. 开关打开瞬间 → daily 触发一次(每 UTC 天至多一次的"例行自检",
//        首日即跑;基座 cooldown/min-interval 保护,重复请求返 cooldown 无副作用)
//     2. 每 POLL_INTERVAL_MS 轻量询问一次 daily(对齐 MaybeAutoFire 的
//        "poll entry-point for binding hosts" 设计;基座按"当天是否已跑"判定,
//        当天第二次询问返回 cooldown,Muse 端忽略)
//   开关 OFF → 循环取消。
//   手动按钮 → on_demand(不变)。
//
// 注:基座 on_feedback 的批次阈值判断(MaybeAutoFire)未暴露 C-ABI,且
// Muse 未配置 Loop/RunFn(返回 not_configured)——等基座补 on_feedback
// C-ABI 后此处切换模式即可,观察循环结构不变。
//
// 触发链:RSIAutoScheduler → RSISchedulerService.triggerOnDemand()/triggerDaily()
//   → JnaHongyuanAutoTuneClient → 鸿元 C-ABI HongyuanSDK_TriggerAutoTune

package com.muse.feature.settings.rsi

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.booleanPreferencesKey
import com.muse.feature.settings.settingsDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** RSI 触发状态(手动/自动共用) */
sealed interface RsiState {
    data object Idle : RsiState
    data object Running : RsiState
    data class Success(val status: String, val envelope: String?) : RsiState
    data class Failed(val reason: String) : RsiState
}

@Singleton
class RSIAutoScheduler @Inject constructor(
    private val schedulerService: RSISchedulerService,
    @ApplicationContext private val context: Context,
) {

    /** 测试注入:覆盖开关观察流(默认读 DataStore;构造注入会被 Dagger 强制绑定) */
    @Volatile
    internal var enabledFlowOverride: Flow<Boolean>? = null

    /** 宿主观察循环间隔(询问基座 daily 是否该跑;基座判定,询问本身廉价) */
    var pollIntervalMs: Long = POLL_INTERVAL_MS

    /** 测试注入:覆盖调度作用域(默认应用级) */
    internal var scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var loopJob: Job? = null

    private val _state = MutableStateFlow<RsiState>(RsiState.Idle)
    val state: StateFlow<RsiState> = _state.asStateFlow()

    /** 开关观察流(DataStore settings_prefs / rsi_enabled;测试可覆盖) */
    private val enabledFlow: Flow<Boolean>
        get() = enabledFlowOverride
            ?: context.settingsDataStore.data.map { it[booleanPreferencesKey("rsi_enabled")] ?: false }

    private var lastEnabled = false

    /** App 启动时调用一次(MuseApp.onCreate);幂等 */
    fun start() {
        if (loopJob?.isActive == true) return
        loopJob = scope.launch {
            enabledFlow.distinctUntilChanged().collectLatest { enabled ->
                lastEnabled = enabled
                if (!enabled) return@collectLatest
                // 1) 开关打开/启动即 ON → daily 触发一次(例行自检;基座守卫判定)
                runDaily()
                // 2) 宿主观察循环:周期询问 daily(当天已跑 → cooldown,忽略)
                while (kotlin.coroutines.coroutineContext.isActive) {
                    delay(pollIntervalMs)
                    if (!lastEnabled) return@collectLatest
                    runDaily()
                }
            }
        }
        Log.i(TAG, "RSIAutoScheduler started")
    }

    /** 手动触发(设置页按钮,on_demand);闸门读开关当前值(非循环缓存) */
    suspend fun triggerManual() {
        if (!enabledFlow.first()) return
        runTrigger(onDemand = true)
    }

    fun resetState() {
        _state.value = RsiState.Idle
    }

    /** daily 档:每 UTC 天至多一次;基座返回 cooldown/cap_hit 时静默忽略 */
    private suspend fun runDaily() {
        runTrigger(onDemand = false)
    }

    private suspend fun runTrigger(onDemand: Boolean) {
        if (_state.value is RsiState.Running) return // 防重入
        _state.value = RsiState.Running
        val result = try {
            if (onDemand) schedulerService.triggerOnDemand() else schedulerService.triggerDaily()
        } catch (e: Throwable) {
            Log.w(TAG, "auto trigger failed: ${e.message}")
            RSISchedulerService.TriggerResult(false, e.message ?: "failed", null)
        }
        // daily 档的软拒绝(cooldown/cap_hit)= "今天已跑/超额",正常语义,不标失败
        _state.value = when {
            result.ok -> RsiState.Success(result.reason, result.rawEnvelope)
            !onDemand && (result.reason == "cooldown" || result.reason == "cap_hit") ->
                _state.value // 保持上一状态,不打扰
            else -> RsiState.Failed(result.reason)
        }
        Log.i(TAG, "RSI trigger(${if (onDemand) "on_demand" else "daily"}) → ok=${result.ok} status=${result.reason}")
    }

    companion object {
        private const val TAG = "RSIAutoScheduler"
        const val POLL_INTERVAL_MS = 60 * 1000L // 1min 宿主询问;基座 min-interval 同量级
    }
}
