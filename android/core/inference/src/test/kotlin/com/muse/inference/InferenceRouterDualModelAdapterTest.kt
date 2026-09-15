// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// InferenceRouterDualModelAdapterTest — v45.27 Sprint 25 验证 thin adapter 转发
//
// v45.27 Sprint 25 改造:
// - 删除原本验证"Muse 4 条硬编码规则"的测试(Muse 4 条规则已迁移到鸿元 v45.23+
//   `HongyuanSDK_DualModelDecide` C-ABI 内置 48 决策组合)
// - 改为验证 InferenceRouterDualModelAdapter 转发到 inject 的 dualClient:
//   - 正常转发:adapter.decide() 返回 dualClient.decide() 的结果
//   - 异常 fallback:dualClient.decide() 抛异常时,adapter 返回 OFFLINE_ONLY
//   - privacyEstimator 委托:fallback 路径仍用 estimator
//   - 复杂度估算:由鸿元决定,adapter 不再估算
//
// mock dualClient 模拟鸿元 48 决策组合的"子集"(Muse 4 条规则的对应行为),
// 让 adapter test 行为与原 4 条规则 test 一致(回归保证)。

package com.muse.inference

import com.muse.protocol.PersonaType
import com.muse.protocol.hongyuan.ComplexityLevel
import com.muse.protocol.hongyuan.DualModelDecision
import com.muse.protocol.hongyuan.DualModelQuery
import com.muse.protocol.hongyuan.HongyuanDualModelClient
import com.muse.protocol.hongyuan.Strategy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MockHongyuanDualModelClient — 模拟鸿元 v45.23+ `HongyuanSDK_DualModelDecide` C-ABI
 * 的 48 决策组合(8 规则 × 6 意图 × 4 隐私 × 5 策略)的"子集"。
 *
 * 这里实现 Muse 4 条规则对应的鸿元决策(简化版),让 adapter 测试能模拟生产
 * 环境下鸿元 C-ABI 的真实响应。
 *
 * 鸿元真实决策是 48 组合空间(8 规则 × 6 意图 × 4 隐私 × 5 策略),Mock
 * 这里只覆盖 Muse 之前 4 条规则的语义。
 */
class MockHongyuanDualModelClient(
    private val decideFn: (DualModelQuery) -> DualModelDecision,
) : HongyuanDualModelClient {
    override suspend fun decide(query: DualModelQuery): DualModelDecision = decideFn(query)
}

/**
 * MockDualClientFactory — 模拟鸿元 v45.23+ 真实 48 决策组合。
 *
 * 与原 InferenceRouterDualModelAdapter 内部 4 条规则行为一致:
 *   - 规则 1: isOffline → OFFLINE_ONLY
 *   - 规则 2: PRIVATE persona → LOCAL_FIRST + privacyLevel 3
 *   - 规则 3: cloud disabled + complex/tools → HYBRID_AUTO + fallback chain
 *   - 规则 4: cloud enabled + simple → LOCAL_FIRST
 */
