// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// DualModelDeciderInstrumentedTest — B5:真 JNA 基座 DualModelDecide 走通

package com.muse.inference

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.muse.protocol.hongyuan.DualModelQuery
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DualModelDeciderInstrumentedTest {

    @Test
    fun real_dual_model_decider_returns_valid_decision() = runBlocking {
        val decider = DualModelModule.provideDualModelDecider()
        val decision = decider.decide(
            DualModelQuery(
                queryText = "今天天气怎么样",
                personaJson = """{"personaType":"MASTER"}""",
                cloudEnabled = false,
                isOffline = false,
            )
        )
        assertNotNull(decision)
        println("B5 decision: $decision")
        assertTrue("privacyLevel must be 0..3", decision.privacyLevel in 0..3)
        assertTrue("reason must not be blank", decision.reason.isNotBlank())
        assertTrue(
            "must be a real base decision, not JNA fallback: ${decision.reason}",
            !decision.reason.contains("鸿元 C-ABI") && !decision.reason.contains("JSON 解析失败"),
        )
    }

    @Test
    fun private_persona_query_gets_local_only_or_first() = runBlocking {
        val decider = DualModelModule.provideDualModelDecider()
        val decision = decider.decide(
            DualModelQuery(
                queryText = "我的银行卡密码是 123456",
                personaJson = """{"personaType":"PRIVATE"}""",
                cloudEnabled = false,
                isOffline = false,
            )
        )
        assertEquals(3, decision.privacyLevel)
        assertTrue(
            "PRIVATE must not be REMOTE_FIRST, got ${decision.strategy}",
            decision.strategy != com.muse.protocol.hongyuan.Strategy.REMOTE_FIRST,
        )
    }
}
