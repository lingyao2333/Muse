// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// RsiSuggestionServiceInstrumentedTest — B4:真 JNA GetAutoTuneSuggestions 走通

package com.muse.app.rsi

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.muse.feature.settings.rsi.RsiSuggestionService
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import javax.inject.Inject

@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class RsiSuggestionServiceInstrumentedTest {

    @get:Rule
    var hiltRule = HiltAndroidRule(this)

    @Inject
    lateinit var service: RsiSuggestionService

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @Test
    fun listSuggestions_calls_real_cabi_and_returns_result() = runBlocking {
        val result = service.listSuggestions()
        assertNotNull(result)
        assertTrue(
            "real C-ABI listSuggestions should succeed (may be empty), got: ${result.exceptionOrNull()}",
            result.isSuccess,
        )
        // 空列表也是合法状态(基座当前可能无建议)
        assertNotNull(result.getOrNull())
    }
}
