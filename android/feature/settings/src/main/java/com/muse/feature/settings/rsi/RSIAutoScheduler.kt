// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// RSIAutoScheduler — RSI 自动调度(owner 反馈"RSI 应该是自动启动的",Sprint 59.2)
//
// 行为(开关 = 唯一闸门,与 Sprint 52/53 语义一致):
//   1. 开关打开瞬间 → 立即触发一次 on_demand
//   2. 开关保持开启 → 每 AUTO_INTERVAL_MS 重触发一次
//      (基座 AutoTune 自带 cooldown/cap_hit 自节流,Muse 端高频触发是安全的)
//   3. App 启动时开关已是 ON → 走 2 的首拍,即"自动启动"
//   4. 开关关闭 → 循环取消,不再触发
//
// 状态共享:RsiState 从 SettingsViewModel 迁移到本类 —— 手动按钮与自动调度
// 共用同一个状态流,设置页行值显示两种来源的最新结果。
//
// 触发链(与手动路径完全一致):
//   RSIAutoScheduler → RSISchedulerService.triggerOnDemand()
//     → JnaHongyuanAutoTuneClient → 鸿元 C-ABI HongyuanSDK_TriggerAutoTune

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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** RSI 触发状态(自 SettingsViewModel 迁移;手动/自动共用) */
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

    /** 开启态下的重触发间隔;基座 cooldown/cap_hit 兜底节流 */
    var autoIntervalMs: Long = AUTO_INTERVAL_MS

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
                // 1) 开关打开/启动即 ON → 立即触发
                runTrigger()
                // 2) 周期重触发(开关关闭 → collectLatest 取消整个块)
                while (kotlin.coroutines.coroutineContext.isActive) {
                    delay(autoIntervalMs)
                    if (!lastEnabled) return@collectLatest
                    runTrigger()
                }
            }
        }
        Log.i(TAG, "RSIAutoScheduler started")
    }

    /** 手动触发(设置页按钮);自动调度的闸门同样生效 */
    fun triggerManual() {
        if (!lastEnabled) return
        scope.launch { runTrigger() }
    }

    fun resetState() {
        _state.value = RsiState.Idle
    }

    private suspend fun runTrigger() {
        if (_state.value is RsiState.Running) return // 防重入
        _state.value = RsiState.Running
        val result = try {
            schedulerService.triggerOnDemand()
        } catch (e: Throwable) {
            Log.w(TAG, "auto trigger failed: ${e.message}")
            RSISchedulerService.TriggerResult(false, e.message ?: "failed", null)
        }
        _state.value = if (result.ok) {
            RsiState.Success(result.reason, result.rawEnvelope)
        } else {
            RsiState.Failed(result.reason)
        }
        Log.i(TAG, "auto RSI trigger → ok=${result.ok} status=${result.reason}")
    }

    companion object {
        private const val TAG = "RSIAutoScheduler"
        const val AUTO_INTERVAL_MS = 15 * 60 * 1000L // 15 分钟;基座 cooldown 自节流
    }
}
