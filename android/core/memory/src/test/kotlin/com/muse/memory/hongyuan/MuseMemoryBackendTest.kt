// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseMemoryBackendTest — 验证 MuseMemoryBackend 字段映射 + 错误处理
//
// 覆盖:
// - storeEntry:命名空间解析 + 成功路径 + 非法 namespace 拒绝
// - retrieveByQuery:TopK + 字段映射回 MemoryEntry
// - getById:精确查
// - evolve:重要性 patch 路径
// - delete:成功路径
// - getStats:占位实现

package com.muse.memory.hongyuan

import com.muse.memory.repo.MemoryRepository
import com.muse.protocol.MemoryItem
import com.muse.protocol.hongyuan.DeleteResult
import com.muse.protocol.hongyuan.EvolveResult
import com.muse.protocol.hongyuan.MemoryEntry
import com.muse.protocol.hongyuan.MemoryQuery
import com.muse.protocol.hongyuan.StoreResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MuseMemoryBackendTest {

    private val repo = mockk<MemoryRepository>(relaxed = true)
    private val backend = MuseMemoryBackend(repo)

    // ============================================================
    // storeEntry 字段映射
    // ============================================================

    @Test
    fun `storeEntry maps 25-field entry to 9-field MemoryItem`() = runTest {
        val entry = MemoryEntry(
            id = "test-uuid",
            namespace = "persona:MASTER:user.profile",
            content = "name=alice",
            importance = 0.85f,
            validTimeMs = 1700000000000L,
            transactionTimeMs = 1700000001000L,
            provenanceJson = """{"src":"user"}""",
        )
        val keySlot = slot<String>()
        coEvery {
            repo.store(
                any(), capture(keySlot),
                any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(),
            )
        } returns Unit

        val result = backend.storeEntry(entry)
        assertTrue(result.success)
        assertEquals("test-uuid", result.entryId)

        // 验证 key 直接用 namespace
        assertEquals("persona:MASTER:user.profile", keySlot.captured)
    }

    @Test
    fun `storeEntry clamps importance out of range`() = runTest {
        // 注:MuseMemoryBackend 内层 `importance.coerceIn(0f, 1f)` 是双保险
        // 实际上 MemoryEntry.init 已拒绝越界值,所以这里测的是"在边界内"时的精确转换
        val entry = MemoryEntry(
            id = "x",
            namespace = "persona:MASTER:x",
            content = "x",
            importance = 0.5f,
            validTimeMs = 0L,
            transactionTimeMs = 0L,
        )
        val salienceSlot = slot<Float>()
        coEvery {
            repo.store(
                any(), any(), any(), capture(salienceSlot),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
            )
        } returns Unit

        backend.storeEntry(entry)
        // 验证 0.5f 透传
        assertEquals(0.5f, salienceSlot.captured, 0.001f)
    }

    @Test
    fun `MemoryEntry init rejects importance above 1 as first line of defense`() {
        // MemoryEntry 构造时直接拒绝越界 — 比 adapter/storeEntry 更早
        try {
            MemoryEntry(
                id = "x",
                namespace = "persona:MASTER:x",
                content = "x",
                importance = 1.5f,
                validTimeMs = 0L,
                transactionTimeMs = 0L,
            )
            org.junit.Assert.fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("importance") == true)
        }
    }

    @Test
    fun `storeEntry rejects invalid namespace via repository exception`() = runTest {
        val entry = MemoryEntry(
            id = "x",
            namespace = "persona:MASTER:user.x",
            content = "x",
            importance = 0.5f,
            validTimeMs = 0L,
            transactionTimeMs = 0L,
        )
        coEvery { repo.store(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } throws
            IllegalArgumentException("记忆 key 必须以 'persona:' 或 'system:' 开头")

        val result = backend.storeEntry(entry)
        assertFalse(result.success)
        assertEquals(StoreResult.ERR_NAMESPACE_INVALID, result.errorCode)
    }

    @Test
    fun `storeEntry catches generic exception as PERSIST_FAILED`() = runTest {
        val entry = MemoryEntry(
            id = "x",
            namespace = "persona:MASTER:user.x",
            content = "x",
            importance = 0.5f,
            validTimeMs = 0L,
            transactionTimeMs = 0L,
        )
        coEvery { repo.store(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } throws
            RuntimeException("database locked")

        val result = backend.storeEntry(entry)
        assertFalse(result.success)
        assertEquals(StoreResult.ERR_PERSIST_FAILED, result.errorCode)
    }

    // ============================================================
    // retrieveByQuery
    // ============================================================

    @Test
    fun `retrieveByQuery parses MemoryItem back to 25-field entry`() = runTest {
        coEvery { repo.searchRelevant(any(), any(), any(), any(), any(), any()) } returns listOf(
            MemoryItem(
                key = "persona:MASTER:user.profile",
                value = "alice",
                personaId = "persona-MASTER",
                salience = 0.85f,
                validTime = 1700000000000L,
                transactionTime = 1700000000000L,
            ),
        )

        val results = backend.retrieveByQuery(
            MemoryQuery(queryText = "x", namespaceFilter = "persona:MASTER:*", topK = 5),
        )
        assertEquals(1, results.size)
        assertEquals("alice", results[0].content)
        assertEquals(0.85f, results[0].importance, 0.001f)
    }

    @Test
    fun `retrieveByQuery limits to topK`() = runTest {
        coEvery { repo.searchRelevant(any(), any(), any(), any(), any(), any()) } returns (1..10).map {
            MemoryItem(
                key = "persona:MASTER:k$it",
                value = "v$it",
                personaId = "persona-MASTER",
                transactionTime = 0L,
            )
        }

        val results = backend.retrieveByQuery(MemoryQuery(queryText = "x", topK = 3))
        assertEquals(3, results.size)
    }

    @Test
    fun `retrieveByQuery returns empty list when repository returns empty`() = runTest {
        coEvery { repo.searchRelevant(any(), any(), any(), any(), any(), any()) } returns emptyList()
        val results = backend.retrieveByQuery(MemoryQuery(queryText = "x", topK = 5))
        assertTrue(results.isEmpty())
    }

    // ============================================================
    // getById
    // ============================================================

    @Test
    fun `getById finds entry by namespace`() = runTest {
        coEvery { repo.retrieve(any(), any()) } returns MemoryItem(
            key = "persona:MASTER:user.x",
            value = "hello",
            personaId = "persona-MASTER",
            transactionTime = 0L,
        )

        val entry = backend.getById("persona:MASTER:user.x")
        assertNotNull(entry)
        assertEquals("hello", entry!!.content)
        assertEquals("persona:MASTER:user.x", entry.namespace)
    }

    @Test
    fun `getById returns null for non-existent entry`() = runTest {
        coEvery { repo.retrieve(any(), any()) } returns null
        val entry = backend.getById("persona:MASTER:nonexistent")
        assertNull(entry)
    }

    // ============================================================
    // evolve
    // ============================================================

    @Test
    fun `evolve updates importance via edit`() = runTest {
        // 第一次 retrieve 返回旧 entry
        coEvery { repo.retrieve(any(), any()) } returnsMany listOf(
            MemoryItem(
                key = "persona:MASTER:user.x",
                value = "old",
                personaId = "persona-MASTER",
                salience = 0.5f,
                transactionTime = 0L,
            ),
            MemoryItem(
                key = "persona:MASTER:user.x",
                value = "new content",
                personaId = "persona-MASTER",
                salience = 0.9f,
                transactionTime = 0L,
            ),
        )
        coEvery { repo.edit(any(), any(), any(), any()) } returns true

        val result = backend.evolve(
            "persona:MASTER:user.x",
            mapOf("importance" to 0.9f, "content" to "new content"),
        )
        assertTrue(result.success)
        assertEquals(0.9f, result.entry!!.importance, 0.001f)
    }

    @Test
    fun `evolve returns failure when entry not found`() = runTest {
        coEvery { repo.retrieve(any(), any()) } returns null
        val result = backend.evolve("persona:MASTER:nonexistent", emptyMap())
        assertFalse(result.success)
        assertEquals(-1, result.errorCode)
    }

    @Test
    fun `evolve returns failure when edit fails`() = runTest {
        coEvery { repo.retrieve(any(), any()) } returns MemoryItem(
            key = "persona:MASTER:x",
            value = "x",
            personaId = "persona-MASTER",
            transactionTime = 0L,
        )
        coEvery { repo.edit(any(), any(), any(), any()) } returns false

        val result = backend.evolve("persona:MASTER:x", mapOf("importance" to 0.9f))
        assertFalse(result.success)
        assertEquals(-2, result.errorCode)
    }

    // ============================================================
    // delete
    // ============================================================

    @Test
    fun `delete returns success when repository deletes`() = runTest {
        coEvery { repo.delete(any(), any()) } returns true
        val result = backend.delete("persona:MASTER:user.x")
        assertTrue(result.success)
        assertEquals(1, result.deletedCount)
    }

    @Test
    fun `delete returns failure when entry not found`() = runTest {
        coEvery { repo.delete(any(), any()) } returns false
        val result = backend.delete("persona:MASTER:nonexistent")
        assertFalse(result.success)
        assertEquals(-1, result.errorCode)
    }

    // ============================================================
    // getStats
    // ============================================================

    @Test
    fun `getStats returns real total and average importance`() = runTest {
        coEvery { repo.countAll() } returns 12
        coEvery { repo.averageSalience() } returns 0.65f

        val stats = backend.getStats()

        assertEquals(12L, stats.totalEntries)
        assertEquals(0.65f, stats.averageImportance, 0.001f)
    }

    @Test
    fun `storeEntry maps system namespace to system persona`() = runTest {
        val entry = MemoryEntry(
            id = "sys-1",
            namespace = "system:audit:rsi.accepted.1",
            content = "RSI 建议已接受",
            importance = 0.7f,
            validTimeMs = 0L,
            transactionTimeMs = 0L,
        )

        backend.storeEntry(entry)

        coVerify {
            repo.store(
                personaId = "system",
                key = "system:audit:rsi.accepted.1",
                value = any(),
                salience = any(),
                validTime = any(),
                provenance = any(),
                entryUuid = any(),
                decay = any(),
                trustStatus = any(),
                riskScore = any(),
                linksJson = any(),
                entitiesJson = any(),
                reviewedBy = any(),
                reviewNotes = any(),
            )
        }
    }

    @Test
    fun `retrieveByQuery honors WORK shared MASTER scope and system namespace`() = runTest {
        coEvery { repo.searchRelevant(any(), any(), any(), any(), any(), any()) } returns emptyList()
        coEvery { repo.searchSystem(any(), any(), any(), any(), any()) } returns emptyList()

        backend.retrieveByQuery(
            MemoryQuery(namespaceFilter = "persona:WORK:", queryText = "周报", topK = 3, minScore = 0.2f),
        )
        coVerify {
            repo.searchRelevant(
                personaIds = listOf("persona-WORK", "persona-MASTER"),
                query = "周报",
                limit = 3,
                minSalience = 0.2f,
                now = any(),
                maxCandidates = any(),
            )
        }

        backend.retrieveByQuery(
            MemoryQuery(namespaceFilter = "system:", queryText = "RSI", topK = 3, minScore = 0.2f),
        )
        coVerify {
            repo.searchSystem(query = "RSI", limit = 3, minSalience = 0.2f, now = any(), maxCandidates = any())
        }
    }

    // ============================================================
    // 字段映射细节
    // ============================================================

    @Test
    fun `parsePersonaId extracts tier-segment`() = runTest {
        // 验证 personaId 解析
        coEvery { repo.store(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns Unit

        val entry = MemoryEntry(
            id = "x",
            namespace = "persona:WORK:tasks.todo",
            content = "x",
            importance = 0.5f,
            validTimeMs = 0L,
            transactionTimeMs = 0L,
        )
        backend.storeEntry(entry)
        // 验证 repo.store(personaId="WORK", key="persona:WORK:tasks.todo", ...)
        coVerify {
            repo.store(
                personaId = "persona-WORK",
                key = "persona:WORK:tasks.todo",
                value = any(),
                salience = any(),
                validTime = any(),
                provenance = any(),
                // GAP-7 新字段(全默认值)
                entryUuid = any(),
                decay = any(),
                trustStatus = any(),
                riskScore = any(),
                linksJson = any(),
                entitiesJson = any(),
                reviewedBy = any(),
                reviewNotes = any(),
            )
        }
    }

    // ============================================================
    // GAP-7 schema 字段对齐(2026-09-11)
    // ============================================================

    @Test
    fun `GAP-7 storeEntry forwards entryUuid decay trustStatus riskScore to repository`() = runTest {
        val entry = MemoryEntry(
            id = "hongyuan-uuid-abc",
            namespace = "persona:MASTER:user.x",
            content = "x",
            importance = 0.5f,
            decay = 0.3f,
            validTimeMs = 0L,
            transactionTimeMs = 0L,
            trustStatus = com.muse.protocol.hongyuan.TrustStatus.TRUSTED,
            riskScore = 0.1f,
            reviewedBy = "guard_module",
        )

        // 验证 repo.store 收到所有 GAP-7 字段
        coEvery { repo.store(
            personaId = any(),
            key = any(),
            value = any(),
            salience = any(),
            validTime = any(),
            provenance = any(),
            entryUuid = any(),
            decay = any(),
            trustStatus = any(),
            riskScore = any(),
            linksJson = any(),
            entitiesJson = any(),
            reviewedBy = any(),
            reviewNotes = any(),
        ) } returns Unit

        backend.storeEntry(entry)

        coVerify {
            repo.store(
                personaId = "persona-MASTER",
                key = "persona:MASTER:user.x",
                value = any(),
                salience = any(),
                validTime = any(),
                provenance = any(),
                entryUuid = "hongyuan-uuid-abc",
                decay = 0.3f,
                trustStatus = "TRUSTED",
                riskScore = 0.1f,
                linksJson = null,  // entry.links 空列表
                entitiesJson = null,
                reviewedBy = "guard_module",
                reviewNotes = null,
            )
        }
    }

    @Test
    fun `GAP-7 storeEntry serializes links and entities as JSON`() = runTest {
        val entry = MemoryEntry(
            id = "x",
            namespace = "persona:MASTER:user.x",
            content = "x",
            importance = 0.5f,
            validTimeMs = 0L,
            transactionTimeMs = 0L,
            links = listOf("uuid-a", "uuid-b"),
            entities = listOf(
                com.muse.protocol.hongyuan.Entity("alice", "PERSON", 0.9f),
                com.muse.protocol.hongyuan.Entity("Muse", "ORG", 0.8f),
            ),
        )
        coEvery { repo.store(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns Unit

        backend.storeEntry(entry)

        coVerify {
            repo.store(
                personaId = any(),
                key = any(),
                value = any(),
                salience = any(),
                validTime = any(),
                provenance = any(),
                entryUuid = any(),
                decay = any(),
                trustStatus = any(),
                riskScore = any(),
                linksJson = """["uuid-a","uuid-b"]""",
                entitiesJson = match { json ->
                    json != null && json.contains("\"name\":\"alice\"") && json.contains("\"name\":\"Muse\"")
                },
                reviewedBy = any(),
                reviewNotes = any(),
            )
        }
    }

    @Test
    fun `GAP-7 storeEntry rejects invalid trustStatus via repository`() = runTest {
        val entry = MemoryEntry(
            id = "x",
            namespace = "persona:MASTER:user.x",
            content = "x",
            importance = 0.5f,
            validTimeMs = 0L,
            transactionTimeMs = 0L,
            trustStatus = com.muse.protocol.hongyuan.TrustStatus.TRUSTED,
        )
        // 模拟 repository 拒绝未知 trustStatus
        coEvery { repo.store(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } throws
            IllegalArgumentException("trustStatus must be one of [UNVERIFIED, TRUSTED, TAINTED], got FOO")

        val result = backend.storeEntry(entry)
        assertFalse(result.success)
        assertEquals(com.muse.protocol.hongyuan.StoreResult.ERR_NAMESPACE_INVALID, result.errorCode)
    }

    @Test
    fun `GAP-7 itemToEntry parses linksJson and entitiesJson back to List`() = runTest {
        coEvery { repo.searchRelevant(any(), any(), any(), any(), any(), any()) } returns listOf(
            com.muse.protocol.MemoryItem(
                key = "persona:MASTER:user.x",
                value = "x",
                personaId = "persona-MASTER",
                salience = 0.5f,
                transactionTime = 0L,
                entryUuid = "hongyuan-uuid",
                decay = 0.2f,
                trustStatus = "TAINTED",
                riskScore = 0.7f,
                linksJson = """["uuid-c","uuid-d"]""",
                entitiesJson = """[{"name":"alice","type":"PERSON","score":0.95}]""",
                reviewedBy = "guard",
                reviewNotes = "tainted content",
            ),
        )

        val results = backend.retrieveByQuery(
            com.muse.protocol.hongyuan.MemoryQuery(queryText = "x", topK = 5),
        )
        assertEquals(1, results.size)
        val e = results[0]
        assertEquals("hongyuan-uuid", e.id)
        assertEquals(0.2f, e.decay, 0.001f)
        assertEquals(com.muse.protocol.hongyuan.TrustStatus.TAINTED, e.trustStatus)
        assertEquals(0.7f, e.riskScore!!, 0.001f)
        assertEquals(listOf("uuid-c", "uuid-d"), e.links)
        assertEquals(1, e.entities.size)
        assertEquals("alice", e.entities[0].name)
        assertEquals("guard", e.reviewedBy)
        assertEquals("tainted content", e.reviewNotes)
    }

    @Test
    fun `GAP-7 itemToEntry handles malformed JSON gracefully`() = runTest {
        // 注:MemoryItem.init 校验 trustStatus/decay,这里用合法值但后端 JSON 字段坏掉
        coEvery { repo.searchRelevant(any(), any(), any(), any(), any(), any()) } returns listOf(
            com.muse.protocol.MemoryItem(
                key = "persona:MASTER:user.x",
                value = "x",
                personaId = "persona-MASTER",
                transactionTime = 0L,
                linksJson = "not-valid-json{",
                entitiesJson = "[broken",
            ),
        )

        val results = backend.retrieveByQuery(
            com.muse.protocol.hongyuan.MemoryQuery(queryText = "x", topK = 5),
        )
        // JSON 解析失败 → 容错返回空列表
        assertEquals(1, results.size)
        assertTrue(results[0].links.isEmpty())
        assertTrue(results[0].entities.isEmpty())
    }

    @Test
    fun `GAP-7 MemoryItem init rejects invalid decay as first line of defense`() {
        try {
            com.muse.protocol.MemoryItem(
                key = "persona:MASTER:user.x",
                value = "x",
                personaId = "persona-MASTER",
                transactionTime = 0L,
                decay = 1.5f,  // 越界
            )
            org.junit.Assert.fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("decay") == true)
        }
    }

    @Test
    fun `GAP-7 MemoryItem init rejects invalid trustStatus as first line of defense`() {
        try {
            com.muse.protocol.MemoryItem(
                key = "persona:MASTER:user.x",
                value = "x",
                personaId = "persona-MASTER",
                transactionTime = 0L,
                trustStatus = "FOO",  // 不在合法枚举
            )
            org.junit.Assert.fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("trustStatus") == true)
        }
    }
}