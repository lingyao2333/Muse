// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SessionRepository — 会话仓库

package com.muse.memory.repo

import com.muse.memory.db.dao.SessionDao
import com.muse.memory.db.entity.SessionEntity
import com.muse.protocol.Session
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SessionRepository @Inject constructor(
    private val sessionDao: SessionDao,
) {

    /** 观察某人格下的活跃会话 */
    fun observeByPersona(personaId: String): Flow<List<Session>> =
        sessionDao.observeByPersona(personaId).map { entities -> entities.map { it.toDomain() } }

    suspend fun getById(id: String): Session? = sessionDao.getById(id)?.toDomain()

    /**
     * 创建会话
     */
    suspend fun create(
        personaId: String,
        title: String,
    ): Session {
        val now = System.currentTimeMillis()
        val entity = SessionEntity(
            id = java.util.UUID.randomUUID().toString(),
            personaId = personaId,
            title = title,
            createdAt = now,
            lastMessageAt = now,
            messageCount = 0,
            archived = false,
        )
        sessionDao.upsert(entity)
        return entity.toDomain()
    }

    /**
     * 写入新消息后调用(自增计数 + 更新时间)
     */
    suspend fun incrementMessageCount(sessionId: String) {
        sessionDao.incrementMessageCount(sessionId, System.currentTimeMillis())
    }

    suspend fun archive(id: String) {
        sessionDao.archive(id)
    }

    suspend fun delete(id: String) {
        sessionDao.deleteById(id)
    }

    // ----- Entity ↔ Domain -----

    private fun SessionEntity.toDomain(): Session = Session(
        id = id,
        personaId = personaId,
        title = title,
        createdAt = createdAt,
        lastMessageAt = lastMessageAt,
        messageCount = messageCount,
        archived = archived,
    )
}
