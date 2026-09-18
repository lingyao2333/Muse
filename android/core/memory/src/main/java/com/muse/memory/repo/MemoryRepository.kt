// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemoryRepository — 记忆仓库
// 职责:Entity ↔ protocol data class 转换 + 命名空间校验 + 显著度默认值 + 加密层(I 步)
//
// I 步(2026-09-10): 注入 MemoryCrypto,store/edit 走加密,retrieve 走解密
// DAO 层仍然看到密文(透明加密) — 数据库文件级加密留给 Room SQLCipher(M3 already)

package com.muse.memory.repo

import com.muse.memory.crypto.MemoryCrypto
import com.muse.memory.db.dao.MemoryDao
import com.muse.memory.db.entity.MemoryItemEntity
import com.muse.protocol.MemoryItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MemoryRepository @Inject constructor(
    private val memoryDao: MemoryDao,
    /** I 步(2026-09-10): 透明加密层 */
    private val crypto: MemoryCrypto,
) {

    /**
     * 存一条记忆(走加密)
     *
     * GAP-7 扩展(2026-09-11):加 4 个可选参数对齐鸿元 MemoryEntry schema。
     * 现有调用方无需改动(参数有默认值)。
     *
     * @param entryUuid 鸿元 entry UUID(可选;Muse Room PK 仍是 Long)
     * @param decay 衰减率 0-1(默认 0=永不衰减)
     * @param trustStatus 反投毒状态(unverified / trusted / tainted)
     * @param riskScore 鸿元 guard 评分 0-1(可选)
     */
    suspend fun store(
        personaId: String,
        key: String,
        value: String,
        salience: Float = 0.5f,
        validTime: Long? = null,
        provenance: String? = null,
        entryUuid: String? = null,
        decay: Float = 0.0f,
        trustStatus: String = "UNVERIFIED",
        riskScore: Float? = null,
        linksJson: String? = null,
        entitiesJson: String? = null,
        reviewedBy: String? = null,
        reviewNotes: String? = null,
    ) {
        validateKey(key)
        require(salience in 0.0f..1.0f) { "salience must be in [0, 1], got $salience" }
        require(decay in 0.0f..1.0f) { "decay must be in [0, 1], got $decay" }
        require(trustStatus in VALID_TRUST_STATUS) {
            "trustStatus must be one of $VALID_TRUST_STATUS, got $trustStatus"
        }

        // **I 步**:加密层 — 透明包装,DAO 看到密文
        val stored = crypto.encryptIfNeeded(key, value)

        memoryDao.upsert(
            MemoryItemEntity(
                personaId = personaId,
                memoryKey = key,
                value = stored,
                salience = salience,
                validTime = validTime,
                transactionTime = System.currentTimeMillis(),
                provenance = provenance,
                entryUuid = entryUuid,
                decay = decay,
                trustStatus = trustStatus,
                riskScore = riskScore,
                linksJson = linksJson,
                entitiesJson = entitiesJson,
                reviewedBy = reviewedBy,
                reviewNotes = reviewNotes,
            )
        )
    }

    /**
     * 读取一条记忆(走解密)
     */
    suspend fun retrieve(personaId: String, key: String): MemoryItem? =
        memoryDao.getByKey(personaId, key)?.toDomain()

    /**
     * 编辑一条记忆(走加密)
     */
    suspend fun edit(personaId: String, key: String, newValue: String, newSalience: Float = 0.5f): Boolean {
        validateKey(key)
        require(newSalience in 0.0f..1.0f) { "salience must be in [0, 1]" }

        // **I 步**:加密层
        val stored = crypto.encryptIfNeeded(key, newValue)

        return memoryDao.update(
            personaId = personaId,
            key = key,
            value = stored,
            salience = newSalience,
            timestamp = System.currentTimeMillis(),
        ) > 0
    }

    /**
     * 删除一条记忆
     */
    suspend fun delete(personaId: String, key: String): Boolean {
        validateKey(key)
        return memoryDao.deleteByKey(personaId, key) > 0
    }

    /**
     * 观察某前缀下的记忆(用于对话上下文组装)— 解密
     */
    fun observeByPrefix(personaId: String, keyPrefix: String, limit: Int = 20): Flow<List<MemoryItem>> =
        memoryDao.observeByKeyPrefix(personaId, keyPrefix, limit).map { list -> list.map { it.toDomain() } }

    /**
     * 观察某人所有记忆 — 解密
     */
    fun observeByPersona(personaId: String): Flow<List<MemoryItem>> =
        memoryDao.observeByPersona(personaId).map { list -> list.map { it.toDomain() } }

    /**
     * 显著度 top-N(用于 M2 对话上下文注入)— 解密
     */
    suspend fun getTopBySalience(personaId: String, minSalience: Float, limit: Int): List<MemoryItem> =
        memoryDao.getTopBySalience(personaId, minSalience, limit).map { it.toDomain() }

    /**
     * 计数(用于 UI 调试)
     */
    suspend fun count(personaId: String): Int = memoryDao.countByPersona(personaId)

    /**
     * 清空某人所有记忆(调试 / 重置)
     */
    suspend fun clearAll(personaId: String): Int = memoryDao.deleteAllForPersona(personaId)

    // ----- 校验 -----

    companion object {
        /** GAP-7:trustStatus 合法值(对齐鸿元 v1.1 JSON Schema) */
        private val VALID_TRUST_STATUS = setOf("UNVERIFIED", "TRUSTED", "TAINTED")
    }

    private fun validateKey(key: String) {
        require(key.startsWith("persona:") || key.startsWith("system:")) {
            "记忆 key 必须以 'persona:' 或 'system:' 开头,实际: $key"
        }
    }

    // ----- Entity ↔ Domain -----

    private fun MemoryItemEntity.toDomain(): MemoryItem = MemoryItem(
        key = memoryKey,
        // **I 步**:解密
        value = crypto.decryptIfNeeded(memoryKey, value),
        personaId = personaId,
        salience = salience,
        validTime = validTime,
        transactionTime = transactionTime,
        embedding = embedding,
        provenance = provenance,
        // ===== GAP-7:鸿元 8 字段透出 =====
        entryUuid = entryUuid,
        decay = decay,
        trustStatus = trustStatus,
        riskScore = riskScore,
        linksJson = linksJson,
        entitiesJson = entitiesJson,
        reviewedBy = reviewedBy,
        reviewNotes = reviewNotes,
    )
}
