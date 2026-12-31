// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemoryDao — 记忆表 DAO
// 命名空间约束(`memory_key` 必须以 `persona:` 或 `system:` 开头)
// 由 Repository 层在调用 DAO 前校验,DAO 层不重复校验。

package com.muse.memory.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.muse.memory.db.entity.MemoryItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MemoryDao {

    /**
     * 观察某人的人格作用域下所有记忆条目,按入库时间倒序
     */
    @Query("SELECT * FROM memory_items WHERE persona_id = :personaId ORDER BY transaction_time DESC")
    fun observeByPersona(personaId: String): Flow<List<MemoryItemEntity>>

    /**
     * 观察某前缀下的记忆(如 `persona.MASTER.user.*`)
     */
    @Query("""
        SELECT * FROM memory_items
        WHERE persona_id = :personaId AND memory_key LIKE :keyPrefix || '%'
        ORDER BY salience DESC, transaction_time DESC
        LIMIT :limit
    """)
    fun observeByKeyPrefix(personaId: String, keyPrefix: String, limit: Int = 20): Flow<List<MemoryItemEntity>>

    /**
     * 同步按显著度排序读取(用于对话上下文组装)
     */
    @Query("""
        SELECT * FROM memory_items
        WHERE persona_id = :personaId AND salience >= :minSalience
        ORDER BY salience DESC, transaction_time DESC
        LIMIT :limit
    """)
    suspend fun getTopBySalience(personaId: String, minSalience: Float, limit: Int): List<MemoryItemEntity>

    @Query("SELECT * FROM memory_items WHERE persona_id = :personaId AND memory_key = :key LIMIT 1")
    suspend fun getByKey(personaId: String, key: String): MemoryItemEntity?

    /**
     * 2026-12-23(记忆 4.1):按人格列出最近记忆(用于相关性检索候选 / 对话去重 / 裁剪)
     */
    @Query("SELECT * FROM memory_items WHERE persona_id = :personaId ORDER BY transaction_time DESC LIMIT :limit")
    suspend fun listByPersona(personaId: String, limit: Int): List<MemoryItemEntity>

    /**
     * 2026-12-23(记忆 4.2):跨人格读取候选(主子人格共享 / 子人格隔离由调用方决定 personaIds)
     */
    @Query("SELECT * FROM memory_items WHERE persona_id IN (:personaIds) ORDER BY transaction_time DESC LIMIT :limit")
    suspend fun listByPersonas(personaIds: List<String>, limit: Int): List<MemoryItemEntity>

    /**
     * 2026-12-23(记忆 4.1):system: 命名空间记忆(全局/跨人格)
     */
    @Query("SELECT * FROM memory_items WHERE memory_key LIKE 'system:%' ORDER BY transaction_time DESC LIMIT :limit")
    suspend fun listSystem(limit: Int): List<MemoryItemEntity>

    /**
     * 2026-12-23(记忆 4.2):可同步/可导出的记忆(排除 PRIVATE 与 TAINTED)
     */
    @Query("""
        SELECT * FROM memory_items
        WHERE persona_id != :excludedPersonaId AND trust_status != 'TAINTED'
        ORDER BY transaction_time DESC
        LIMIT :limit
    """)
    suspend fun listSyncable(excludedPersonaId: String, limit: Int): List<MemoryItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: MemoryItemEntity)

    /**
     * 2026-12-24:编辑只更新内容与显著度,不改 transaction_time
     * (保留原入库时间,避免编辑重置 decay 龄期与排序)
     */
    @Query("UPDATE memory_items SET value = :value, salience = :salience WHERE persona_id = :personaId AND memory_key = :key")
    suspend fun update(personaId: String, key: String, value: String, salience: Float): Int

    @Query("DELETE FROM memory_items WHERE persona_id = :personaId AND memory_key = :key")
    suspend fun deleteByKey(personaId: String, key: String): Int

    @Query("DELETE FROM memory_items WHERE persona_id = :personaId")
    suspend fun deleteAllForPersona(personaId: String): Int

    /**
     * 2026-12-24:清空人格记忆但保留指定前缀(人格画像 persona:<TYPE>:profile.)
     */
    @Query("DELETE FROM memory_items WHERE persona_id = :personaId AND memory_key NOT LIKE :keepPrefix || '%'")
    suspend fun deleteAllForPersonaExceptPrefix(personaId: String, keepPrefix: String): Int

    /** 2026-12-24:清空全部本地记忆(设置页「清空全部本地记忆」) */
    @Query("DELETE FROM memory_items")
    suspend fun deleteAll(): Int

    @Query("SELECT COUNT(*) FROM memory_items WHERE persona_id = :personaId")
    suspend fun countByPersona(personaId: String): Int

    /** 记忆 4.1:全库统计(基座 MemoryStats) */
    @Query("SELECT COUNT(*) FROM memory_items")
    suspend fun countAll(): Int

    @Query("SELECT AVG(salience) FROM memory_items")
    suspend fun averageSalience(): Float?
}
