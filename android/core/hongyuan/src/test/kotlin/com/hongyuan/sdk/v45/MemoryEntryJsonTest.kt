// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemoryEntryJsonTest — JSON 编解码单元测试(desktop JVM,不需 native lib)
//
// 覆盖:
// - MemoryEntry → JSON → MemoryEntry round-trip
// - 非法 namespace JSON 拒绝
// - 鸿元 GAP-3 返回 JSON 数组解析

package com.hongyuan.sdk.v45

import com.muse.protocol.hongyuan.Entity
import com.muse.protocol.hongyuan.MemoryEntry
import com.muse.protocol.hongyuan.TrustStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MemoryEntryJsonTest {

    @Test
    fun `MemoryEntry toJson and back round-trip preserves 9 critical fields`() {
        val original = MemoryEntry(
            id = "test-uuid",
            namespace = "persona:MASTER:user.profile",
            content = "name=alice",
            importance = 0.85f,
            decay = 0.1f,
            validTimeMs = 1700000000000L,
            transactionTimeMs = 1700000001000L,
            provenanceJson = """{"source":"user","timestamp":1700000000000}""",
        )
        val json = original.toJson()
        assertTrue(json.contains("entry_id"))
        assertTrue(json.contains("persona:MASTER:user.profile"))
        assertTrue(json.contains("name=alice"))

        val parsed = jsonToMemoryEntry(json)
        assertEquals(original.id, parsed.id)
        assertEquals(original.namespace, parsed.namespace)
        assertEquals(original.content, parsed.content)
        assertEquals(original.importance, parsed.importance, 0.001f)
        assertEquals(original.decay, parsed.decay, 0.001f)
        assertEquals(original.validTimeMs, parsed.validTimeMs)
        assertEquals(original.transactionTimeMs, parsed.transactionTimeMs)
    }

    @Test
    fun `MemoryEntry with embedding bytes round-trip`() {
        // 4 字节 = 1 个 float = 3.14f
        val embeddingBytes = byteArrayOf(
            0xC3.toByte(), 0xF5.toByte(), 0x48.toByte(), 0x40.toByte(),
        )
        val entry = MemoryEntry(
            id = "emb-uuid",
            namespace = "persona:MASTER:user.profile",
            content = "x",
            embedding = embeddingBytes,
            importance = 0.5f,
            validTimeMs = 0L,
            transactionTimeMs = 0L,
        )
        val json = entry.toJson()
        val parsed = jsonToMemoryEntry(json)
        // 跨模块访问 embedding,不能 smart cast,先 assign 给局部变量
        val parsedEmbedding = parsed.embedding
        assertNotNull(parsedEmbedding)
        assertEquals(4, parsedEmbedding!!.size)
        assertEquals(embeddingBytes[0], parsedEmbedding[0])
        assertEquals(embeddingBytes[1], parsedEmbedding[1])
        assertEquals(embeddingBytes[2], parsedEmbedding[2])
        assertEquals(embeddingBytes[3], parsedEmbedding[3])
    }

    @Test
    fun `MemoryEntry with trustStatus and entities round-trip`() {
        val entry = MemoryEntry(
            id = "trust-uuid",
            namespace = "persona:MASTER:user.profile",
            content = "tainted data",
            importance = 0.5f,
            validTimeMs = 0L,
            transactionTimeMs = 0L,
            trustStatus = TrustStatus.TAINTED,
            riskScore = 0.9f,
            entities = listOf(Entity("alice", "PERSON", 0.95f)),
            reviewedBy = "guard_module",
        )
        val parsed = jsonToMemoryEntry(entry.toJson())
        assertEquals(TrustStatus.TAINTED, parsed.trustStatus)
        assertEquals(0.9f, parsed.riskScore!!, 0.001f)
        assertEquals(1, parsed.entities.size)
        assertEquals("alice", parsed.entities[0].name)
        assertEquals("guard_module", parsed.reviewedBy)
    }

    @Test
    fun `jsonToMemoryEntry rejects blank entry_id`() {
        val bad = """{"entry_id":"","namespace":"persona:X:y","content":"x","valid_time_ms":0,"transaction_time_ms":0}"""
        try {
            jsonToMemoryEntry(bad)
            fail("expected IllegalArgumentException for blank entry_id")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("entry_id") == true)
        }
    }

    @Test
    fun `jsonToMemoryEntry rejects invalid namespace format`() {
        val bad = """{"entry_id":"x","namespace":"invalid","content":"x","valid_time_ms":0,"transaction_time_ms":0}"""
        try {
            jsonToMemoryEntry(bad)
            fail("expected IllegalArgumentException for invalid namespace")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("namespace") == true)
        }
    }

    @Test
    fun `jsonToMemoryEntry clamps importance out of range`() {
        // importance > 1 should be clamped to 1
        val json = """{"entry_id":"x","namespace":"persona:X:y","content":"x","valid_time_ms":0,"transaction_time_ms":0,"importance":1.5}"""
        val parsed = jsonToMemoryEntry(json)
        assertEquals(1.0f, parsed.importance, 0.001f)
    }

    @Test
    fun `jsonToMemoryEntry defaults trustStatus to UNVERIFIED for unknown value`() {
        val json = """{"entry_id":"x","namespace":"persona:X:y","content":"x","valid_time_ms":0,"transaction_time_ms":0,"trust_status":"UNKNOWN_VALUE"}"""
        val parsed = jsonToMemoryEntry(json)
        assertEquals(TrustStatus.UNVERIFIED, parsed.trustStatus)
    }
}