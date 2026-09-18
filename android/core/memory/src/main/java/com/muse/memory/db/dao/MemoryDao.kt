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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: MemoryItemEntity)

    @Query("UPDATE memory_items SET value = :value, salience = :salience, transaction_time = :timestamp WHERE persona_id = :personaId AND memory_key = :key")
    suspend fun update(personaId: String, key: String, value: String, salience: Float, timestamp: Long): Int

    @Query("DELETE FROM memory_items WHERE persona_id = :personaId AND memory_key = :key")
    suspend fun deleteByKey(personaId: String, key: String): Int

    @Query("DELETE FROM memory_items WHERE persona_id = :personaId")
    suspend fun deleteAllForPersona(personaId: String): Int

    @Query("SELECT COUNT(*) FROM memory_items WHERE persona_id = :personaId")
    suspend fun countByPersona(personaId: String): Int
}
