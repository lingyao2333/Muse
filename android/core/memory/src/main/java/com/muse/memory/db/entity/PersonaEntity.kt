// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PersonaEntity — Room 实体
// 映射 com.muse.protocol.Persona(protocol data class)→SQLite 行

package com.muse.memory.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 人格表
 *
 * 注意:type 存 String(enum name)而非 Int,便于跨版本兼容和人类可读
 */
@Entity(
    tableName = "personas",
    indices = [Index(value = ["type"], unique = false)],
)
data class PersonaEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,

    @ColumnInfo(name = "type")
    val type: String,                // PersonaType.name (MASTER/WORK/LIFE/PRIVATE)

    @ColumnInfo(name = "name")
    val name: String,

    @ColumnInfo(name = "created_at")
    val createdAt: Long,

    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,

    @ColumnInfo(name = "allow_silent_drift", defaultValue = "0")
    val allowSilentDrift: Boolean = false,

    @ColumnInfo(name = "public_key_x25519")
    val publicKeyX25519: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PersonaEntity) return false
        return id == other.id
    }

    override fun hashCode(): Int = id.hashCode()
}
