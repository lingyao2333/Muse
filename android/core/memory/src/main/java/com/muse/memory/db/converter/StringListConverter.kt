// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// StringListConverter — Room TypeConverter
// 处理 MessageEntity.memoryKeys (List<String> ↔ String JSON)

package com.muse.memory.db.converter

import androidx.room.TypeConverter
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

class StringListConverter {

    private val json = Json { ignoreUnknownKeys = true }

    @TypeConverter
    fun fromStringList(value: List<String>?): String? =
        value?.let { json.encodeToString(LIST_SERIALIZER, it) }

    @TypeConverter
    fun toStringList(value: String?): List<String>? =
        value?.let { json.decodeFromString(LIST_SERIALIZER, it) }

    companion object {
        private val LIST_SERIALIZER = ListSerializer(String.serializer())
    }
}
