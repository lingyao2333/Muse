// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PersonaEngineTest — 人格引擎核心业务规则测试
//
// 验证 SPEC §5 三条核心不变量:
//   1. ensureInitialized 首次启动塞默认 MASTER
//   2. switchTo 必须显式 confirmed(禁止静默漂移)
//   3. switchTo PRIVATE 正常放行(云端档 2026-09-29 退役,禁云为结构性保证)
//
// PersonaEngine 只依赖 PersonaRepository + PersonaKeyStore(M4.5-C),
// 用 mockk 注入 fake 仓库即可,JVM 单测即可覆盖。
// M4.5-C 后 PRIVATE 路径调 Log.i,需要 Robolectric 让 android.util.Log 工作。

package com.muse.persona

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

import com.muse.memory.repo.PersonaRepository
import com.muse.protocol.Persona
import com.muse.protocol.PersonaType
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PersonaEngineTest — 人格引擎核心业务规则测试
 *
 * 验证 SPEC §5 三条核心不变量:
 *   1. ensureInitialized 首次启动塞默认 MASTER
 *   2. switchTo 必须显式 confirmed(禁止静默漂移)
 *   3. switchTo PRIVATE 正常放行(云端档 2026-09-29 退役,禁云为结构性保证)
 *
 * PersonaEngine 只依赖 PersonaRepository,无 Hilt 启动器,
 * 用 mockk 注入 fake 仓库即可,JVM 单测即可覆盖。
 *
 * **重要:本测试只验证 PersonaEngine 的"副作用" (调用 Repository 的次数+参数),
 * 不验证 StateFlow 的内容(因 mockk 无法驱动 StateFlow update)。
 * 状态机集成测试在 Phase F+ Robolectric + Hilt 测试中补。**
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class PersonaEngineTest {

    private val personaRepo = mockk<PersonaRepository>(relaxed = false)
    private val personaKeyStore = mockk<PersonaKeyStore>(relaxed = false)
    private val context: android.content.Context =
        org.robolectric.RuntimeEnvironment.getApplication()
    private val engine = PersonaEngine(personaRepo, personaKeyStore, context)

    @org.junit.Before
    fun resetMocks() {
        io.mockk.clearMocks(personaRepo, personaKeyStore)
        context.getSharedPreferences("muse_active_persona", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    /**
     * 用例 g:ensureInitialized 首次启动塞默认 MASTER(只验副作用:ensureDefaultMaster 被调到)
     */
    @Test
    fun `ensureInitialized creates default Master persona`() = runTest {
        // PersonaEngine 实际调 PersonaRepository.ensureDefaultMaster() (幂等创建 Master),
        // 内部封装了 getByType + upsert;测试只验 ensureDefaultMaster 被调到。
        engine.ensureInitialized()
        coVerify { personaRepo.ensureDefaultMaster() }
    }

    /**
     * 用例 h:switchTo 默认 confirmed=false → IllegalArgumentException "禁止静默漂移"
     */
    @Test
    fun `switchTo rejects silent drift by default`() = runTest {
        val result = engine.switchTo(PersonaType.WORK)  // 不传 confirmed

        assertTrue(result.isFailure)
        val ex = result.exceptionOrNull()
        assertNotNull(ex)
        assertTrue(
            "exception should be IllegalArgumentException: ${ex!!::class.simpleName}",
            ex is IllegalArgumentException,
        )
        assertTrue(
            "error message should mention drift: ${ex.message}",
            ex.message!!.contains("禁止静默漂移"),
        )
    }

    /**
     * 用例 i(2026-09-29 改):PRIVATE 切换正常放行。
     * 原用例 "PRIVATE + cloudEnabled → 拒绝(强制禁云)" 随云端推理档退役删除:
     * 应用内已不存在推理 HTTP 通道,PRIVATE 禁云是结构性事实,
     * 切换到 PRIVATE 走与其它人格完全相同的本地链路,无运行时拒绝分支。
     */
    @Test
    fun `switchTo allows private persona after cloud retirement`() = runTest {
        val master = Persona(
            id = "persona-MASTER",
            type = PersonaType.MASTER,
            name = "Master",
            createdAt = 1L,
            updatedAt = 1L,
            allowSilentDrift = false,
            publicKeyX25519 = null,
        )
        val fakePk = ByteArray(32) { (it + 1).toByte() }  // PRIVATE 人格必须带 X25519 公钥(Persona 不变量)
        val private = master.copy(
            id = "persona-PRIVATE",
            type = PersonaType.PRIVATE,
            publicKeyX25519 = fakePk,
        )
        coEvery { personaRepo.ensureDefaultMaster() } returns true
        coEvery { personaRepo.getByType(PersonaType.MASTER) } returns master
        engine.ensureInitialized()

        coEvery { personaRepo.getByType(PersonaType.PRIVATE) } returns private
        coEvery { personaRepo.upsert(any()) } returns Unit

        val result = engine.switchTo(
            target = PersonaType.PRIVATE,
            confirmed = true,
        )

        assertTrue("switchTo PRIVATE should succeed, got ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(PersonaType.PRIVATE, result.getOrNull()?.type)
        coVerify(exactly = 1) { personaRepo.upsert(any()) }
    }

    /**
     * 用例:createPersona 拒绝创建 MASTER(Master 已通过 ensureInitialized 创建)
     */
    @Test
    fun `createPersona refuses to create MASTER`() = runTest {
        val result = engine.createPersona(type = PersonaType.MASTER, name = null)

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }

    /**
     * 用例:createPersona(WORK) 幂等 — 已存在则不重复创建
     */
    @Test
    fun `createPersona is idempotent when persona already exists`() = runTest {
        val existing = Persona(
            id = "persona-WORK",
            type = PersonaType.WORK,
            name = "Work",
            createdAt = 1000L,
            updatedAt = 1000L,
            allowSilentDrift = false,
            publicKeyX25519 = null,
        )
        coEvery { personaRepo.getByType(PersonaType.WORK) } returns existing

        val result = engine.createPersona(type = PersonaType.WORK, name = null)

        assertTrue(result.isSuccess)
        assertEquals(existing, result.getOrNull())
        coVerify(exactly = 0) { personaRepo.upsert(any()) }
    }

    /**
     * 用例:createPersona(PRIVATE) 自动配真 X25519 keypair(SPEC §5 强制,M4.5-C 起取代 32B 0 占位)
     */
    @Test
    fun `createPersona PRIVATE generates real X25519 keypair`() = runTest {
        val privateSlot = slot<Persona>()
        val fakePk = ByteArray(32) { (it + 1).toByte() }  // 非 0 字节
        val fakeSk = ByteArray(32) { (it + 100).toByte() }
        // first call → null (triggers create path), second call → return persona with pubkey
        val created = Persona(
            id = "persona-PRIVATE",
            type = PersonaType.PRIVATE,
            name = "MyPrivate",
            createdAt = 1L,
            updatedAt = 1L,
            allowSilentDrift = false,
            publicKeyX25519 = fakePk,
        )
        coEvery { personaRepo.getByType(PersonaType.PRIVATE) } returnsMany listOf(null, created)
        coEvery { personaRepo.upsert(capture(privateSlot)) } answers { Unit }
        coEvery { personaKeyStore.getOrCreate(any()) } returns (fakePk to fakeSk)

        val result = engine.createPersona(type = PersonaType.PRIVATE, name = "MyPrivate")
        assertTrue("createPersona should succeed, got ${result.exceptionOrNull()}", result.isSuccess)

        val captured = privateSlot.captured
        assertEquals(PersonaType.PRIVATE, captured.type)
        assertEquals("MyPrivate", captured.name)
        val pubKey = captured.publicKeyX25519
        assertNotNull("PRIVATE must have X25519 publicKey", pubKey)
        assertEquals(32, pubKey!!.size)
        // M4.5-C 关键断言:公钥不再为 32B 0 占位
        assertFalse(
            "M4.5-C: PUBLIC KEY MUST NOT be the 32B-0 placeholder anymore",
            pubKey.all { it == 0.toByte() },
        )
        // 公钥应等于 PersonaKeyStore 返回的值
        assertArrayEquals(fakePk, pubKey)
        // PersonaKeyStore 必须被以正确的 personaId 调用
        coVerify(exactly = 1) { personaKeyStore.getOrCreate("persona-PRIVATE") }
    }

    /**
     * 用例:重启后恢复上次活跃人格(而不是固定回落 MASTER)
     */
    @Test
    fun `ensureInitialized restores last active persona after restart`() = runTest {
        val work = Persona(
            id = "persona-WORK",
            type = PersonaType.WORK,
            name = "Work",
            createdAt = 1L,
            updatedAt = 1L,
            allowSilentDrift = false,
            publicKeyX25519 = null,
        )
        context.getSharedPreferences("muse_active_persona", android.content.Context.MODE_PRIVATE)
            .edit().putString("active_type", PersonaType.WORK.name).commit()
        coEvery { personaRepo.ensureDefaultMaster() } returns false
        coEvery { personaRepo.getByType(PersonaType.WORK) } returns work

        val result = engine.ensureInitialized()

        assertTrue("ensureInitialized should succeed, got ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(PersonaType.WORK, result.getOrNull()?.type)
    }
}

