// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// InferenceStatusViewModel — 鸿元基座三 provider 状态 ViewModel

package com.muse.app.ui.inference

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.inference.DispatcherStatus
import com.muse.inference.MuseHybridDispatcher
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class InferenceStatusViewModel @Inject constructor(
    private val dispatcher: MuseHybridDispatcher,
) : ViewModel() {

    private val _status = MutableStateFlow<DispatcherStatus?>(null)
    val status: StateFlow<DispatcherStatus?> = _status.asStateFlow()

    init {
        viewModelScope.launch {
            while (true) {
                _status.value = dispatcher.status()
                delay(5_000)  // 每 5 秒刷新
            }
        }
    }
}
