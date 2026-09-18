// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// FieldsJson — analyzedFieldsJson 字段的 JSON 解析工具

package com.muse.feature.contact

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

object FieldsJson {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val mapSerializer: kotlinx.serialization.KSerializer<Map<String, String>> =
        MapSerializer(String.serializer(), String.serializer())

    fun parse(jsonString: String): Map<String, String> {
        if (jsonString.isBlank()) return emptyMap()
        return runCatching { json.decodeFromString(mapSerializer, jsonString) }
            .getOrDefault(emptyMap())
    }

    fun encode(map: Map<String, String>): String =
        json.encodeToString(mapSerializer, map)
}
