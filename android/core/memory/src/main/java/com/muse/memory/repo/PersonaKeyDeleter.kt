// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PersonaKeyDeleter — 人格私钥清理扩展点(记忆 4.2)
//
// core:memory 不依赖 core:persona,通过 Hilt 多绑定由 core:persona 提供实现,
// 人格擦除/迁移时同步清理 PersonaKeyStore 中的私钥文件。

package com.muse.memory.repo

fun interface PersonaKeyDeleter {
    suspend fun delete(personaId: String)
}