object MockDualClientFactory {
    fun createMockHongruanDualClient(): HongyuanDualModelClient =
        MockHongyuanDualModelClient(decideFn = { query ->
            val personaType = parsePersonaTypeForTest(query.personaJson)
            val complexity = estimateComplexityForTest(query)
            val requiresTools = query.requiresTools

            when {
                // 规则 1: 断网强制 OFFLINE_ONLY
                query.isOffline -> DualModelDecision(
                    strategy = Strategy.OFFLINE_ONLY,
                    reason = "Mock鸿元:isOffline=true 强制本地",
                    privacyLevel = 3,
                    complexity = complexity,
                    fallbackChain = listOf(Strategy.OFFLINE_ONLY),
                )

                // 规则 2: PRIVATE 禁云
                personaType == PersonaType.PRIVATE -> DualModelDecision(
                    strategy = Strategy.LOCAL_FIRST,
                    reason = "Mock鸿元:PRIVATE 强制 LOCAL_FIRST",
                    privacyLevel = 3,
                    complexity = complexity,
                    fallbackChain = listOf(Strategy.OFFLINE_ONLY),
                )

                // 规则 3: 未启用云端
                !query.cloudEnabled -> when {
                    complexity == ComplexityLevel.COMPLEX || requiresTools -> DualModelDecision(
                        strategy = Strategy.HYBRID_AUTO,
                        reason = "Mock鸿元:!cloudEnabled + complex/tools",
                        privacyLevel = 1,
                        complexity = complexity,
                        fallbackChain = listOf(Strategy.LOCAL_FIRST, Strategy.REMOTE_FIRST),
                    )
                    else -> DualModelDecision(
                        strategy = Strategy.LOCAL_FIRST,
                        reason = "Mock鸿元:!cloudEnabled + simple",
                        privacyLevel = 1,
                        complexity = complexity,
                        fallbackChain = listOf(Strategy.OFFLINE_ONLY),
                    )
                }

                // 规则 4: 启用云端
                else -> when {
                    complexity == ComplexityLevel.SIMPLE && !requiresTools -> DualModelDecision(
                        strategy = Strategy.LOCAL_FIRST,
                        reason = "Mock鸿元:cloud enabled + simple",
                        privacyLevel = 1,
                        complexity = complexity,
                        fallbackChain = listOf(Strategy.OFFLINE_ONLY),
                    )
                    else -> DualModelDecision(
                        strategy = Strategy.HYBRID_AUTO,
                        reason = "Mock鸿元:cloud enabled + complex/tools",
                        privacyLevel = 1,
                        complexity = complexity,
                        fallbackChain = listOf(Strategy.LOCAL_FIRST, Strategy.REMOTE_FIRST),
                    )
                }
            }
        })

    private fun parsePersonaTypeForTest(personaJson: String): PersonaType {
        val regex = Regex(""""personaType"\s*:\s*"([A-Z]+)"""")
        val match = regex.find(personaJson)
        val raw = match?.groupValues?.get(1) ?: return PersonaType.MASTER
        return runCatching { PersonaType.valueOf(raw) }.getOrDefault(PersonaType.MASTER)
    }

    private fun estimateComplexityForTest(query: DualModelQuery): ComplexityLevel {
        val len = query.queryText.length
        return when {
            len < 100 -> ComplexityLevel.SIMPLE
            len < 500 -> ComplexityLevel.MEDIUM
            else -> ComplexityLevel.COMPLEX
        }
    }
}

class InferenceRouterDualModelAdapterTest {

    private val mockDualClient = MockDualClientFactory.createMockHongruanDualClient()
    private val adapter = InferenceRouterDualModelAdapter(mockDualClient)

    // ============================================================
    // v45.27 Sprint 25:验证 adapter 转发到 mock dualClient(模拟鸿元 48 决策)
    // 行为与原 4 条规则 test 一致(回归保证)
    // ============================================================

    @Test
    fun `rule 1 isOffline forces OFFLINE_ONLY regardless of cloud`() = runBlocking {
        val decision = adapter.decide(
            DualModelQuery(queryText = "hi", personaJson = "{}", isOffline = true, cloudEnabled = true),
        )
        assertEquals(Strategy.OFFLINE_ONLY, decision.strategy)
        assertTrue(decision.reason.contains("Mock鸿元"))
    }

    @Test
    fun `rule 1 isOffline beats privacy high`() = runBlocking {
        val decision = adapter.decide(
            DualModelQuery(
                queryText = "hi",
                personaJson = """{"personaType":"PRIVATE"}""",
                isOffline = true,
            ),
        )
        assertEquals(Strategy.OFFLINE_ONLY, decision.strategy)
    }

    @Test
    fun `rule 2 PRIVATE persona forces LOCAL_FIRST even with cloud enabled`() = runBlocking {
        val decision = adapter.decide(
            DualModelQuery(
                queryText = "hi",
                personaJson = """{"personaType":"PRIVATE"}""",
                cloudEnabled = true,
            ),
        )
        assertEquals(Strategy.LOCAL_FIRST, decision.strategy)
        assertEquals(3, decision.privacyLevel)
    }

