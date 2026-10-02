// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// RSIAutoSchedulerTest — RSI 自动调度 JVM 单测(Sprint 59.2)
//
// 验证 owner 语义"RSI 应该是自动启动的":
//   1. 开关从 OFF → ON:立即触发一次,随后按间隔周期触发
//   2. 开关 ON → OFF:停止触发
//   3. 启动时开关已是 ON(持久化恢复):自动启动触发
//   4. 手动触发受闸门约束(关闭时不出手)

package com.muse.feature.settings.rsi

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

    private val calls = AtomicInteger(0)

    private fun newScheduler(
        scope: TestScope,
        enabled: MutableStateFlow<Boolean>,
    ): RSIAutoScheduler {
        val svc = mockk<RSISchedulerService>()
        coEvery { svc.triggerOnDemand() } answers {
            calls.incrementAndGet()
            RSISchedulerService.TriggerResult(true, "success", null)
        }
        val s = RSIAutoScheduler(schedulerService = svc, context = mockk()).also { it.enabledFlowOverride = enabled }
        s.scope = scope.backgroundScope
        s.autoIntervalMs = 100
        return s
    }

    @Test
    fun `auto triggers on enable, periodically, and stops on disable`() = runTest {
        val enabled = MutableStateFlow(false)
        val sched = newScheduler(this, enabled)

        sched.start()
        advanceUntilIdle()
        assertEquals("OFF 时不应触发", 0, calls.get())

        enabled.value = true                       // 开关打开 → 立即 + 周期
        advanceTimeBy(1_000)
        advanceUntilIdle()
        val afterOn = calls.get()
        assertTrue("开启后应触发过(立即+周期), got $afterOn", afterOn >= 2)

        enabled.value = false                      // 关闭 → 停止
        advanceTimeBy(1_000)                       // 让在途触发落地(取消竞态窗口)
        advanceUntilIdle()
        val atOff = calls.get()
        advanceTimeBy(10_000)
        advanceUntilIdle()
        assertEquals("关闭后不应再触发", atOff, calls.get())
        backgroundScope.coroutineContext.cancelChildren()
    }

    @Test
    fun `auto starts when already enabled at startup`() = runTest {
        val enabled = MutableStateFlow(true)       // 持久化恢复:启动即 ON
        val sched = newScheduler(this, enabled)

        sched.start()
        advanceTimeBy(500)
        advanceUntilIdle()
        assertTrue("启动即 ON 应自动触发", calls.get() >= 1)
        backgroundScope.coroutineContext.cancelChildren()
    }

    @Test
    fun `manual trigger respects gate`() = runTest {
        val enabled = MutableStateFlow(false)
        val sched = newScheduler(this, enabled)
        sched.start()
        advanceUntilIdle()

        sched.triggerManual()
        advanceUntilIdle()
        assertEquals("闸门关闭,手动也不出手", 0, calls.get())
        backgroundScope.coroutineContext.cancelChildren()
    }
}
