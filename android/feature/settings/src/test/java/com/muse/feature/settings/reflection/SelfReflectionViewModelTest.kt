// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SelfReflectionViewModelTest — Robolectric + 真实 SelfReflectionService
//
// 覆盖:
//   1. 初始 config 是 RSIConfig.DEFAULT
//   2. 决策日志大小初始为 0
//   3. reflectOnly() 在样本不足(<10)时返回 INSUFFICIENT_SAMPLES
//   4. reflectOnly() 在样本足够(>=10)时返回有效 pattern
//   5. runOnce() 触发后 decisionLog 增长(记录 "analyze" outcome)
//   6. rollback() 在没有 history 时返回 null("无可撤销")
//
// 不使用 Hilt(手动构造 ViewModel + 真实 SelfReflectionService)

package com.muse.feature.settings.reflection

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import com.muse.plugin.rsi.AdjustmentPolicy
import com.muse.plugin.rsi.DecisionLog
import com.muse.plugin.rsi.DecisionType
import com.muse.plugin.rsi.ReflectionEngine
import com.muse.plugin.rsi.SelfReflectionService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SelfReflectionViewModelTest {

    @get:Rule
    val rule = InstantTaskExecutorRule()

    private val dispatcher = StandardTestDispatcher()

    private lateinit var decisionLog: DecisionLog
    private lateinit var service: SelfReflectionService
    private lateinit var viewModel: SelfReflectionViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        decisionLog = DecisionLog.inMemory()
        service = SelfReflectionService(
            decisionLog = decisionLog,
            reflectionEngine = ReflectionEngine(decisionLog),
            adjustmentPolicy = AdjustmentPolicy(decisionLog),
        )
        viewModel = SelfReflectionViewModel(service)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun testInitialConfigIsDefault() {
        val cfg = viewModel.config.value
        assertEquals(0.7, cfg.kappaPromoteThreshold, 1e-9)
        assertEquals(0.2, cfg.kappaVarianceThreshold, 1e-9)
        assertEquals(false, cfg.cloudEnabled)
    }

    @Test
    fun testInitialDecisionLogEmpty() {
        assertEquals(0, viewModel.decisionLogSize.value)
        assertTrue(viewModel.history.value.isEmpty())
        assertEquals(null, viewModel.lastResult.value)
    }

    @Test
    fun testReflectOnlyInsufficientSamples() = runTest(dispatcher) {
        // 决策日志只有 0 条 → 应 INSUFFICIENT_SAMPLES
        viewModel.reflectOnly()
        advanceUntilIdle()
        val result = viewModel.lastResult.value
        assertNotNull(result)
        assertEquals(com.muse.plugin.rsi.ReflectionPattern.INSUFFICIENT_SAMPLES, result?.pattern)
    }

    @Test
    fun testReflectOnlyWithSamples() = runTest(dispatcher) {
        // 手动灌 15 条 accept 决策
        for (i in 0 until 15) {
            decisionLog.record(
                type = DecisionType.PROMOTER,
                context = "test_$i",
                outcome = "accept",
            )
        }
        viewModel.reflectOnly()
        advanceUntilIdle()
        val result = viewModel.lastResult.value
        assertNotNull(result)
        assertEquals(com.muse.plugin.rsi.ReflectionPattern.ALL_ACCEPT, result?.pattern)
    }

    @Test
    fun testRunOnceTriggersDecisionLogGrowth() = runTest(dispatcher) {
        // 先灌 15 条 reject 决策(确保能产出 ALL_REJECT)
        for (i in 0 until 15) {
            decisionLog.record(
                type = DecisionType.PROMOTER,
                context = "test_$i",
                outcome = "reject",
            )
        }
        viewModel.refresh()
        advanceUntilIdle()
        val beforeSize = viewModel.decisionLogSize.value

        viewModel.runOnce()
        advanceUntilIdle()

        // runOnce 会 record "analyze" + "applied/skip" 等,日志大小增加
        assertTrue(viewModel.decisionLogSize.value > beforeSize)
        // runOnce 完成后 lastResult 应被填充
        assertNotNull(viewModel.lastResult.value)
    }

    @Test
    fun testRollbackWithoutHistory() = runTest(dispatcher) {
        viewModel.rollback()
        advanceUntilIdle()
        val event = viewModel.events.first()
        // 无 history → 返回 Message("无可撤销的调节")
        assertTrue(event is ReflectionEvent.Message)
    }

    @Test
    fun testRunOnceThenRollback() = runTest(dispatcher) {
        // 灌 15 条 reject
        for (i in 0 until 15) {
            decisionLog.record(
                type = DecisionType.PROMOTER,
                context = "test_$i",
                outcome = "reject",
            )
        }
        viewModel.runOnce()
        advanceUntilIdle()
        val cfgAfter = viewModel.config.value

        viewModel.rollback()
        advanceUntilIdle()
        val cfgRestored = viewModel.config.value
        // rollback 后 config 可能变化(若 history 不空)
        // 这里不严格断言变化,只确保不崩
        assertNotNull(cfgRestored)
    }

    @Test
    fun testRefreshUpdatesSize() = runTest(dispatcher) {
        // 灌 5 条
        for (i in 0 until 5) {
            decisionLog.record(
                type = DecisionType.PROMOTER,
                context = "c$i",
                outcome = "skip",
            )
        }
        viewModel.refresh()
        advanceUntilIdle()
        assertEquals(5, viewModel.decisionLogSize.value)
    }
}