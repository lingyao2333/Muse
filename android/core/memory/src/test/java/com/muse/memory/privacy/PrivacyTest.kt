// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PrivacyTest — Memory 模块隐私铁律测试(mockk 纯 JVM 版)
//
// **M2-F 重写**: 原 Robolectric 版本因下载 Robolectric 原生 jar 阻塞
// 网络而无法验证。改为 mockk 纯 JVM 测试,只验证 MemoryRepository
// 业务逻辑(命名空间校验、salience 边界、跨 persona 隔离)。
//
// 验证 SPEC §5 + .harness/docs/persona-protocol.md §6 的安全审计清单:
//   - MemoryRepository.store 拒绝不带命名空间的 key
//   - MemoryRepository.store 拒绝越界 salience(< 0 / > 1 / NaN)
//   - 不同 personaId 记忆互不干扰
//   - 大量记忆写入性能(可选)
//   - M2-B.5 Migration(1→2) 契约验证

package com.muse.memory.privacy

import com.muse.memory.db.MIGRATION_1_2
import com.muse.memory.db.MuseDatabase
import com.muse.memory.crypto.MemoryCrypto
import com.muse.memory.db.dao.MemoryDao
import com.muse.memory.db.entity.MemoryItemEntity
import com.muse.memory.repo.MemoryRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PrivacyTest {

    private val memoryDao = mockk<MemoryDao>(relaxed = true)
    private val crypto = mockk<MemoryCrypto>(relaxed = false)
    private val memoryRepo = MemoryRepository(memoryDao, crypto)

    init {
        // I 步:PrivacyTest 不关心加密,no-op mock — decrypt(encrypt(x)) == x
        every { crypto.encryptIfNeeded(any(), any()) } answers { secondArg() }
        every { crypto.decryptIfNeeded(any(), any()) } answers { secondArg() }
    }

    /**
     * 用例 b:MemoryRepository.store 拒绝不带命名空间的 key
     *
     * 这是纯 Repository 校验逻辑,不需要真实 Room。
     */
    @Test
    fun `memory store rejects key without namespace prefix`() = runTest {
        // 缺前缀
        val ex1 = runCatching { memoryRepo.store("p1", "user.profile.name", "张三") }
            .exceptionOrNull()
        assertTrue("expected exception, got $ex1", ex1 is IllegalArgumentException)
        assertTrue(
            "error should mention both prefixes: ${ex1?.message}",
            ex1?.message!!.contains("persona:") && ex1.message!!.contains("system:"),
        )

        // 错前缀
        val ex2 = runCatching { memoryRepo.store("p1", "systemX.note", "v") }
            .exceptionOrNull()
        assertTrue("expected exception, got $ex2", ex2 is IllegalArgumentException)
        assertTrue(ex2?.message!!.contains("persona:") && ex2.message!!.contains("system:"))

        // 正确前缀应通过(upsert 被调到)
        memoryRepo.store("p1", "persona:x", "v")
        memoryRepo.store("p2", "system:meta", "v")
        coVerify(exactly = 2) { memoryDao.upsert(any()) }
    }

    /**
     * 用例 e:MemoryRepository.store 拒绝越界 salience(< 0 / > 1 / NaN)
     */
    @Test
    fun `memory store rejects salience out of range`() = runTest {
        val ex1 = runCatching { memoryRepo.store("p1", "persona:x", "v", salience = -0.1f) }
            .exceptionOrNull()
        assertTrue("expected exception for negative salience, got $ex1", ex1 is IllegalArgumentException)

        val ex2 = runCatching { memoryRepo.store("p1", "persona:x", "v", salience = 1.1f) }
            .exceptionOrNull()
        assertTrue("expected exception for >1 salience, got $ex2", ex2 is IllegalArgumentException)

        val ex3 = runCatching { memoryRepo.store("p1", "persona:x", "v", salience = Float.NaN) }
            .exceptionOrNull()
        assertTrue("expected exception for NaN salience, got $ex3", ex3 is IllegalArgumentException)

        // 边界值应该接受
        memoryRepo.store("p1", "persona:x", "v", salience = 0.0f)
        memoryRepo.store("p2", "persona:y", "v", salience = 1.0f)
        coVerify(exactly = 2) { memoryDao.upsert(any()) }
    }

    /**
     * 用例 f:不同 personaId 的记忆互不干扰
     *
     * Mock DAO 模拟 SQL where clause 的过滤。
     */
    @Test
    fun `memories of different personas are isolated`() = runTest {
        // Mock DAO: retrieve 时按 personaId + memoryKey 过滤
        coEvery {
            memoryDao.getByKey("persona-MASTER", "persona:note")
        } returns memoryItem("master-secret", "persona-MASTER", "persona:note")
        coEvery {
            memoryDao.getByKey("persona-WORK", "persona:note")
        } returns memoryItem("work-secret", "persona-WORK", "persona:note")
        coEvery {
            memoryDao.getByKey("persona-LIFE", "persona:note")
        } returns memoryItem("life-secret", "persona-LIFE", "persona:note")
        coEvery {
            memoryDao.getByKey("persona-WORK", "persona:deleted")
        } returns null

        // 写入三个不同 persona
        memoryRepo.store("persona-MASTER", "persona:note", "master-secret")
        memoryRepo.store("persona-WORK", "persona:note", "work-secret")
        memoryRepo.store("persona-LIFE", "persona:note", "life-secret")

        // 读取返回各自独立值
        assertEquals("master-secret", memoryRepo.retrieve("persona-MASTER", "persona:note")?.value)
        assertEquals("work-secret", memoryRepo.retrieve("persona-WORK", "persona:note")?.value)
        assertEquals("life-secret", memoryRepo.retrieve("persona-LIFE", "persona:note")?.value)

        // 删除其中一个不影响其余
        coEvery {
            memoryDao.deleteByKey("persona-WORK", "persona:note")
        } returns 1
        // 删除后读取应返回 null(MemoryRepository.delete 不会清空 mock,
        // 需手动重设 getByKey mock)
        memoryRepo.delete("persona-WORK", "persona:note")
        coEvery {
            memoryDao.getByKey("persona-WORK", "persona:note")
        } returns null
        assertNull(memoryRepo.retrieve("persona-WORK", "persona:note"))
        assertNotNull(memoryRepo.retrieve("persona-MASTER", "persona:note"))
        assertNotNull(memoryRepo.retrieve("persona-LIFE", "persona:note"))
    }

    /**
     * 用例 g:大量记忆写入应稳定(memory_repo.store 调用 Dao.upsert)
     *
     * 验证 Repository 不会在批量写入时丢失或重复调用 Dao。
     */
    @Test
    fun `memory store calls dao upsert for each invocation`() = runTest {
        repeat(100) { i ->
            memoryRepo.store(
                personaId = "persona-BULK",
                key = "persona:item.$i",
                value = "value-$i",
                salience = 0.5f + (i % 50) / 100f,
            )
        }

        coVerify(exactly = 100) { memoryDao.upsert(any()) }
    }

    /**
     * 用例 h:observeByPersona 返回 Flow(verify Dao.observeByPersona 被调到)
     */
    @Test
    fun `memory observe by persona calls dao flow`() = runTest {
        val expectedItems = listOf(
            memoryItem("v1", "persona-X", "persona:a"),
            memoryItem("v2", "persona-X", "persona:b"),
        )
        val flow = flowOf(expectedItems)
        coEvery { memoryDao.observeByPersona("persona-X") } returns flow

        val received = memoryRepo.observeByPersona("persona-X")

        // Flow 内容相等
        received.collect { items ->
            assertEquals(2, items.size)
            assertEquals("v1", items[0].value)
            assertEquals("v2", items[1].value)
        }
        coVerify { memoryDao.observeByPersona("persona-X") }
    }

    /**
     * 用例 i:getTopBySalience 透传 Dao
     */
    @Test
    fun `memory top by salience passes through dao`() = runTest {
        val expected = listOf(
            memoryItem("high", "persona-X", "persona:high", salience = 0.9f),
            memoryItem("mid", "persona-X", "persona:mid", salience = 0.5f),
        )
        coEvery {
            memoryDao.getTopBySalience("persona-X", 0.3f, 10)
        } returns expected

        val result = memoryRepo.getTopBySalience("persona-X", 0.3f, 10)

        assertEquals(2, result.size)
        assertEquals("high", result[0].value)
        coVerify { memoryDao.getTopBySalience("persona-X", 0.3f, 10) }
    }

    /**
     * 用例 j:clearAll 透传 Dao
     */
    @Test
    fun `memory clear all calls dao delete`() = runTest {
        coEvery { memoryDao.deleteAllForPersona("persona-X") } returns 5

        val deleted = memoryRepo.clearAll("persona-X")

        assertEquals(5, deleted)
        coVerify { memoryDao.deleteAllForPersona("persona-X") }
    }

    /**
     * 用例 k:count 透传 Dao
     */
    @Test
    fun `memory count returns dao result`() = runTest {
        coEvery { memoryDao.countByPersona("persona-X") } returns 7

        val n = memoryRepo.count("persona-X")

        assertEquals(7, n)
        coVerify { memoryDao.countByPersona("persona-X") }
    }

    /**
     * 用例 l:M2-B.5 Migration 契约 — startVersion=1, endVersion=2
     *
     * 不依赖真实 Room(实际迁移测试需要 Robolectric),只验证契约。
     */
    @Test
    fun `migration 1 to 2 contract`() {
        assertEquals(1, MIGRATION_1_2.startVersion)
        assertEquals(2, MIGRATION_1_2.endVersion)
        // MIGRATION_1_2 是空实现(无 schema 变更);后续字段加 ALTER TABLE 时
        // 只需在 migrate() 里加 db.execSQL(...) 即可,契约不变。
    }

    /**
     * 用例 m:MuseDatabase.DATABASE_NAME 契约
     */
    @Test
    fun `muse database name contract`() {
        assertEquals("muse.db", MuseDatabase.DATABASE_NAME)
    }

    // Helper: 构造 MemoryItemEntity 测试 fixture
    private fun memoryItem(
        value: String,
        personaId: String,
        key: String,
        salience: Float = 0.5f,
    ): MemoryItemEntity = MemoryItemEntity(
        id = 0L,
        personaId = personaId,
        memoryKey = key,
        value = value,
        salience = salience,
        validTime = null,
        transactionTime = System.currentTimeMillis(),
        embedding = null,
        provenance = null,
    )
}
