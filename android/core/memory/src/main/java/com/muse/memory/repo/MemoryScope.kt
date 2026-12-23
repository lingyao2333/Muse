// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemoryScope — 人格记忆作用域规则(记忆 4.2)
//
// 统一 personaId 口径:`persona-<TYPE>`(对齐 Persona.id / FastPathBackend.personaKey)
// 读作用域:
//   - MASTER  → 仅 MASTER
//   - WORK/LIFE → 自己的命名空间 + MASTER 共享记忆基础(投影视图)
//   - PRIVATE → 仅 PRIVATE(私密隔离,不继承 MASTER)
// 写作用域始终是当前人格自己的命名空间。

package com.muse.memory.repo

import com.muse.protocol.PersonaType

object MemoryScope {

    /** 人格作用域 id(与 Persona.id 一致) */
    fun personaId(type: PersonaType): String = "persona-${type.name}"

    /** 读取时允许检索的人格作用域列表 */
    fun readPersonaIds(type: PersonaType): List<String> = when (type) {
        PersonaType.MASTER -> listOf(personaId(PersonaType.MASTER))
        PersonaType.WORK, PersonaType.LIFE -> listOf(personaId(type), personaId(PersonaType.MASTER))
        PersonaType.PRIVATE -> listOf(personaId(PersonaType.PRIVATE))
    }
}
