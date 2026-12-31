// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemoryFeatureTest — 记忆 4.1/4.2 核心逻辑测试
//   - 相关性检索(词重叠 + 衰减 + 反投毒/过期过滤)
//   - 对话写入提炼(去重 + 启发式显著度 + 条数裁剪)
//   - 人格作用域(MemoryScope) 与人格画像存储(PersonaProfileStore)

package com.muse.memory.repo

import com.muse.memory.crypto.MemoryCrypto
import com.muse.memory.db.dao.MemoryDao
import com.muse.memory.db.entity.MemoryItemEntity
import com.muse.protocol.MemoryItem
import com.muse.protocol.PersonaType
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryFeatureTest {

    private val dao = mockk<MemoryDao>(relaxed = true)
    private val crypto = mockk<MemoryCrypto>(relaxed = false)
    private val repo = MemoryRepository(dao, crypto)

    init {
        every { crypto.encryptIfNeeded(any(), any()) } answers { secondArg() }
        every { crypto.decryptIfNeeded(any(), any()) } answers { secondArg() }
    }

    private fun entity(
        key: String,
        value: String,
        salience: Float = 0.5f,
        personaId: String = "persona-MASTER",
        transactionTime: Long = 1_000L,
        decay: Float = 0f,
        trustStatus: String = "UNVERIFIED",
        validTime: Long? = null,
        riskScore: Float? = null,
    ) = MemoryItemEntity(
        personaId = personaId,
        memoryKey = key,
        value = value,
        salience = salience,
        validTime = validTime,
        transactionTime = transactionTime,
        decay = decay,
        trustStatus = trustStatus,
        riskScore = riskScore,
    )

    @Test
    fun `searchRelevant ranks query match above higher salience non-match`() = runTest {
        coEvery { dao.listByPersonas(any(), any()) } returns listOf(
            entity("persona:MASTER:user.coffee", "用户喜欢喝拿铁咖啡", salience = 0.4f),
            entity("persona:MASTER:user.weather", "今天天气不错", salience = 0.9f),
        )

        val result = repo.searchRelevant(listOf("persona-MASTER"), query = "咖啡", limit = 5, now = 2_000L)

        assertEquals(2, result.size)
        assertEquals("persona:MASTER:user.coffee", result[0].key)
    }

    @Test
    fun `searchRelevant filters tainted and expired memories`() = runTest {
        coEvery { dao.listByPersonas(any(), any()) } returns listOf(
            entity("persona:MASTER:a", "有效记忆", salience = 0.8f),
            entity("persona:MASTER:b", "被投毒记忆", salience = 0.9f, trustStatus = "TAINTED"),
            entity("persona:MASTER:c", "已过期记忆", salience = 0.9f, validTime = 500L),
        )

        val result = repo.searchRelevant(listOf("persona-MASTER"), query = "记忆", limit = 5, now = 2_000L)

        assertEquals(1, result.size)
        assertEquals("persona:MASTER:a", result[0].key)
    }

    @Test
    fun `searchRelevant applies decay to old memories`() = runTest {
        val now = 100L * 86_400_000L
        coEvery { dao.listByPersonas(any(), any()) } returns listOf(
            entity(
                "persona:MASTER:old",
                "旧的高显著记忆",
                salience = 0.9f,
                transactionTime = 1L,
                decay = 1.0f,
            ),
        )

        val result = repo.searchRelevant(listOf("persona-MASTER"), query = "高显著", minSalience = 0.3f, now = now)

        assertTrue("decayed memory should fall below minSalience", result.isEmpty())
    }

    @Test
    fun `storeConversationTurn dedupes identical recent turn`() = runTest {
        coEvery { dao.listByPersona(any(), any()) } returns listOf(
            entity("persona:MASTER:user.message.1", "你好 → 你好呀"),
        )

        val key = repo.storeConversationTurn(
            personaId = "persona-MASTER",
            personaTypeName = "MASTER",
            userInput = "你好",
            assistantOutput = "你好呀",
        )

        assertNull(key)
        coVerify(exactly = 0) { dao.upsert(any()) }
    }

    @Test
    fun `storeConversationTurn boosts fact salience and prunes excess entries`() = runTest {
        val upserted = slot<MemoryItemEntity>()
        coEvery { dao.upsert(capture(upserted)) } returns Unit
        // 第 1 次 listByPersona = 去重检查(空);第 2 次 = 裁剪检查(3 条历史,max=2 → 删 1 条)
        coEvery { dao.listByPersona(any(), any()) } returnsMany listOf(
            emptyList(),
            listOf(
                entity("persona:MASTER:user.message.1", "a → b", transactionTime = 1L),
                entity("persona:MASTER:user.message.2", "c → d", transactionTime = 2L),
                entity("persona:MASTER:user.message.3", "e → f", transactionTime = 3L),
            ),
        )

        val key = repo.storeConversationTurn(
            personaId = "persona-MASTER",
            personaTypeName = "MASTER",
            userInput = "我叫张三",
            assistantOutput = "你好张三",
            maxEntries = 2,
        )

        assertTrue(key != null && key!!.startsWith("persona:MASTER:user.message."))
        assertEquals(0.75f, upserted.captured.salience, 0.001f)
        coVerify(exactly = 1) { dao.deleteByKey("persona-MASTER", "persona:MASTER:user.message.1") }
    }

    @Test
    fun `MemoryScope shares MASTER with WORK and LIFE but isolates PRIVATE`() {
        assertEquals(listOf("persona-MASTER"), MemoryScope.readPersonaIds(PersonaType.MASTER))
        assertEquals(listOf("persona-WORK", "persona-MASTER"), MemoryScope.readPersonaIds(PersonaType.WORK))
        assertEquals(listOf("persona-LIFE", "persona-MASTER"), MemoryScope.readPersonaIds(PersonaType.LIFE))
        assertEquals(listOf("persona-PRIVATE"), MemoryScope.readPersonaIds(PersonaType.PRIVATE))
    }

    @Test
    fun `searchSystem ranks system memories and filters tainted`() = runTest {
        coEvery { dao.listSystem(any()) } returns listOf(
            entity("system:rsi.accepted.1", "RSI 建议已接受: 调整温度", personaId = "system", salience = 0.8f),
            entity("system:tainted", "被投毒", personaId = "system", salience = 0.9f, trustStatus = "TAINTED"),
        )

        val result = repo.searchSystem(query = "RSI", limit = 3, now = 2_000L)

        assertEquals(1, result.size)
        assertEquals("system:rsi.accepted.1", result[0].key)
    }

    @Test
    fun `storeSystem rejects non-system key`() = runTest {
        var failed = false
        try {
            repo.storeSystem("persona:MASTER:x", "v")
        } catch (e: IllegalArgumentException) {
            failed = true
        }
        assertTrue(failed)
    }

    @Test
    fun `clearAll with keepProfile preserves persona profile keys`() = runTest {
        coEvery { dao.deleteAllForPersonaExceptPrefix("persona-MASTER", "persona:MASTER:profile.") } returns 5

        val n = repo.clearAll("persona-MASTER", keepProfile = true)

        assertEquals(5, n)
        coVerify(exactly = 1) { dao.deleteAllForPersonaExceptPrefix("persona-MASTER", "persona:MASTER:profile.") }
        coVerify(exactly = 0) { dao.deleteAllForPersona(any()) }
    }

    @Test
    fun `listForSync excludes PRIVATE and TAINTED memories`() = runTest {
        coEvery { dao.listSyncable("persona-PRIVATE", any()) } returns listOf(
            entity("persona:MASTER:user.city", "上海", personaId = "persona-MASTER"),
            entity("persona:PRIVATE:user.secret", "私密", personaId = "persona-PRIVATE"),
            entity("persona:MASTER:user.bad", "投毒", personaId = "persona-MASTER", trustStatus = "TAINTED"),
        )

        val result = repo.listForSync()

        assertEquals(1, result.size)
        assertEquals("persona:MASTER:user.city", result[0].key)
    }

    @Test
    fun `PersonaProfileStore loads fields from memory repository`() = runTest {
        val mockRepo = mockk<MemoryRepository>(relaxed = false)
        coEvery { mockRepo.retrieve("persona-MASTER", "persona:MASTER:profile.style") } returns MemoryItem(
            key = "persona:MASTER:profile.style",
            value = "简洁专业",
            personaId = "persona-MASTER",
            transactionTime = 1L,
        )
        coEvery { mockRepo.retrieve("persona-MASTER", "persona:MASTER:profile.preferences") } returns null
        coEvery { mockRepo.retrieve("persona-MASTER", "persona:MASTER:profile.boundaries") } returns null

        val profile = PersonaProfileStore(mockRepo).load(PersonaType.MASTER)

        assertEquals("简洁专业", profile.style)
        assertTrue(profile.hasContent())
    }
}
