// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// HiltTestRunner — 让 :app 的 androidTest 用 Hilt @HiltAndroidTest 注入
//
// 任务 6.2-续:RSISchedulerServiceInstrumentedTest 用 @HiltAndroidTest 注入
// RSISchedulerService,所以需要自定义 testRunner = HiltTestRunner 替代默认
// AndroidJUnitRunner,这样 Hilt 能在测试 Application 里初始化 component graph。

package com.muse.app

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner
import dagger.hilt.android.testing.HiltTestApplication

@Suppress("unused")
class HiltTestRunner : AndroidJUnitRunner() {
    override fun newApplication(
        cl: ClassLoader?,
        className: String?,
        context: Context?,
    ): Application {
        return super.newApplication(cl, HiltTestApplication::class.java.name, context)
    }
}