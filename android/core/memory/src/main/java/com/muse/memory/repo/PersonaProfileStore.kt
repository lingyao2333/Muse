// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PersonaProfileStore — 人格画像/记忆载体(记忆 4.2)
//
// 之前 Persona 只有 id/type/name,没有 traits/偏好/风格/边界。
// 现在用 memory_items 加密存储 `persona:<TYPE>:profile.*` 三条画像,
// 并在 prompt「角色」段注入,经用户确认保存(无静默漂移)。

package com.muse.memory.repo

import com.muse.protocol.PersonaType
import javax.inject.Inject
import javax.inject.Singleton

data class PersonaProfile(
    val style: String = "",
    val preferences: String = "",
    val boundaries: String = "",
) {
    fun hasContent(): Boolean =
        style.isNotBlank() || preferences.isNotBlank() || boundaries.isNotBlank()
}

@Singleton
class PersonaProfileStore @Inject constructor(
    private val memoryRepository: MemoryRepository,
) {
    suspend fun load(type: PersonaType): PersonaProfile {
        val personaId = MemoryScope.personaId(type)
        return PersonaProfile(
            style = memoryRepository.retrieve(personaId, key(type, "style"))?.value.orEmpty(),
            preferences = memoryRepository.retrieve(personaId, key(type, "preferences"))?.value.orEmpty(),
            boundaries = memoryRepository.retrieve(personaId, key(type, "boundaries"))?.value.orEmpty(),
        )
    }

    suspend fun save(type: PersonaType, profile: PersonaProfile) {
        val personaId = MemoryScope.personaId(type)
        upsertField(personaId, key(type, "style"), profile.style)
        upsertField(personaId, key(type, "preferences"), profile.preferences)
        upsertField(personaId, key(type, "boundaries"), profile.boundaries)
    }

    private suspend fun upsertField(personaId: String, key: String, value: String) {
        val existing = memoryRepository.retrieve(personaId, key)
        when {
            value.isBlank() && existing != null -> memoryRepository.delete(personaId, key)
            existing == null && value.isNotBlank() -> memoryRepository.store(
                personaId = personaId,
                key = key,
                value = value,
                salience = 0.9f,
                provenance = "persona_profile",
            )
            existing != null && value.isNotBlank() && existing.value != value ->
                memoryRepository.edit(personaId, key, value, newSalience = 0.9f)
        }
    }

    private fun key(type: PersonaType, field: String): String =
        "persona:${type.name}:profile.$field"
}
