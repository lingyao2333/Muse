// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseMemoryBackend — implements HongyuanMemoryBackend over Room + SQLCipher
//
// 背景:
//   Muse 端把现有 MemoryRepository(Room + SQLCipher + MemoryCrypto 透明加密)
//   包装成 v1.1 HongyuanMemoryBackend interface,让 UI / 同步层可调"目标态"
//   entry 级记忆 API,无需等鸿元 v45.3+ C-ABI 落地。
//
// 短期 vs 长期:
//   - 短期(本 PR):用 Room 9 字段(importance / validTime / 命名空间等)存鸿元 25 字段
//   - 长期(鸿元 v45.3+ GAP-2/3/4):删 Room,只调 HongyuanSDK_MemoryStoreEntry
//
// 字段映射(对齐 docs/Hongyuan-CABI-gaps.md §缺口 7 字段语义表):
//   MemoryEntry.id           → 不存(由 DAO autoGenerate id;或 key)
//   MemoryEntry.namespace    →  MemoryItem.key("persona:MASTER:user.profile")
//   MemoryEntry.content      →  MemoryItem.value(经 MemoryCrypto 透明加密)
//   MemoryEntry.importance   →  MemoryItem.salience
//   MemoryEntry.validTimeMs  →  MemoryItem.validTime
//   MemoryEntry.transactionTimeMs → MemoryItem.transactionTime
//   MemoryEntry.provenanceJson → MemoryItem.provenance
//   MemoryEntry.embedding    →  MemoryItem.embedding
//   其他 16 鸿元字段(trust_status/risk_score/links/entities 等):
//     鸿元 v45.3+ 后才能填;短期留默认

package com.muse.memory.hongyuan

import com.muse.memory.repo.MemoryRepository
import com.muse.protocol.hongyuan.DeleteResult
import com.muse.protocol.hongyuan.EvolveResult
import com.muse.protocol.hongyuan.HongyuanMemoryBackend
import com.muse.protocol.hongyuan.MemoryEntry
import com.muse.protocol.hongyuan.MemoryQuery
import com.muse.protocol.hongyuan.MemoryStats
import com.muse.protocol.hongyuan.StoreResult
import com.muse.protocol.hongyuan.TrustStatus
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Muse 端 HongyuanMemoryBackend 实现:走 MemoryRepository(Room + SQLCipher + MemoryCrypto)
 *
 * @param memoryRepository Muse 端记忆仓库(已有 MemoryCrypto 透明加密)
 */