    @Test
    fun `rule 3 cloud disabled with long input picks HYBRID_AUTO`() = runBlocking {
        val longInput = "x".repeat(600)
        val decision = adapter.decide(
            DualModelQuery(
                queryText = longInput,
                personaJson = """{"personaType":"MASTER"}""",
                cloudEnabled = false,
            ),
        )
        assertEquals(Strategy.HYBRID_AUTO, decision.strategy)
        assertEquals(ComplexityLevel.COMPLEX, decision.complexity)
    }

    @Test
    fun `rule 3 cloud disabled with short input picks LOCAL_FIRST`() = runBlocking {
        val decision = adapter.decide(
            DualModelQuery(
                queryText = "hi",
                personaJson = """{"personaType":"MASTER"}""",
                cloudEnabled = false,
            ),
        )
        assertEquals(Strategy.LOCAL_FIRST, decision.strategy)
        assertEquals(ComplexityLevel.SIMPLE, decision.complexity)
    }

    @Test
    fun `rule 3 cloud disabled with requiresTools picks HYBRID_AUTO`() = runBlocking {
        val decision = adapter.decide(
            DualModelQuery(
                queryText = "search something",
                personaJson = """{"personaType":"MASTER"}""",
                cloudEnabled = false,
                requiresTools = true,
            ),
        )
        assertEquals(Strategy.HYBRID_AUTO, decision.strategy)
    }

    @Test
    fun `rule 4 cloud enabled with simple picks LOCAL_FIRST`() = runBlocking {
        val decision = adapter.decide(
            DualModelQuery(
                queryText = "hi",
                personaJson = """{"personaType":"MASTER"}""",
                cloudEnabled = true,
            ),
        )
        assertEquals(Strategy.LOCAL_FIRST, decision.strategy)
    }

    @Test
    fun `rule 4 cloud enabled with requiresTools picks HYBRID_AUTO`() = runBlocking {
        val decision = adapter.decide(
            DualModelQuery(
                queryText = "search something",
                personaJson = """{"personaType":"MASTER"}""",
                cloudEnabled = true,
                requiresTools = true,
            ),
        )
        assertEquals(Strategy.HYBRID_AUTO, decision.strategy)
    }

    @Test
    fun `rule 4 cloud enabled with long input picks HYBRID_AUTO`() = runBlocking {
        val longInput = "x".repeat(600)
        val decision = adapter.decide(
            DualModelQuery(
                queryText = longInput,
                personaJson = """{"personaType":"MASTER"}""",
                cloudEnabled = true,
            ),
        )
        assertEquals(Strategy.HYBRID_AUTO, decision.strategy)
    }

    // ============================================================
    // personaJson 解析(privacyLevel 通过 estimator 委托 — fallback 路径用)
    // ============================================================

    @Test
    fun `personaJson with invalid personaType falls back to MASTER`() = runBlocking {
        val decision = adapter.decide(
            DualModelQuery(
                queryText = "hi",
                personaJson = """{"personaType":"UNKNOWN"}""",
                cloudEnabled = true,
            ),
        )
        // MASTER 默认走规则 4:cloud enabled + simple → LOCAL_FIRST
        assertEquals(Strategy.LOCAL_FIRST, decision.strategy)
        assertEquals(1, decision.privacyLevel)
    }

    @Test
    fun `personaJson missing personaType defaults to MASTER`() = runBlocking {
        val decision = adapter.decide(
            DualModelQuery(
                queryText = "hi",
                personaJson = """{"other":"field"}""",
                cloudEnabled = true,
            ),
        )
        assertEquals(Strategy.LOCAL_FIRST, decision.strategy)
        assertEquals(1, decision.privacyLevel)
    }

    @Test
    fun `personaJson with WORK persona gives privacyLevel 1`() = runBlocking {
        val decision = adapter.decide(
            DualModelQuery(
                queryText = "hi",
                personaJson = """{"personaType":"WORK"}""",
                cloudEnabled = true,
            ),
        )
        assertEquals(1, decision.privacyLevel)
    }

    @Test
    fun `personaJson with LIFE persona gives privacyLevel 1`() = runBlocking {
        val decision = adapter.decide(
            DualModelQuery(
                queryText = "hi",
                personaJson = """{"personaType":"LIFE"}""",
                cloudEnabled = true,
            ),
        )
        assertEquals(1, decision.privacyLevel)
    }

