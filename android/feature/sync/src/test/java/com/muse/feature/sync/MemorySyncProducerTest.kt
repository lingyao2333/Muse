// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemorySyncProducerTest — 记忆 4.1:MEMORY_BACKUP 门控 / PRIVATE 零外传 / payload 可回读

package com.muse.feature.sync

import com.muse.memory.repo.MemoryRepository
import com.muse.protocol.MemoryItem
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class MemorySyncProducerTest {

    private val repo = mockk<MemoryRepository>(relaxed = false)

    private fun item(personaId: String, key: String, value: String, ts: Long = 100L) = MemoryItem(
        key = key,
        value = value,
        personaId = personaId,
        transactionTime = ts,
    )

    @Test
    fun `denied consent produces nothing and does not read db`() = runTest {
        val producer = MemorySyncProducer(repo) { false }

        val records = producer.produce("device-1")

        assertTrue(records.isEmpty())
        coVerify(exactly = 0) { repo.listForSync(any()) }
    }

    @Test
    fun `produces encrypted-ready records excluding PRIVATE defensively`() = runTest {
        coEvery { repo.listForSync(any()) } returns listOf(
            item("persona-MASTER", "persona:MASTER:user.city", "上海", ts = 200L),
            item("persona-PRIVATE", "persona:PRIVATE:user.secret", "私密", ts = 300L),
        )
        val producer = MemorySyncProducer(repo) { true }

        val records = producer.produce("device-1")

        assertEquals(1, records.size)
        val rec = records[0]
        assertEquals(MemorySyncProducer.COLLECTION, rec.collection)
        assertEquals("persona-MASTER|persona:MASTER:user.city", rec.key)
        assertEquals(200L, rec.version)
        assertEquals("device-1", rec.deviceId)
        val decoded = Json.decodeFromString(MemoryItem.serializer(), String(rec.payload, Charsets.UTF_8))
        assertEquals("上海", decoded.value)
        assertFalse(String(rec.payload).contains("PRIVATE"))
    }

    @Test
    fun `producePending base64 round-trips payload`() = runTest {
        coEvery { repo.listForSync(any()) } returns listOf(
            item("persona-MASTER", "persona:MASTER:user.city", "上海"),
        )
        val producer = MemorySyncProducer(repo) { true }

        val pending = producer.producePending("device-9")

        assertEquals(1, pending.size)
        val decoded = String(Base64.getDecoder().decode(pending[0].payloadB64), Charsets.UTF_8)
        assertTrue(decoded.contains("上海"))
        assertEquals("device-9", pending[0].deviceId)
    }
}
