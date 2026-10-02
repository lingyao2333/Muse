// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// RSIAutoSchedulerTest — RSI 自动调度 JVM 单测(Sprint 59.3,对齐鸿元调度语义)
//
// 语义(基座 core/learning/scheduler.go):
//   - 开关 = 宿主观察循环闸门:ON 时 daily 触发一次 + 周期询问(基座按"当天是否
//     已跑"判定,重复询问返 cooldown 软拒绝,Muse 忽略不打扰)
//   - OFF 停止;手动按钮走 on_demand(闸门同)

package com.muse.feature.settings.rsi

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class RSIAutoSchedulerTest {

    private val dailyCalls = AtomicInteger(0)
    private val demandCalls = AtomicInteger(0)
    private var dailyResult: RSISchedulerService.TriggerResult =
        RSISchedulerService.TriggerResult(true, "success", null)

    private fun newScheduler(scope: TestScope, enabled: MutableStateFlow<Boolean>): RSIAutoScheduler {
        val svc = mockk<RSISchedulerService>()
        coEvery { svc.triggerDaily() } answers {
            dailyCalls.incrementAndGet()
            dailyResult
        }
        coEvery { svc.triggerOnDemand() } answers {
            demandCalls.incrementAndGet()
            RSISchedulerService.TriggerResult(true, "success", null)
        }
        val s = RSIAutoScheduler(schedulerService = svc, context = mockk())
        s.enabledFlowOverride = enabled
        s.scope = scope.backgroundScope
        s.pollIntervalMs = 100
        return s
    }

    @Test
    fun `daily fires on enable then cooldown ignored, stops on disable`() = runTest {
        val enabled = MutableStateFlow(false)
        val sched = newScheduler(this, enabled)

        sched.start()
        advanceUntilIdle()
        assertEquals("OFF 时不应触发", 0, dailyCalls.get())

        // ON → daily 首次成功
        enabled.value = true
        advanceTimeBy(300)
        advanceUntilIdle()
        assertTrue("开启后应 daily 触发过", dailyCalls.get() >= 1)

        // 基座进入 cooldown(当天已跑)→ 软拒绝被忽略,循环继续询问但不标失败
        dailyResult = RSISchedulerService.TriggerResult(false, "cooldown", null)

        enabled.value = false                   // 关闭 → 停止
        advanceTimeBy(1_000)                    // 在途触发落地
        advanceUntilIdle()
        val atOff = dailyCalls.get()
        advanceTimeBy(10_000)
        advanceUntilIdle()
        assertEquals("关闭后不应再询问", atOff, dailyCalls.get())
        assertTrue("cooldown 不应标失败", sched.state.value !is RsiState.Failed)
        backgroundScope.coroutineContext.cancelChildren()
    }

    @Test
    fun `auto starts when already enabled at startup`() = runTest {
        val enabled = MutableStateFlow(true)    // 持久化恢复:启动即 ON
        val sched = newScheduler(this, enabled)

        sched.start()
        advanceTimeBy(500)
        advanceUntilIdle()
        assertTrue("启动即 ON 应自动 daily 触发", dailyCalls.get() >= 1)
        backgroundScope.coroutineContext.cancelChildren()
    }

    @Test
    fun `manual trigger goes on_demand and respects gate`() = runTest {
        val enabled = MutableStateFlow(false)
        val sched = newScheduler(this, enabled)
        sched.start()
        advanceUntilIdle()

        launch { sched.triggerManual() }
        advanceUntilIdle()
        assertEquals("闸门关闭,手动不出手", 0, demandCalls.get())

        enabled.value = true
        advanceUntilIdle()
        launch { sched.triggerManual() }
        advanceUntilIdle()
        assertEquals("闸门开启,手动走 on_demand", 1, demandCalls.get())
        backgroundScope.coroutineContext.cancelChildren()
    }
}
