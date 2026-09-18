// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SelfReflectionViewModel — Self Reflection Screen 的 ViewModel
//
// 责任:
//   - 暴露当前 RSIConfig / ReflectionResult / 调节历史
//   - 触发 runOnce(手动反思 + 调节)
//   - 触发 rollback(撤销最近调节)
//   - 显示决策日志大小(供 UI 知道数据量级)
//
// 注意:
//   - SelfReflectionService 不是 suspend,所有方法可同步调用
//   - 决策日志/反思/调整都是内存操作(<1ms),无需 Dispatchers.IO
//   - viewModelScope.launch 默认走 Dispatchers.Main.immediate(测试可被 StandardTestDispatcher 接管)
//   - 之前用 IO 是过度防御 — 反而让 unit test 的 advanceUntilIdle 落空,导致 _lastResult.value 一直 null

package com.muse.feature.settings.reflection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.plugin.rsi.AdjustmentRecord
import com.muse.plugin.rsi.ReflectionResult
import com.muse.plugin.rsi.RSIConfig
import com.muse.plugin.rsi.SelfReflectionService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed class ReflectionEvent {
    data class Message(val text: String) : ReflectionEvent()
    data class Error(val text: String) : ReflectionEvent()
}

@HiltViewModel
class SelfReflectionViewModel @Inject constructor(
    private val service: SelfReflectionService,
) : ViewModel() {

    private val _config = MutableStateFlow(RSIConfig.DEFAULT)
    val config: StateFlow<RSIConfig> = _config.asStateFlow()

    private val _lastResult = MutableStateFlow<ReflectionResult?>(null)
    val lastResult: StateFlow<ReflectionResult?> = _lastResult.asStateFlow()

    private val _history = MutableStateFlow<List<AdjustmentRecord>>(emptyList())
    val history: StateFlow<List<AdjustmentRecord>> = _history.asStateFlow()

    private val _decisionLogSize = MutableStateFlow(0)
    val decisionLogSize: StateFlow<Int> = _decisionLogSize.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _events = Channel<ReflectionEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            // DecisionLog v45.30 改 API:无 size() 方法,改用 all().size
            val size = service.decisionLog().all().size
            val hist = service.adjustmentHistory()
            _decisionLogSize.value = size
            _history.value = hist
        }
    }

    fun runOnce() {
        viewModelScope.launch {
            _loading.value = true
            try {
                val newCfg = service.runOnce(_config.value)
                _config.value = newCfg
                val result = service.reflect()
                _lastResult.value = result
                refresh()
                _events.send(ReflectionEvent.Message("反思完成: ${result.pattern.wire}"))
            } catch (t: Throwable) {
                _events.send(ReflectionEvent.Error(t.message ?: "未知错误"))
            } finally {
                _loading.value = false
            }
        }
    }

    fun reflectOnly() {
        viewModelScope.launch {
            _loading.value = true
            try {
                val result = service.reflect()
                _lastResult.value = result
                _events.send(ReflectionEvent.Message("分析完成: ${result.pattern.wire}"))
            } catch (t: Throwable) {
                _events.send(ReflectionEvent.Error(t.message ?: "未知错误"))
            } finally {
                _loading.value = false
            }
        }
    }

    fun rollback() {
        viewModelScope.launch {
            try {
                val restored = service.rollback(_config.value)
                if (restored != null) {
                    _config.value = restored
                    refresh()
                    _events.send(ReflectionEvent.Message("已撤销最近调节"))
                } else {
                    _events.send(ReflectionEvent.Message("无可撤销的调节"))
                }
            } catch (t: Throwable) {
                _events.send(ReflectionEvent.Error(t.message ?: "未知错误"))
            }
        }
    }
}