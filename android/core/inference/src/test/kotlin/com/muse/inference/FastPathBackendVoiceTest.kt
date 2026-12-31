// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// FastPathBackendVoiceTest — 2026-12-24:语音路径 resolveVoice 结果必须贯穿推理与记忆写回

package com.muse.inference

import com.muse.local.MuseLocalProvider
import com.muse.memory.repo.MemoryRepository
import com.muse.memory.repo.PersonaProfile
import com.muse.memory.repo.PersonaProfileStore
import com.muse.protocol.ContentType
import com.muse.protocol.HybridResponse
import com.muse.protocol.PersonaType
import com.muse.protocol.SensitiveTextGate
import com.muse.protocol.SensitiveVerdict
import com.muse.protocol.hongyuan.HybridRequest
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class FastPathBackendVoiceTest {

    private val memoryRepository = mockk<MemoryRepository>(relaxed = true)
    private val profileStore = mockk<PersonaProfileStore>(relaxed = true)
    private val dispatcher = mockk<MuseHybridDispatcher>(relaxed = true)
    private val sensitiveGate = mockk<SensitiveTextGate>(relaxed = true)
    private val localProvider = mockk<MuseLocalProvider>(relaxed = true)
    private lateinit var backend: FastPathBackend

    @Before
    fun setUp() {
        coEvery { memoryRepository.searchRelevant(any(), any(), any(), any(), any(), any()) } returns emptyList()
        coEvery { memoryRepository.searchSystem(any(), any(), any(), any(), any()) } returns emptyList()
        coEvery { profileStore.load(any()) } returns PersonaProfile()
        coEvery { sensitiveGate.check(any()) } returns SensitiveVerdict(isSensitive = false)
        coEvery { localProvider.transcribeVoice(any()) } returns "语音转写文本"
        backend = FastPathBackend(
            memoryRepository = memoryRepository,
            personaProfileStore = profileStore,
            museHybridDispatcher = dispatcher,
            sensitiveGate = sensitiveGate,
            localProvider = localProvider,
        )
    }

    private fun voiceRequest() = InferenceRequest(
        personaType = PersonaType.MASTER,
        input = "[用户附带了一段语音:3.2 秒]",
        contentType = ContentType.VOICE.ordinal,
        attachmentUri = "file:///tmp/voice.wav",
    )

    @Test
    fun `infer clears voice attachment and stores transcript in memory`() = runTest {
        val hybridSlot = slot<HybridRequest>()
        coEvery { dispatcher.dispatch(capture(hybridSlot)) } returns
            HybridResponse.Success(output = "好的", source = "local", latencyMs = 1)
        val inputSlot = slot<String>()
        coEvery {
            memoryRepository.storeConversationTurn(any(), any(), capture(inputSlot), any(), any())
        } returns "persona:MASTER:user.message.1"

        backend.infer(voiceRequest())

        assertEquals(0, hybridSlot.captured.contentType)
        assertNull(hybridSlot.captured.attachmentUri)
        assertEquals("语音转写文本", inputSlot.captured)
    }

    @Test
    fun `inferStream clears voice attachment and stores transcript in memory`() = runTest {
        val hybridSlot = slot<HybridRequest>()
        every { dispatcher.dispatchStreamEvents(capture(hybridSlot)) } returns flowOf(
            StreamUpdate.Completed(
                InferenceResponse(
                    path = InferencePath.FAST_PATH,
                    content = "流式回复",
                    tokensUsed = 2,
                    inferenceTimeMs = 1,
                    source = "local",
                ),
            ),
        )
        val inputSlot = slot<String>()
        coEvery {
            memoryRepository.storeConversationTurn(any(), any(), capture(inputSlot), any(), any())
        } returns "persona:MASTER:user.message.2"

        backend.inferStream(voiceRequest()).toList()

        // 修复前此处是 request.contentType=VOICE / attachmentUri 非空 → 二次 ASR
        assertEquals(0, hybridSlot.captured.contentType)
        assertNull(hybridSlot.captured.attachmentUri)
        // 修复前写入的是占位符而非 ASR 文本
        assertEquals("语音转写文本", inputSlot.captured)
        coVerify(exactly = 1) { localProvider.transcribeVoice(any()) }
    }
}
