// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PersonaRepository — 人格仓库
// 职责:Entity ↔ protocol data class 转换 + 默认人格初始化

package com.muse.memory.repo

import android.util.Log
import com.muse.memory.db.dao.PersonaDao
import com.muse.memory.db.entity.PersonaEntity
import com.muse.protocol.Persona
import com.muse.protocol.PersonaType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PersonaRepository @Inject constructor(
    private val personaDao: PersonaDao,
) {

    private companion object {
        private const val TAG = "PersonaRepository"
    }

    /** 观察所有人格 */
    fun observeAll(): Flow<List<Persona>> =
        personaDao.observeAll().map { entities -> entities.map { it.toDomain() } }

    /** 按 ID 读取(挂起函数) */
    suspend fun getById(id: String): Persona? = personaDao.getById(id)?.toDomain()

    /** 按类型读取(挂起函数) */
    suspend fun getByType(type: PersonaType): Persona? = personaDao.getByType(type.name)?.toDomain()

    /** 保存或更新 */
    suspend fun upsert(persona: Persona) {
        personaDao.upsert(persona.toEntity())
    }

    /** 删除 */
    suspend fun delete(id: String) {
        personaDao.deleteById(id)
    }

    /**
     * 首次启动时塞默认 MASTER 人格
     *
     * 幂等:已存在则跳过。返回 true 表示本次初始化(创建了 MASTER)。
     *
     * M4.5-C 顺便触发 PRIVATE 占位公钥迁移:旧 M2-C 实现的 32B 0 占位被替换为
     * 真正的占位空值(null),由 PersonaEngine.createPersona 重新生成 keypair。
     * 注:实际私钥恢复需要 PersonaKeyStore.getOrCreate + re-encrypt,M4.5-C
     * 暂不实装 PRIVATE 数据 envelope(那是 M5 范围),这里只清掉占位 pubkey 让
     * Protocol 的 init check 不再误通过。
     */
    suspend fun ensureDefaultMaster(): Boolean {
        if (personaDao.count() > 0) {
            // M4.5-C migration:清掉旧 32B 0 占位公钥(M2-C 留下的无效值)
            // 新逻辑下 createPersona 会重新生成
            migrateAllZeroPublicKeys()
            return false
        }

        val now = System.currentTimeMillis()
        val master = PersonaEntity(
            id = "persona-MASTER",
            type = PersonaType.MASTER.name,
            name = "Master",
            createdAt = now,
            updatedAt = now,
            allowSilentDrift = false,
            publicKeyX25519 = null,
        )
        personaDao.upsert(master)
        return true
    }

    /**
     * M4.5-C 一次性迁移:扫所有 PRIVATE persona,清理旧 M2-C 留下的 32B 0 占位公钥。
     *
     * 2026-12-24 修复:此前置 null 会让 Persona.init(PRIVATE 公钥非空)在读取时直接抛异常;
     * 现改为删除该非法行,由 PersonaEngine.createPersona(PRIVATE) 按需重建真 keypair
     * (persona_id 固定为 persona-PRIVATE,已有记忆不受影响)。
     *
     * 幂等:每次启动都跑,但只对仍为 32B 0 的行生效。
     */
    suspend fun migrateAllZeroPublicKeys() {
        val all = personaDao.getAllOnce()
        for (e in all) {
            if (e.publicKeyX25519 != null && e.publicKeyX25519.size == 32 && e.publicKeyX25519.all { it == 0.toByte() }) {
                Log.w(TAG, "M4.5-C migration: removing invalid 32B-0 placeholder persona ${e.id}")
                personaDao.deleteById(e.id)
            }
        }
    }

    // ----- Entity ↔ Domain 转换 -----

    private fun PersonaEntity.toDomain(): Persona = Persona(
        id = id,
        type = PersonaType.valueOf(type),
        name = name,
        createdAt = createdAt,
        updatedAt = updatedAt,
        allowSilentDrift = allowSilentDrift,
        publicKeyX25519 = publicKeyX25519,
    )

    private fun Persona.toEntity(): PersonaEntity = PersonaEntity(
        id = id,
        type = type.name,
        name = name,
        createdAt = createdAt,
        updatedAt = updatedAt,
        allowSilentDrift = allowSilentDrift,
        publicKeyX25519 = publicKeyX25519,
    )
}
