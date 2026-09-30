// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// InferenceStatusViewModel — 鸿元基座 provider 状态 + 本地模型状态 ViewModel
//
// Sprint 58:GGUF 卡接真数据(此前硬编码 "tinyllama 未下载",与实际状态无关)

package com.muse.app.ui.inference

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.inference.DispatcherStatus
import com.muse.inference.MuseHybridDispatcher
import com.muse.local.LocalModelManager
import com.muse.local.MuseLocalProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** GGUF 模型状态(推理状态屏卡片) */
data class GgufInfo(
    val models: List<LocalModelManager.ModelFileInfo> = emptyList(),
    val activeModelName: String? = null,
    val isLoaded: Boolean = false,
)

@HiltViewModel
class InferenceStatusViewModel @Inject constructor(
    private val dispatcher: MuseHybridDispatcher,
    private val modelManager: LocalModelManager,
    private val localProvider: MuseLocalProvider,
) : ViewModel() {

    private val _status = MutableStateFlow<DispatcherStatus?>(null)
    val status: StateFlow<DispatcherStatus?> = _status.asStateFlow()

    private val _ggufInfo = MutableStateFlow(GgufInfo())
    val ggufInfo: StateFlow<GgufInfo> = _ggufInfo.asStateFlow()

    init {
        viewModelScope.launch {
            while (true) {
                _status.value = dispatcher.status()
                _ggufInfo.value = GgufInfo(
                    models = modelManager.listModels(),
                    activeModelName = modelManager.activeModelName.value,
                    isLoaded = localProvider.isLoaded(),
                )
                delay(5_000)  // 每 5 秒刷新
            }
        }
    }
}
