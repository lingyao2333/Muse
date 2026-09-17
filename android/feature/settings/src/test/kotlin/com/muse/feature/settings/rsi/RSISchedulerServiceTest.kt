// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// RSISchedulerServiceTest — 单元测试(envelope parsing + 容错路径)
// 任务 6.2 实装:用 mockk mock JnaHongyuanAutoTuneClient,验证 RSISchedulerService
// 对 envelope 的解析 + 对各种异常的容错。
//
// 注意:JNA 真 .so 加载(emulator 真 JNA round-trip)由 :core:hongyuan 的 46 个
// instrumentedTest 覆盖(任务 4.1 + 8.6 + 9.1),本单测只验证 RSISchedulerService
// 业务逻辑层。

package com.muse.feature.settings.rsi

import com.hongyuan.sdk.v45.JnaHongyuanAutoTuneClient
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RSISchedulerServiceTest {

    private val mockClient: JnaHongyuanAutoTuneClient = mockk()

    private fun service() = RSISchedulerService(mockClient)

    @Test
    fun `triggerOnDemand ok envelope returns success with trigger_status ok`() = runTest {
        coEvery { mockClient.triggerAutoTune("""{"mode":"on_demand"}""") } returns
            """{"ok":true,"trigger_status":"ok","mode":"on_demand","started_at_ms":1700000000000}"""

        val result = service().triggerOnDemand()

        assertTrue("result.ok should be true, got: $result", result.ok)
        assertEquals("ok", result.reason)
        assertNotNull(result.rawEnvelope)
        coVerify(exactly = 1) { mockClient.triggerAutoTune("""{"mode":"on_demand"}""") }
    }

    @Test
    fun `triggerOnDemand busy envelope returns not-ok with trigger_status busy`() = runTest {
        coEvery { mockClient.triggerAutoTune("""{"mode":"on_demand"}""") } returns
            """{"ok":false,"trigger_status":"busy","mode":"on_demand"}"""

        val result = service().triggerOnDemand()

        assertFalse("busy should be ok=false, got: $result", result.ok)
        assertEquals("busy", result.reason)
    }

    @Test
    fun `triggerOnDemand cap_hit envelope returns not-ok`() = runTest {
        coEvery { mockClient.triggerAutoTune("""{"mode":"on_demand"}""") } returns
            """{"ok":false,"trigger_status":"cap_hit","mode":"daily"}"""

        val result = service().triggerOnDemand()

        assertFalse(result.ok)
        assertEquals("cap_hit", result.reason)
    }

    @Test
    fun `triggerOnDemand cooldown envelope returns not-ok`() = runTest {
        coEvery { mockClient.triggerAutoTune("""{"mode":"on_demand"}""") } returns
            """{"ok":false,"trigger_status":"cooldown","mode":"on_demand"}"""

        val result = service().triggerOnDemand()

        assertFalse(result.ok)
        assertEquals("cooldown", result.reason)
    }

    @Test
    fun `triggerOnDemand null envelope returns not-ok with fallback reason`() = runTest {
        // 鸿元未返回 envelope(Sprint 27.7+ PluginEntry 占位 / .so 缺失)
        coEvery { mockClient.triggerAutoTune(any()) } returns null

        val result = service().triggerOnDemand()

        assertFalse(result.ok)
        assertTrue("reason should mention Sprint 27.7 or .so missing, got: ${result.reason}",
            result.reason.contains("Sprint 27.7") || result.reason.contains(".so 缺失"))
        assertNull(result.rawEnvelope)
    }

    @Test
    fun `triggerOnDemand UnsatisfiedLinkError returns not-ok without throwing`() = runTest {
        coEvery { mockClient.triggerAutoTune(any()) } throws UnsatisfiedLinkError("libhongyuan-sdk.so not found")

        val result = service().triggerOnDemand()

        assertFalse("UnsatisfiedLinkError should not crash, got: $result", result.ok)
        assertTrue("reason should mention hongyuan-sdk, got: ${result.reason}",
            result.reason.contains("鸿元") || result.reason.contains("hongyuan-sdk"))
    }

    @Test
    fun `triggerOnFeedback uses on_feedback mode by default`() = runTest {
        coEvery { mockClient.triggerAutoTune("""{"mode":"on_feedback"}""") } returns
            """{"ok":true,"trigger_status":"ok","mode":"on_feedback"}"""

        val result = service().triggerOnFeedback(iterationContext = "test")

        assertTrue(result.ok)
        coVerify(exactly = 1) { mockClient.triggerAutoTune("""{"mode":"on_feedback"}""") }
    }

    @Test
    fun `triggerOnDemand calls C-ABI with exactly on_demand mode`() = runTest {
        coEvery { mockClient.triggerAutoTune(any()) } returns
            """{"ok":true,"trigger_status":"ok","mode":"on_demand"}"""

        service().triggerOnDemand()

        coVerify(exactly = 1) { mockClient.triggerAutoTune("""{"mode":"on_demand"}""") }
    }
}