// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// OnboardingViewModel — 3 步轮播状态
//
// 3 步内容:
//   1. 和你聊得来的 AI 朋友 (Bot icon)
//   2. 你的对话只属于你 (Shield icon)
//   3. 准备好开启旅程了吗? (双按钮:创建 / 恢复)

package com.muse.feature.onboarding

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

@HiltViewModel
class OnboardingViewModel @Inject constructor() : ViewModel() {

    private val _step = MutableStateFlow(0)
    val step: StateFlow<Int> = _step.asStateFlow()

    fun next() {
        if (_step.value < 2) _step.value = _step.value + 1
    }

    fun skip() {
        _step.value = 2
    }
}
