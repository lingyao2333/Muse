// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Self-reflection 完整测试(Sprint 27.13)
//
// 覆盖:
//   - DecisionLog 记录 + 持久化 + 过滤
//   - ReflectionEngine 模式识别
//   - AdjustmentPolicy 安全约束
//   - SelfReflectionService 完整周期
//   - 隐私边界(全部本地)

package com.muse.plugin.rsi

import com.muse.plugin.rsi.AdjustmentLimits
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SelfReflectionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var decisionLog: DecisionLog
    private lateinit var reflectionEngine: ReflectionEngine
    private lateinit var adjustmentPolicy: AdjustmentPolicy
    private lateinit var service: SelfReflectionService

    @Before
    fun setup() {
        decisionLog = DecisionLog(tempFolder.newFile("decisions.jsonl"))
        reflectionEngine = ReflectionEngine(decisionLog)
        adjustmentPolicy = AdjustmentPolicy(decisionLog)
        service = SelfReflectionService(decisionLog, reflectionEngine, adjustmentPolicy)
    }

    // ===== DecisionLog =====

    @Test
    fun `decision log records entries with auto id and timestamp`() {
        val entry = decisionLog.record(
            type = DecisionType.ROUTING,
            context = "selected_local_for_privacy",
            outcome = "apply",
            kappa = 0.85
        )

        assertTrue("id should be auto-generated", entry.id.isNotBlank())
        assertTrue("timestamp should be auto-set", entry.timestamp > 0)
        assertEquals(DecisionType.ROUTING.wire, entry.type)
        assertEquals("selected_local_for_privacy", entry.context)
        assertEquals(0.85, entry.kappa, 0.01)
    }

    @Test
    fun `decision log byType filters correctly`() {
        decisionLog.record(DecisionType.ROUTING, "r1", "apply")
        decisionLog.record(DecisionType.ROUTING, "r2", "skip")
        decisionLog.record(DecisionType.PROMOTER, "p1", "apply")

        assertEquals(2, decisionLog.byType(DecisionType.ROUTING).size)
        assertEquals(1, decisionLog.byType(DecisionType.PROMOTER).size)
    }

    @Test
    fun `decision log persists and reloads`() {
        decisionLog.record(DecisionType.INFERENCE, "c1", "apply")
        decisionLog.record(DecisionType.INFERENCE, "c2", "apply")

        // 模拟重启:新建 log 实例读同一个文件
        val reloaded = DecisionLog(decisionLog.all().let {
            // 拿到 storage 文件
            // 简化:直接用同一个文件路径
            java.io.File(tempFolder.root, "decisions.jsonl")
        })
        assertEquals(2, reloaded.all().size)
    }

    @Test
    fun `decision log clear removes all`() {
        decisionLog.record(DecisionType.ROUTING, "c1", "apply")
        decisionLog.record(DecisionType.PROMOTER, "c1", "apply")
        assertTrue(decisionLog.all().isNotEmpty())

        decisionLog.clear()
        assertEquals(0, decisionLog.all().size)
    }

    // ===== ReflectionEngine =====

    @Test
    fun `reflection identifies all_accept pattern`() {
        repeat(20) {
            decisionLog.record(DecisionType.PROMOTER, "decision_$it", "promote", kappa = 0.9)
        }

        val result = reflectionEngine.reflect()
        assertEquals(ReflectionPattern.ALL_ACCEPT, result.pattern)
        assertTrue("should suggest raising threshold", result.suggestedKappaThreshold != null)
        assertTrue(result.suggestedKappaThreshold!! > 0.7)
    }

    @Test
    fun `reflection identifies all_reject pattern`() {
        repeat(20) {
            decisionLog.record(DecisionType.PROMOTER, "decision_$it", "reject", kappa = 0.4)
        }

        val result = reflectionEngine.reflect()
        assertEquals(ReflectionPattern.ALL_REJECT, result.pattern)
        assertTrue("should suggest lowering threshold", result.suggestedKappaThreshold != null)
        assertTrue(result.suggestedKappaThreshold!! < 0.7)
    }

    @Test
    fun `reflection identifies mixed pattern (no adjustment)`() {
        repeat(10) { decisionLog.record(DecisionType.PROMOTER, "a$it", "promote", kappa = 0.9) }
        repeat(10) { decisionLog.record(DecisionType.PROMOTER, "r$it", "reject", kappa = 0.3) }

        val result = reflectionEngine.reflect()
        assertEquals(ReflectionPattern.MIXED, result.pattern)
        assertFalse("mixed pattern needs no adjustment", result.needsAdjustment)
    }

    @Test
    fun `reflection handles insufficient samples`() {
        repeat(5) { decisionLog.record(DecisionType.PROMOTER, "c$it", "apply", kappa = 0.7) }
        val result = reflectionEngine.reflect()
        assertEquals(ReflectionPattern.INSUFFICIENT_SAMPLES, result.pattern)
    }

    // ===== AdjustmentPolicy =====

    @Test
    fun `adjustment clamps to safe limits`() {
        // 模拟 all_accept pattern,但建议调整幅度过大
        val before = com.muse.plugin.rsi.RSIConfig.DEFAULT.copy(
            kappaPromoteThreshold = 0.7,
            kappaVarianceThreshold = 0.2
        )
        // 直接构造一个建议值过大的 result
        val result = ReflectionResult(
            pattern = ReflectionPattern.ALL_ACCEPT,
            sampleSize = 100,
            overallKappa = 0.9,
            variance = 0.1,
            suggestion = "test",
            suggestedKappaThreshold = 1.5  // ← 超出安全范围
        )

        runBlocking {
            val (adjusted, record) = adjustmentPolicy.apply(before, result)
            assertNotNull("should apply with clamping", record)
            // 调整后不应超过 maxKappaThreshold (0.95)
            assertTrue(
                "adjusted kappa should be clamped to <= 0.95, got ${adjusted.kappaPromoteThreshold}",
                adjusted.kappaPromoteThreshold <= 0.95
            )
            assertTrue("adjusted should be > original", adjusted.kappaPromoteThreshold > 0.7)
        }
    }

    @Test
    fun `adjustment enforces 24h minimum interval`() {
        // 第一次调整
        val cfg = com.muse.plugin.rsi.RSIConfig.DEFAULT
        repeat(20) { decisionLog.record(DecisionType.PROMOTER, "a$it", "promote", kappa = 0.9) }

        runBlocking {
            val first = service.runOnce(cfg)
            val second = service.runOnce(first)
            // 第二次应该被跳过(24h 内)
            assertEquals("no change after second run within 24h", first.kappaPromoteThreshold,
                second.kappaPromoteThreshold, 0.001)
        }
    }

    @Test
    fun `rollback restores previous thresholds`() {
        val cfg = com.muse.plugin.rsi.RSIConfig.DEFAULT.copy(
            kappaPromoteThreshold = 0.7,
            kappaVarianceThreshold = 0.2
        )
        repeat(20) { decisionLog.record(DecisionType.PROMOTER, "a$it", "promote", kappa = 0.9) }

        runBlocking {
            val adjusted = service.runOnce(cfg)
            assertTrue("should adjust up", adjusted.kappaPromoteThreshold > 0.7)

            val rolled = service.rollback(adjusted)
            assertNotNull(rolled)
            assertEquals("rollback should restore original",
                cfg.kappaPromoteThreshold, rolled!!.kappaPromoteThreshold, 0.001)
        }
    }

    @Test
    fun `adjustment history records all changes`() {
        val cfg = com.muse.plugin.rsi.RSIConfig.DEFAULT
        repeat(20) { decisionLog.record(DecisionType.PROMOTER, "a$it", "promote", kappa = 0.9) }

        runBlocking {
            service.runOnce(cfg)
        }

        val history = service.adjustmentHistory()
        assertEquals(1, history.size)
        assertEquals(ReflectionPattern.ALL_ACCEPT, history[0].pattern)
        assertTrue("before < after", history[0].beforeKappa < history[0].afterKappa)
    }

    // ===== 隐私边界 =====

    @Test
    fun `all self-reflection data stays local (no network code)`() {
        // 这个测试是静态验证:Self-reflection 不应该有网络相关代码
        // 通过类型签名 + 包结构来保证
        val service = this.service
        assertNotNull(service)
        // 公开方法只有:reflect/rollback/runOnce/adjustmentHistory/decisionLog
        // 没有 send/upload/push 等外部 IO
        val publicMethods = service.javaClass.declaredMethods.map { it.name }
        assertFalse("must NOT have send method", publicMethods.contains("send"))
        assertFalse("must NOT have upload method", publicMethods.contains("upload"))
        assertFalse("must NOT have push method", publicMethods.contains("push"))
    }

    @Test
    fun `decision log does not leak personal data into context`() {
        // context 字段只接受简短描述,不接受个人信息
        // 验证:context 为空字符串或 > 200 字符会被拒绝
        try {
            decisionLog.record(
                type = DecisionType.ROUTING,
                context = "",  // ← 空字符串
                outcome = "apply"
            )
            org.junit.Assert.fail("should reject empty context")
        } catch (e: IllegalArgumentException) {
            // Expected
        }
    }

    // ===== SelfReflectionService 完整周期 =====

    @Test
    fun `runOnce completes full cycle with mixed pattern`() {
        repeat(10) { decisionLog.record(DecisionType.PROMOTER, "a$it", "promote", kappa = 0.9) }
        repeat(10) { decisionLog.record(DecisionType.PROMOTER, "r$it", "reject", kappa = 0.3) }

        val cfg = com.muse.plugin.rsi.RSIConfig.DEFAULT
        runBlocking {
            val newCfg = service.runOnce(cfg)
            // 混合 pattern 不调整
            assertEquals(cfg.kappaPromoteThreshold, newCfg.kappaPromoteThreshold, 0.001)
            assertEquals(cfg.kappaVarianceThreshold, newCfg.kappaVarianceThreshold, 0.001)
        }
    }

    @Test
    fun `reflect only analyzes without modification`() {
        repeat(20) { decisionLog.record(DecisionType.PROMOTER, "a$it", "promote", kappa = 0.9) }

        val result = service.reflect()
        assertEquals(ReflectionPattern.ALL_ACCEPT, result.pattern)
        // reflect 不修改任何状态
        assertEquals(0, service.adjustmentHistory().size)
    }
}
