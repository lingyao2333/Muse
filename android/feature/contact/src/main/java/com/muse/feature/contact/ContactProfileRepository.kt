// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ContactProfileRepository — 好友档案仓库
//
// 隐私:纯本地,不调 MuseCloud,不调鸿元基座,不上任何云
// 删除:用户一键删除档案 + 缩略图 + imageHash,不可恢复

package com.muse.feature.contact

import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ContactProfileRepository @Inject constructor(
    private val dao: ContactProfileDao,
) {
    fun observeAll(): Flow<List<ContactProfileEntity>> = dao.observeAll()
    fun observeCount(): Flow<Int> = dao.observeCount()
    fun observeById(id: String): Flow<ContactProfileEntity?> = dao.observeById(id)
    suspend fun getById(id: String): ContactProfileEntity? = dao.getById(id)

    suspend fun save(profile: ContactProfileEntity) = dao.upsert(profile)
    suspend fun update(profile: ContactProfileEntity) = dao.update(profile)
    suspend fun deleteById(id: String) = dao.deleteById(id)
    suspend fun deleteAll() = dao.deleteAll()
}
