// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ContactManualModeInstrumentedTest — B2:确认联系人分析保持手动模式(云端 Provider 不可用)

package com.muse.app.contact

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.muse.feature.contact.DoubaoContactAnalyzerProvider
import com.muse.feature.contact.ManualContactAnalyzerProvider
import com.muse.feature.contact.OpenaiContactAnalyzerProvider
import com.muse.feature.contact.WenxinContactAnalyzerProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ContactManualModeInstrumentedTest {

    @Test
    fun cloud_providers_unavailable_and_manual_works() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        assertFalse(DoubaoContactAnalyzerProvider(ctx).available())
        assertFalse(WenxinContactAnalyzerProvider(ctx).available())
        assertFalse(OpenaiContactAnalyzerProvider(ctx).available())

        val manual = ManualContactAnalyzerProvider()
        assertTrue(manual.available())
        val result = manual.analyze("")
        assertEquals("manual", result.providerId)
    }
}
