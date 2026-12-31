// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PersonaRepositoryTest — M4.5-C 迁移测试
//
// 覆盖:
//   1. ensureDefaultMaster 首次启动创建 MASTER
//   2. migrateAllZeroPublicKeys 清掉 M2-C 留下的 32B 0 占位
//   3. 真正的 X25519 公钥不被迁移清掉
//   4. WORK/LIFE 没有公钥,不影响

package com.muse.memory.repo

import com.muse.memory.db.dao.PersonaDao
import com.muse.memory.db.entity.PersonaEntity
import com.muse.protocol.PersonaType
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class PersonaRepositoryTest {

    private val dao = mockk<PersonaDao>(relaxed = true)
    private val repo = PersonaRepository(dao)

    @Test
    fun `ensureDefaultMaster creates Master on first launch`() = runTest {
        coEvery { dao.count() } returns 0
        val upsertSlot = slot<PersonaEntity>()
        coEvery { dao.upsert(capture(upsertSlot)) } returns Unit

        val created = repo.ensureDefaultMaster()

        assertEquals(true, created)
        val master = upsertSlot.captured
        assertEquals("persona-MASTER", master.id)
        assertEquals(PersonaType.MASTER.name, master.type)
        assertEquals("Master", master.name)
        assertNull(master.publicKeyX25519)
    }

    @Test
    fun `ensureDefaultMaster is idempotent and triggers migration`() = runTest {
        coEvery { dao.count() } returns 1  // MASTER 已存在
        coEvery { dao.getAllOnce() } returns emptyList()  // 没有占位需迁移

        val created = repo.ensureDefaultMaster()

        assertEquals(false, created)
        coVerify { dao.getAllOnce() }  // migration 触发
    }

    /**
     * M4.5-C 迁移核心用例(2026-12-24 修复):
     *   - 旧 32B 0 占位 → 删除非法行(由 createPersona 重建真 keypair)
     *   - 真 X25519 公钥 → 保留
     *   - WORK/LIFE(无公钥) → 保留
     */
    @Test
    fun `migrateAllZeroPublicKeys removes placeholder row but keeps real keys`() = runTest {
        val placeholder = PersonaEntity(
            id = "persona-PRIVATE",
            type = PersonaType.PRIVATE.name,
            name = "Private",
            createdAt = 1000L,
            updatedAt = 1000L,
            allowSilentDrift = false,
            publicKeyX25519 = ByteArray(32),  // M2-C 占位:32B 0
        )
        val realKey = PersonaEntity(
            id = "persona-PRIVATE-2",
            type = PersonaType.PRIVATE.name,
            name = "Private2",
            createdAt = 2000L,
            updatedAt = 2000L,
            allowSilentDrift = false,
            publicKeyX25519 = ByteArray(32) { (it + 1).toByte() },  // 真 key
        )
        val workNoKey = PersonaEntity(
            id = "persona-WORK",
            type = PersonaType.WORK.name,
            name = "Work",
            createdAt = 3000L,
            updatedAt = 3000L,
            allowSilentDrift = false,
            publicKeyX25519 = null,
        )
        coEvery { dao.getAllOnce() } returns listOf(placeholder, realKey, workNoKey)

        repo.migrateAllZeroPublicKeys()

        // 只有非法 placeholder 被删除,不写非法 null 公钥行
        coVerify(exactly = 1) { dao.deleteById("persona-PRIVATE") }
        coVerify(exactly = 0) { dao.upsert(any()) }
    }

    @Test
    fun `migrateAllZeroPublicKeys is no-op when no placeholders`() = runTest {
        coEvery { dao.getAllOnce() } returns listOf(
            PersonaEntity(
                id = "p1",
                type = PersonaType.PRIVATE.name,
                name = "p1",
                createdAt = 0L,
                updatedAt = 0L,
                publicKeyX25519 = ByteArray(32) { (it + 1).toByte() },
            ),
        )

        repo.migrateAllZeroPublicKeys()

        coVerify(exactly = 0) { dao.upsert(any()) }
    }
}
