// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MessageRepository — 消息仓库

package com.muse.memory.repo

import com.muse.memory.db.dao.MessageDao
import com.muse.memory.db.entity.MessageEntity
import com.muse.protocol.ContentType
import com.muse.protocol.Message
import com.muse.protocol.MessageRole
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MessageRepository @Inject constructor(
    private val messageDao: MessageDao,
    private val sessionRepository: SessionRepository,
) {

    /**
     * 追加一条消息
     *
     * 同时自增关联 session 的 message_count 和 last_message_at
     */
    suspend fun append(
        sessionId: String,
        role: MessageRole,
        content: String,
        contentType: ContentType = ContentType.TEXT,
        tokensUsed: Int? = null,
        inferencePath: String? = null,
        source: String? = null,
        memoryKeys: List<String> = emptyList(),
        attachmentUri: String? = null,
    ): Message {
        val entity = MessageEntity(
            id = java.util.UUID.randomUUID().toString(),
            sessionId = sessionId,
            role = role.name,
            content = content,
            contentType = contentType.name,
            createdAt = System.currentTimeMillis(),
            tokensUsed = tokensUsed,
            inferencePath = inferencePath,
            source = source,
            memoryKeys = memoryKeys,
            attachmentUri = attachmentUri,
        )
        messageDao.upsert(entity)
        sessionRepository.incrementMessageCount(sessionId)
        return entity.toDomain()
    }

    /**
     * 观察某会话的所有消息
     */
    fun observeBySession(sessionId: String): Flow<List<Message>> =
        messageDao.observeBySession(sessionId).map { entities -> entities.map { it.toDomain() } }

    /**
     * 同步读取最近 N 条消息(用于上下文组装)
     */
    suspend fun getRecent(sessionId: String, limit: Int): List<Message> =
        messageDao.getRecent(sessionId, limit).map { it.toDomain() }

    suspend fun countBySession(sessionId: String): Int = messageDao.countBySession(sessionId)

    suspend fun delete(messageId: String) {
        messageDao.deleteById(messageId)
    }

    suspend fun deleteBySession(sessionId: String) {
        messageDao.deleteBySession(sessionId)
    }

    // ----- Entity ↔ Domain -----

    private fun MessageEntity.toDomain(): Message = Message(
        id = id,
        sessionId = sessionId,
        role = MessageRole.valueOf(role),
        content = content,
        contentType = ContentType.valueOf(contentType),
        createdAt = createdAt,
        tokensUsed = tokensUsed,
        inferencePath = inferencePath,
        source = source,
        memoryKeys = memoryKeys,
        attachmentUri = attachmentUri,
    )
}