@Singleton
class MuseMemoryBackend @Inject constructor(
    private val memoryRepository: MemoryRepository,
) : HongyuanMemoryBackend {

override suspend fun storeEntry(entry: MemoryEntry): StoreResult {
        // GAP-7 字段映射:MemoryEntry(25 字段) → MemoryItem(17 字段,扩后)
        val personaId = parsePersonaId(entry.namespace)
        val value = entry.content
        val salience = entry.importance.coerceIn(0f, 1f)
        val validTime = entry.validTimeMs.takeIf { it > 0L }
        val provenance = entry.provenanceJson

        // 鸿元 8 独有字段:links / entities 用 JSON 序列化(因 Room 不支持 List 直接存)
        val linksJson = if (entry.links.isEmpty()) null else {
            Json.encodeToString(ListSerializer(String.serializer()), entry.links)
        }
        val entitiesJson = if (entry.entities.isEmpty()) null else {
            Json.encodeToString(
                ListSerializer(com.muse.protocol.hongyuan.Entity.serializer()),
                entry.entities,
            )
        }

        return try {
            memoryRepository.store(
                personaId = personaId,
                key = entry.namespace,
                value = value,
                salience = salience,
                validTime = validTime,
                provenance = provenance,
                // GAP-7 新字段
                entryUuid = entry.id.takeIf { it.isNotBlank() },
                decay = entry.decay,
                trustStatus = entry.trustStatus.name,
                riskScore = entry.riskScore,
                linksJson = linksJson,
                entitiesJson = entitiesJson,
                reviewedBy = entry.reviewedBy,
                // reviewNotes 通过 MemoryRepository 暂未暴露;留 TODO:扩展 store() 加这个参数
            )
            StoreResult.ok(entry.id)
        } catch (e: IllegalArgumentException) {
            // namespace 非法 / salience / decay / trustStatus 越界
            StoreResult.fail(
                StoreResult.ERR_NAMESPACE_INVALID,
                e.message ?: "store failed",
            )
        } catch (e: Exception) {
            StoreResult.fail(
                StoreResult.ERR_PERSIST_FAILED,
                e.message?.take(100) ?: "persist failed",
            )
        }
    }

    override suspend fun retrieveByQuery(query: MemoryQuery): List<MemoryEntry> {
        // Muse 现有实现:getTopBySalience 不支持向量/图/BM25 融合,只按 salience 排序
        // 短期 fix:按 namespace 前缀过滤 + salience 排序
        val personaId = parsePersonaId(query.namespaceFilter ?: "persona:MASTER:")
        val minSalience = query.minScore.coerceIn(0f, 1f)
        val limit = query.topK.coerceAtLeast(1)

        val items = memoryRepository.getTopBySalience(
            personaId = personaId,
            minSalience = minSalience,
            limit = limit,
        )

        return items.mapNotNull { item -> try {
            itemToEntry(item)
        } catch (e: Exception) {
            null  // 单条转换失败不阻塞整批
        } }.take(query.topK)
    }

    override suspend fun getById(entryId: String): MemoryEntry? {
        // 鸿元用 UUID,Muse 端目前 key 是字符串("persona:...")。这里把 entryId
        // 当作 key 来查;若未来 Muse 加 UUID 字段,这里需调整为双查
        val personaId = parsePersonaId(entryId)
        val item = memoryRepository.retrieve(personaId, entryId) ?: return null
        return itemToEntry(item)
    }

    override suspend fun evolve(entryId: String, updates: Map<String, Any>): EvolveResult {
        // GAP-4 evolve:鸿元 v45.3+ 才有,短期 Muse 端用 edit + 重 store 模拟
        // 注意:MemoryItem 字段有限,只能演 importance / validTime
        val personaId = parsePersonaId(entryId)
        val current = memoryRepository.retrieve(personaId, entryId)
            ?: return EvolveResult.fail(-1, "entry not found: $entryId")

        val newImportance = (updates["importance"] as? Number)?.toFloat() ?: current.salience
        val newContent = (updates["content"] as? String) ?: current.value

        val ok = memoryRepository.edit(
            personaId = personaId,
            key = entryId,
            newValue = newContent,
            newSalience = newImportance.coerceIn(0f, 1f),
        )

        if (!ok) return EvolveResult.fail(-2, "edit failed")

        val updated = memoryRepository.retrieve(personaId, entryId)
            ?: return EvolveResult.fail(-3, "post-edit read failed")

        return EvolveResult.ok(itemToEntry(updated))
    }

    override suspend fun delete(entryId: String): DeleteResult {
        val personaId = parsePersonaId(entryId)
        val ok = memoryRepository.delete(personaId, entryId)
        return if (ok) DeleteResult.ok(1)
        else DeleteResult.fail(-1, "delete failed or not found")
    }

    override suspend fun getStats(): MemoryStats {
        // GAP-? 鸿元 v45.3+ 暂无 stats C-ABI;短期 Muse 端返回极简统计
        // 长期:加 MemoryDao.countAll() + namespaceDistribution
        return MemoryStats(
            totalEntries = 0,  // TODO: 走 memoryDao.countAll()
        )
    }

    // ============================================================
    // 字段映射工具
    // ============================================================

    /**
     * namespace → personaId
     *
     * namespace 格式:`persona:{MASTER|WORK|LIFE|PRIVATE}:...`
     * 第一段是 tier,第二段是人格类型,后续是 scope
     * 例:`persona:MASTER:user.profile` → personaId = "persona-MASTER"
     * 例:`persona:WORK:tasks` → personaId = "persona-WORK"
     *
     * ⚠️ 2026-12-23 修复:此前返回 `"MASTER"`,与 `Persona.id` /
     * `FastPathBackend.personaKey()` 使用的 `"persona-MASTER"` 不一致 ——
     * 同一张 memory_items 表里出现两套 persona_id,经基座入口与 FastPath
     * 互相读不到对方写入的记忆。现统一以 `Persona.id` 口径为准。
     */
    private fun parsePersonaId(namespace: String): String {
        if (!namespace.startsWith("persona:")) return DEFAULT_PERSONA_ID
        val type = namespace.removePrefix("persona:").substringBefore(':', "MASTER")
        return "persona-$type"
    }

    private companion object {
        /** 与 PersonaRepository.ensureDefaultMaster() 的 MASTER id 保持一致 */
        private const val DEFAULT_PERSONA_ID = "persona-MASTER"
    }

/**
     * MemoryItem(17 字段,GAP-7 扩展后) → MemoryEntry(25 字段)
     *
     * 短期:Muse 9 + GAP-7 8 字段映射到鸿元 entry,字段语义对齐
     * 长期:鸿元 v45.3+ 后从 Room 直接读 entity 即可,这里只做协议层翻译
     */
    private fun itemToEntry(item: com.muse.protocol.MemoryItem): MemoryEntry {
        // 反序列化 links / entities(JSON → List)
        val links = parseJsonStringList(item.linksJson)
        val entities = parseEntitiesJson(item.entitiesJson)

        return MemoryEntry(
            id = item.entryUuid ?: item.key,  // 优先鸿元 UUID,fallback 用 key
            namespace = item.key,
            content = item.value,
            embedding = item.embedding,
            importance = item.salience,
            decay = item.decay,
            validTimeMs = item.validTime ?: 0L,
            transactionTimeMs = item.transactionTime,
            provenanceJson = item.provenance,
            trustStatus = runCatching { TrustStatus.valueOf(item.trustStatus) }
                .getOrDefault(TrustStatus.UNVERIFIED),
            riskScore = item.riskScore,
            links = links,
            entities = entities,
            reviewedBy = item.reviewedBy,
            reviewNotes = item.reviewNotes,
        )
    }

    /**
     * 解析 JSON 字符串列表(如 `["uuid1","uuid2"]`)
     * 解析失败返回空列表(容错)
     */
    private fun parseJsonStringList(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            Json.decodeFromString<List<String>>(json)
        }.getOrDefault(emptyList())
    }

    /**
     * 解析 entities JSON(如 `[{"name":"alice","type":"PERSON","score":0.9}]`)
     * 解析失败返回空列表
     */
    private fun parseEntitiesJson(json: String?): List<com.muse.protocol.hongyuan.Entity> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            Json.decodeFromString<List<com.muse.protocol.hongyuan.Entity>>(json)
        }.getOrDefault(emptyList())
    }
}