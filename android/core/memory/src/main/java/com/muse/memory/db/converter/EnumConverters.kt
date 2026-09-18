// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// EnumConverters — Room TypeConverter
// 处理 PersonaEntity.type / MessageEntity.role / MessageEntity.contentType
//
// 关键:每个 TypeConverter 必须有不同的输入/输出类型,Room 才能识别方向。
// 这里三个 enum 都用 String 作为存储(便于 SQLite 调试),enum ↔ String 双向转换。
//
// 注意:ByteArray 已经由 Room 内置支持,无需手写 converter。

package com.muse.memory.db.converter

import androidx.room.TypeConverter
import com.muse.protocol.ContentType
import com.muse.protocol.MessageRole
import com.muse.protocol.PersonaType

class EnumConverters {

    // --- PersonaType ---

    @TypeConverter
    fun personaTypeToString(type: PersonaType?): String? = type?.name

    @TypeConverter
    fun stringToPersonaType(value: String?): PersonaType? = value?.let { PersonaType.valueOf(it) }

    // --- MessageRole ---

    @TypeConverter
    fun messageRoleToString(role: MessageRole?): String? = role?.name

    @TypeConverter
    fun stringToMessageRole(value: String?): MessageRole? = value?.let { MessageRole.valueOf(it) }

    // --- ContentType ---

    @TypeConverter
    fun contentTypeToString(type: ContentType?): String? = type?.name

    @TypeConverter
    fun stringToContentType(value: String?): ContentType? = value?.let { ContentType.valueOf(it) }
}