    // ============================================================
    // privacyEstimator 委托(fallback 路径用)
    // ============================================================

    @Test
    fun `custom privacyEstimator is called on fallback path and clamped to 0-3`() = runBlocking {
        // 构造抛异常的 mock dualClient,触发 fallback 路径
        val errorDualClient = MockHongyuanDualModelClient(decideFn = { _ ->
            throw RuntimeException("Mock鸿元决策失败")
        })
        var called = false
        val customAdapter = InferenceRouterDualModelAdapter(
            dualClient = errorDualClient,
            privacyEstimator = PrivacyLevelEstimator { _, personaType ->
                called = true
                if (personaType == PersonaType.PRIVATE) 99 else 50
            },
        )
        try {
            val decision = customAdapter.decide(
                DualModelQuery(
                    queryText = "hi",
                    personaJson = """{"personaType":"PRIVATE"}""",
                ),
            )
            assertTrue(called)
            assertTrue("expected clamp to 0-3, actual=${decision.privacyLevel}",
                decision.privacyLevel in 0..3)
        } catch (e: IllegalArgumentException) {
            org.junit.Assert.fail("Adapter 必须 clamp privacyLevel 到 0-3,不应抛异常")
        }
    }

    // ============================================================
    // v45.27 Sprint 25:新测试 — 验证 thin forward + 异常 fallback
    // ============================================================

    @Test
    fun `adapter forwards decide to dualClient (thin forward)`() = runBlocking {
        // 构造一个 record calls 的 mock
        var called = 0
        val recordingDualClient = MockHongyuanDualModelClient(decideFn = { query ->
            called++
            DualModelDecision(
                strategy = Strategy.LOCAL_FIRST,
                reason = "Mock鸿元:recorded call #$called",
                privacyLevel = 1,
                complexity = ComplexityLevel.SIMPLE,
                fallbackChain = emptyList(),
            )
        })
        val recordingAdapter = InferenceRouterDualModelAdapter(recordingDualClient)
        recordingAdapter.decide(
            DualModelQuery(queryText = "hi", personaJson = "{}", cloudEnabled = true)
        )
        recordingAdapter.decide(
            DualModelQuery(queryText = "world", personaJson = "{}", cloudEnabled = true)
        )
        assertEquals(2, called)
    }

    @Test
    fun `adapter returns OFFLINE_ONLY on dualClient exception`() = runBlocking {
        val errorDualClient = MockHongyuanDualModelClient(decideFn = { _ ->
            throw RuntimeException("鸿元 C-ABI 失败")
        })
        val errorAdapter = InferenceRouterDualModelAdapter(errorDualClient)
        val decision = errorAdapter.decide(
            DualModelQuery(queryText = "hi", personaJson = """{"personaType":"PRIVATE"}""")
        )
        assertEquals(Strategy.OFFLINE_ONLY, decision.strategy)
        assertEquals(3, decision.privacyLevel)
        assertTrue(decision.reason.contains("inference 异常降级"))
    }

    @Test
    fun `adapter does NOT compute complexity itself (delegated to dualClient)`() = runBlocking {
        // Mock 鸿元返 MEDIUM(不依赖 query 长度)
        val dualClient = MockHongyuanDualModelClient(decideFn = { _ ->
            DualModelDecision(
                strategy = Strategy.LOCAL_FIRST,
                reason = "Mock鸿元:固定 MEDIUM",
                privacyLevel = 1,
                complexity = ComplexityLevel.MEDIUM,  // ← 不依赖 query 长度
                fallbackChain = emptyList(),
            )
        })
        val adapter = InferenceRouterDualModelAdapter(dualClient)
        // query 长度 < 100(原 4 条规则会估算 SIMPLE),但 mock 返 MEDIUM
        val decision = adapter.decide(
            DualModelQuery(queryText = "hi", personaJson = "{}", cloudEnabled = true)
        )
        assertEquals(ComplexityLevel.MEDIUM, decision.complexity)  // 来自 mock 而非估算
    }
}