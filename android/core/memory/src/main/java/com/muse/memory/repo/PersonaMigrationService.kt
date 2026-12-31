// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PersonaMigrationService — 人格迁移(记忆 4.2 / persona-protocol §5)
//
// 支持:
//   - COPY   :源人格记忆复制到目标人格(目标已有同 key 则跳过)
//   - MERGE  :复制 + 目标同 key 且源显著度更高时覆盖
//   - MIGRATE:复制后清空源人格(移动)
//   - ERASE  :清空指定人格全部记忆(含画像)
//
// 隐私边界(硬规则):
//   - PRIVATE 作为源一律拒绝(PRIVATE 记忆不出私密命名空间)
//   - MASTER 不可迁移/擦除(主人格唯一,不可删除)
//   - 每次操作写 system: 审计记忆
// 详细设计见 docs/rfc/persona-migration.md

package com.muse.memory.repo

import com.muse.protocol.PersonaType
import javax.inject.Inject
import javax.inject.Singleton

data class PersonaMigrationResult(
    val copied: Int = 0,
    val skipped: Int = 0,
    val deleted: Int = 0,
)

@Singleton
class PersonaMigrationService @Inject constructor(
    private val memoryRepository: MemoryRepository,
    private val personaRepository: PersonaRepository,
    /** 记忆 4.2:人格私钥清理扩展(由 core:persona 通过 Hilt 多绑定提供) */
    private val keyDeleters: Set<@JvmSuppressWildcards PersonaKeyDeleter>,
) {

    enum class Mode { COPY, MERGE, MIGRATE }

    suspend fun copy(source: PersonaType, target: PersonaType, confirmed: Boolean): Result<PersonaMigrationResult> =
        run(source, target, Mode.COPY, confirmed)

    suspend fun merge(source: PersonaType, target: PersonaType, confirmed: Boolean): Result<PersonaMigrationResult> =
        run(source, target, Mode.MERGE, confirmed)

    suspend fun migrate(source: PersonaType, target: PersonaType, confirmed: Boolean): Result<PersonaMigrationResult> =
        run(source, target, Mode.MIGRATE, confirmed)

    suspend fun erase(type: PersonaType, confirmed: Boolean): Result<PersonaMigrationResult> = runCatching {
        require(confirmed) { "人格擦除必须用户确认(confirmed=true)" }
        require(type != PersonaType.MASTER) { "MASTER 人格不可擦除" }
        val personaId = MemoryScope.personaId(type)
        val deleted = memoryRepository.clearAll(personaId)
        // 2026-12-24:同步删除 Persona 行与私钥文件,避免残留可恢复密钥
        personaRepository.delete(personaId)
        keyDeleters.forEach { deleter ->
            runCatching { deleter.delete(personaId) }
        }
        audit("erase", "${type.name} deleted=$deleted")
        PersonaMigrationResult(deleted = deleted)
    }

    private suspend fun run(
        source: PersonaType,
        target: PersonaType,
        mode: Mode,
        confirmed: Boolean,
    ): Result<PersonaMigrationResult> = runCatching {
        require(confirmed) { "人格迁移必须用户确认(confirmed=true)" }
        require(source != target) { "源人格与目标人格不能相同" }
        require(source != PersonaType.PRIVATE) { "PRIVATE 人格记忆不可导出/迁移到其他人格" }
        require(!(mode == Mode.MIGRATE && source == PersonaType.MASTER)) {
            "MASTER 人格不可迁移(不可清空主人格记忆)"
        }
        personaRepository.getByType(target) ?: error("目标人格 ${target.name} 不存在,请先创建")

        val sourcePersonaId = MemoryScope.personaId(source)
        val targetPersonaId = MemoryScope.personaId(target)
        val sourceItems = memoryRepository.listByPersonas(listOf(sourcePersonaId), 1000)
        val targetItems = memoryRepository.listByPersonas(listOf(targetPersonaId), 1000)
            .associateBy { it.key }

        var copied = 0
        var skipped = 0
        for (item in sourceItems) {
            if (item.key.startsWith("system:")) continue
            val newKey = rewriteKey(item.key, source, target)
            val existing = targetItems[newKey]
            if (existing != null) {
                val shouldOverwrite = mode == Mode.MERGE && item.salience > existing.salience
                if (!shouldOverwrite) {
                    skipped++
                    continue
                }
            }
            memoryRepository.store(
                personaId = targetPersonaId,
                key = newKey,
                value = item.value,
                salience = item.salience,
                validTime = item.validTime,
                provenance = "persona_migration:${mode.name.lowercase()}:${source.name}",
                entryUuid = item.entryUuid,
                decay = item.decay,
                trustStatus = item.trustStatus,
                riskScore = item.riskScore,
                linksJson = item.linksJson,
                entitiesJson = item.entitiesJson,
                reviewedBy = item.reviewedBy,
                reviewNotes = item.reviewNotes,
            )
            copied++
        }

        var deleted = 0
        if (mode == Mode.MIGRATE) {
            deleted = memoryRepository.clearAll(sourcePersonaId)
        }
        audit(
            mode.name.lowercase(),
            "${source.name}->${target.name} copied=$copied skipped=$skipped deleted=$deleted",
        )
        PersonaMigrationResult(copied = copied, skipped = skipped, deleted = deleted)
    }

    private fun rewriteKey(key: String, source: PersonaType, target: PersonaType): String {
        val prefix = "persona:${source.name}:"
        return if (key.startsWith(prefix)) {
            "persona:${target.name}:" + key.removePrefix(prefix)
        } else {
            key
        }
    }

    private suspend fun audit(op: String, detail: String) {
        runCatching {
            // 2026-12-24:毫秒级同刻多次操作会覆盖,追加 nanoTime 保证审计唯一
            memoryRepository.storeSystem(
                key = "system:audit:persona.migration.${System.currentTimeMillis()}_${System.nanoTime()}",
                value = "人格操作[$op]: $detail",
                salience = 0.6f,
                provenance = "persona_migration",
            )
        }
    }
}
