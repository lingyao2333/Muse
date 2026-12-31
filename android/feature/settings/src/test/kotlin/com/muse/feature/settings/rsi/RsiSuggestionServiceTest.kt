// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// RsiSuggestionServiceTest — B4:验证建议解析与接受请求

package com.muse.feature.settings.rsi

import com.hongyuan.sdk.v45.JnaHongyuanAutoTuneClient
import com.muse.memory.repo.MemoryRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RsiSuggestionServiceTest {

    private val mockClient: JnaHongyuanAutoTuneClient = mockk()
    private val memoryRepo: MemoryRepository = mockk(relaxed = true)
    private val service = RsiSuggestionService(mockClient, memoryRepo)

    @Test
    fun `listSuggestions parses suggestions json`() = runTest {
        every { mockClient.getAutoTuneSuggestions("""{"limit":20}""") } returns
            """{"suggestions":[{"id":"cand-1","kind":"memory_promote","payload":{"k":"v"},"confidence":0.82,"status":"pending"}],"count":1}"""

        val result = service.listSuggestions()

        assertTrue(result.isSuccess)
        val list = result.getOrThrow()
        assertEquals(1, list.size)
        assertEquals("cand-1", list[0].id)
        assertEquals("memory_promote", list[0].kind)
        assertEquals(0.82f, list[0].confidence, 0.001f)
        assertEquals("pending", list[0].status)
    }

    @Test
    fun `listSuggestions fails on error prefix`() = runTest {
        every { mockClient.getAutoTuneSuggestions(any()) } returns "error: not_implemented"

        val result = service.listSuggestions()

        assertTrue(result.isFailure)
    }

    @Test
    fun `accept sends suggestion_id and succeeds on ok`() = runTest {
        every { mockClient.acceptSuggestion(any()) } returns
            """{"ok":true,"suggestion_id":"cand-1","applied_at_ms":1700000000000,"status":"accepted"}"""

        val result = service.accept("cand-1")

        assertTrue(result.isSuccess)
        verify(exactly = 1) {
            mockClient.acceptSuggestion(match { it.contains(""""suggestion_id":"cand-1"""") })
        }
        coVerify(exactly = 1) {
            memoryRepo.storeSystem("system:rsi:accepted.cand-1", any(), any(), any())
        }
    }

    @Test
    fun `accept fails when base returns ok false`() = runTest {
        every { mockClient.acceptSuggestion(any()) } returns """{"ok":false,"status":"not_found"}"""

        val result = service.accept("missing")

        assertTrue(result.isFailure)
    }
}
