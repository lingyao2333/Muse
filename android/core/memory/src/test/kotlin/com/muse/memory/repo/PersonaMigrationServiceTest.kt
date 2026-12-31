// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PersonaMigrationServiceTest — 记忆 4.2 人格迁移/合并/擦除 + 隐私边界

package com.muse.memory.repo

import com.muse.memory.crypto.MemoryCrypto
import com.muse.memory.db.dao.MemoryDao
import com.muse.memory.db.entity.MemoryItemEntity
import com.muse.protocol.MemoryItem
import com.muse.protocol.Persona
import com.muse.protocol.PersonaType
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PersonaMigrationServiceTest {

    private val dao = mockk<MemoryDao>(relaxed = true)
    private val crypto = mockk<MemoryCrypto>(relaxed = false)
    private val memoryRepo = MemoryRepository(dao, crypto)
    private val personaRepo = mockk<PersonaRepository>(relaxed = false)
    private lateinit var service: PersonaMigrationService

    @Before
    fun setUp() {
        every { crypto.encryptIfNeeded(any(), any()) } answers { secondArg() }
        every { crypto.decryptIfNeeded(any(), any()) } answers { secondArg() }
        coEvery { personaRepo.getByType(any()) } answers {
            val t = firstArg<PersonaType>()
            Persona(id = "persona-${t.name}", type = t, name = t.name, createdAt = 1, updatedAt = 1)
        }
        coEvery { personaRepo.delete(any()) } returns Unit
        service = PersonaMigrationService(memoryRepo, personaRepo, emptySet())
    }

    private fun entity(
        key: String,
        value: String,
        personaId: String = "persona-MASTER",
        salience: Float = 0.5f,
    ) = MemoryItemEntity(
        personaId = personaId,
        memoryKey = key,
        value = value,
        salience = salience,
        transactionTime = 1L,
    )

    @Test
    fun `copy rewrites persona prefix and skips existing target key`() = runTest {
        coEvery { dao.listByPersonas(listOf("persona-MASTER"), any()) } returns listOf(
            entity("persona:MASTER:user.city", "上海", salience = 0.7f),
            entity("persona:MASTER:profile.style", "简洁"),
        )
        coEvery { dao.listByPersonas(listOf("persona-WORK"), any()) } returns listOf(
            entity("persona:WORK:user.city", "上海", personaId = "persona-WORK"),
        )

        val result = service.copy(PersonaType.MASTER, PersonaType.WORK, confirmed = true).getOrThrow()

        assertEquals(1, result.copied)
        assertEquals(1, result.skipped)
        coVerify(exactly = 1) {
            dao.upsert(match { it.personaId == "persona-WORK" && it.memoryKey == "persona:WORK:profile.style" })
        }
        coVerify(exactly = 1) { dao.upsert(match { it.memoryKey.startsWith("system:") }) }
    }

    @Test
    fun `PRIVATE cannot be exported as migration source`() = runTest {
        val result = service.copy(PersonaType.PRIVATE, PersonaType.MASTER, confirmed = true)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("PRIVATE"))
    }

    @Test
    fun `requires explicit confirmation`() = runTest {
        val result = service.copy(PersonaType.MASTER, PersonaType.LIFE, confirmed = false)
        assertTrue(result.isFailure)
    }

    @Test
    fun `merge overwrites only when source salience is higher`() = runTest {
        coEvery { dao.listByPersonas(listOf("persona-MASTER"), any()) } returns listOf(
            entity("persona:MASTER:user.coffee", "美式", salience = 0.9f),
            entity("persona:MASTER:user.tea", "龙井", salience = 0.3f),
        )
        coEvery { dao.listByPersonas(listOf("persona-LIFE"), any()) } returns listOf(
            entity("persona:LIFE:user.coffee", "拿铁", personaId = "persona-LIFE", salience = 0.5f),
            entity("persona:LIFE:user.tea", "普洱", personaId = "persona-LIFE", salience = 0.8f),
        )

        val result = service.merge(PersonaType.MASTER, PersonaType.LIFE, confirmed = true).getOrThrow()

        assertEquals(1, result.copied)
        assertEquals(1, result.skipped)
        coVerify(exactly = 1) {
            dao.upsert(match { it.memoryKey == "persona:LIFE:user.coffee" && it.value == "美式" })
        }
    }

    @Test
    fun `migrate copies then clears source`() = runTest {
        coEvery { dao.listByPersonas(listOf("persona-WORK"), any()) } returns listOf(
            entity("persona:WORK:user.task", "周报", personaId = "persona-WORK"),
        )
        coEvery { dao.listByPersonas(listOf("persona-LIFE"), any()) } returns emptyList()
        coEvery { dao.deleteAllForPersona("persona-WORK") } returns 1

        val result = service.migrate(PersonaType.WORK, PersonaType.LIFE, confirmed = true).getOrThrow()

        assertEquals(1, result.copied)
        assertEquals(1, result.deleted)
        coVerify(exactly = 1) { dao.deleteAllForPersona("persona-WORK") }
    }

    @Test
    fun `MASTER cannot be migrated or erased`() = runTest {
        assertTrue(service.migrate(PersonaType.MASTER, PersonaType.WORK, confirmed = true).isFailure)
        assertTrue(service.erase(PersonaType.MASTER, confirmed = true).isFailure)
    }

    @Test
    fun `erase clears persona memories row and writes audit`() = runTest {
        coEvery { dao.deleteAllForPersona("persona-LIFE") } returns 3

        val result = service.erase(PersonaType.LIFE, confirmed = true).getOrThrow()

        assertEquals(3, result.deleted)
        coVerify(exactly = 1) { personaRepo.delete("persona-LIFE") }
        coVerify(exactly = 1) { dao.upsert(match { it.memoryKey.startsWith("system:audit:persona.migration.") }) }
    }

    @Test
    fun `erase invokes persona key deleters`() = runTest {
        var deletedPersonaId: String? = null
        val svc = PersonaMigrationService(
            memoryRepo,
            personaRepo,
            setOf(PersonaKeyDeleter { id -> deletedPersonaId = id }),
        )
        coEvery { dao.deleteAllForPersona("persona-PRIVATE") } returns 2

        svc.erase(PersonaType.PRIVATE, confirmed = true).getOrThrow()

        assertEquals("persona-PRIVATE", deletedPersonaId)
    }
}
