// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemoryRepository — 记忆仓库
// 职责:Entity ↔ protocol data class 转换 + 命名空间校验 + 显著度默认值 + 加密层(I 步)
//
// I 步(2026-09-10): 注入 MemoryCrypto,store/edit 走加密,retrieve 走解密
// DAO 层仍然看到密文(透明加密) — 数据库文件级加密留给 Room SQLCipher(M3 already)

package com.muse.memory.repo

import com.muse.memory.crypto.MemoryCrypto
import com.muse.memory.db.dao.MemoryDao
import com.muse.memory.db.entity.MemoryItemEntity
import com.muse.protocol.MemoryItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MemoryRepository @Inject constructor(
    private val memoryDao: MemoryDao,
    /** I 步(2026-09-10): 透明加密层 */
    private val crypto: MemoryCrypto,
) {

    /**
     * 存一条记忆(走加密)
     *
     * GAP-7 扩展(2026-09-11):加 4 个可选参数对齐鸿元 MemoryEntry schema。
     * 现有调用方无需改动(参数有默认值)。
     *
     * @param entryUuid 鸿元 entry UUID(可选;Muse Room PK 仍是 Long)
     * @param decay 衰减率 0-1(默认 0=永不衰减)
     * @param trustStatus 反投毒状态(unverified / trusted / tainted)
     * @param riskScore 鸿元 guard 评分 0-1(可选)
     */
    suspend fun store(
        personaId: String,
        key: String,
        value: String,
        salience: Float = 0.5f,
        validTime: Long? = null,
        provenance: String? = null,
        entryUuid: String? = null,
        decay: Float = 0.0f,
        trustStatus: String = "UNVERIFIED",
        riskScore: Float? = null,
        linksJson: String? = null,
        entitiesJson: String? = null,
        reviewedBy: String? = null,
        reviewNotes: String? = null,
    ) {
        // 注意:reviewNotes 已在参数中声明(历史版本遗漏透传,2026-12-23 修复)
        validateKey(key)
        require(salience in 0.0f..1.0f) { "salience must be in [0, 1], got $salience" }
        require(decay in 0.0f..1.0f) { "decay must be in [0, 1], got $decay" }
        require(trustStatus in VALID_TRUST_STATUS) {
            "trustStatus must be one of $VALID_TRUST_STATUS, got $trustStatus"
        }

        // **I 步**:加密层 — 透明包装,DAO 看到密文
        val stored = crypto.encryptIfNeeded(key, value)

        memoryDao.upsert(
            MemoryItemEntity(
                personaId = personaId,
                memoryKey = key,
                value = stored,
                salience = salience,
                validTime = validTime,
                transactionTime = System.currentTimeMillis(),
                provenance = provenance,
                entryUuid = entryUuid,
                decay = decay,
                trustStatus = trustStatus,
                riskScore = riskScore,
                linksJson = linksJson,
                entitiesJson = entitiesJson,
                reviewedBy = reviewedBy,
                reviewNotes = reviewNotes,
            )
        )
    }

    // ============================================================
    // 记忆 4.1 / 4.2:相关性检索 + 写入提炼(2026-12-23)
    // ============================================================

    /** 按人格作用域列出最近记忆(解密) */
    suspend fun listByPersonas(personaIds: List<String>, limit: Int = 500): List<MemoryItem> =
        if (personaIds.isEmpty()) emptyList()
        else memoryDao.listByPersonas(personaIds, limit).map { it.toDomain() }

    /**
     * 相关性检索(替代纯 salience top-N):
     *   - 过滤 TAINTED(反投毒)与过期(validTime)
     *   - 有效显著度 = salience × (1 - decay × 龄期因子),龄期 ≥30 天按 30 天封顶
     *   - 排序分 = 有效显著度 + 查询词重叠×2 - riskScore×0.5
     *   - query 为空时退化为按有效显著度排序
     */
    suspend fun searchRelevant(
        personaIds: List<String>,
        query: String,
        limit: Int = 5,
        minSalience: Float = 0.3f,
        now: Long = System.currentTimeMillis(),
        maxCandidates: Int = 500,
    ): List<MemoryItem> {
        if (personaIds.isEmpty()) return emptyList()
        val candidates = memoryDao.listByPersonas(personaIds, maxCandidates).map { it.toDomain() }
        return rank(candidates, query, limit, minSalience, now)
    }

    /**
     * 记忆 4.1:system: 命名空间写入(全局/跨人格事实,如 RSI 接受记录、迁移审计)
     */
    suspend fun storeSystem(
        key: String,
        value: String,
        salience: Float = 0.8f,
        provenance: String = "system",
    ) {
        require(key.startsWith("system:")) { "system 记忆 key 必须以 'system:' 开头,实际: $key" }
        store(
            personaId = SYSTEM_PERSONA_ID,
            key = key,
            value = value,
            salience = salience,
            provenance = provenance,
        )
    }

    /**
     * 记忆 4.1:system: 命名空间相关性检索(供 prompt 注入 / 全局规则消费)
     */
    suspend fun searchSystem(
        query: String,
        limit: Int = 3,
        minSalience: Float = 0.3f,
        now: Long = System.currentTimeMillis(),
        maxCandidates: Int = 200,
    ): List<MemoryItem> {
        val candidates = memoryDao.listSystem(maxCandidates).map { it.toDomain() }
        return rank(candidates, query, limit, minSalience, now)
    }

    /**
     * 记忆 4.2:可同步/可导出的记忆(强制排除 PRIVATE 与 TAINTED,双层过滤)
     */
    suspend fun listForSync(limit: Int = 200): List<MemoryItem> =
        memoryDao.listSyncable(PRIVATE_PERSONA_ID, limit)
            .map { it.toDomain() }
            .filter { it.personaId != PRIVATE_PERSONA_ID && it.trustStatus != "TAINTED" }

    private fun rank(
        candidates: List<MemoryItem>,
        query: String,
        limit: Int,
        minSalience: Float,
        now: Long,
    ): List<MemoryItem> {
        val qTokens = tokenize(query)
        return candidates
            .filter { it.trustStatus != "TAINTED" }
            .filter { it.validTime == null || (it.validTime ?: 0L) >= now }
            .map { item -> item to score(item, qTokens, now) }
            .filter { (item, _) -> effectiveSalience(item, now) >= minSalience }
            .sortedWith(
                compareByDescending<Pair<MemoryItem, Float>> { it.second }
                    .thenByDescending { it.first.transactionTime }
            )
            .take(limit)
            .map { it.first }
    }

    /**
     * 对话记忆写入(记忆 4.1 写入提炼):
     *   - 近 50 条内同内容去重
     *   - 启发式显著度(事实/偏好类 0.75,极短 0.4,其余 0.5)
     *   - 每个作用域只保留最近 maxEntries 条对话记忆,超出按入库时间淘汰
     * @return 新写入的 key;去重跳过时返回 null
     */
    suspend fun storeConversationTurn(
        personaId: String,
        personaTypeName: String,
        userInput: String,
        assistantOutput: String,
        maxEntries: Int = 200,
    ): String? {
        val value = "$userInput → $assistantOutput"
        // 2026-12-24:去重窗口与保留上限对齐(200),避免旧重复记忆回流
        val recent = memoryDao.listByPersona(personaId, 200).map { it.toDomain() }
        if (recent.any { it.value == value }) return null

        val prefix = "persona:$personaTypeName:user.message."
        // 2026-12-24:毫秒时间戳追加 nanoTime,避免同毫秒两轮对话 key 冲突被 REPLACE 覆盖
        val key = "$prefix${System.currentTimeMillis()}_${System.nanoTime()}"
        store(
            personaId = personaId,
            key = key,
            value = value,
            salience = heuristicSalience(userInput),
            provenance = "fast_path",
        )

        // 条数受控:淘汰最旧的对话记忆
        val all = memoryDao.listByPersona(personaId, 1000).map { it.toDomain() }
        val conv = all.filter { it.key.startsWith(prefix) }.sortedBy { it.transactionTime }
        val excess = conv.size - maxEntries
        if (excess > 0) {
            conv.take(excess).forEach { memoryDao.deleteByKey(personaId, it.key) }
        }
        return key
    }

    private fun score(item: MemoryItem, qTokens: Set<String>, now: Long): Float {
        val eff = effectiveSalience(item, now)
        val overlap = if (qTokens.isEmpty()) 0f else {
            val tokens = tokenize(item.value + " " + item.key)
            if (tokens.isEmpty()) 0f else qTokens.count { it in tokens }.toFloat() / qTokens.size
        }
        return eff + overlap * 2.0f - (item.riskScore ?: 0f) * 0.5f
    }

    private fun effectiveSalience(item: MemoryItem, now: Long): Float {
        if (item.decay <= 0f) return item.salience
        val ageDays = ((now - item.transactionTime).coerceAtLeast(0L)) / 86_400_000f
        val factor = (1f - item.decay * (ageDays / 30f).coerceIn(0f, 1f)).coerceIn(0f, 1f)
        return item.salience * factor
    }

    private fun heuristicSalience(input: String): Float {
        val t = input.lowercase()
        val factMarkers = listOf(
            "我叫", "我的", "我喜欢", "我偏好", "我讨厌", "记住", "生日", "住在", "电话", "邮箱", "账号",
            "prefer", "my name", "remember", "i like", "i am",
        )
        return when {
            factMarkers.any { t.contains(it) } -> 0.75f
            input.length < 6 -> 0.4f
            else -> 0.5f
        }
    }

    private fun tokenize(text: String): Set<String> {
        if (text.isBlank()) return emptySet()
        val out = mutableSetOf<String>()
        Regex("[A-Za-z0-9_]+").findAll(text.lowercase()).forEach { m ->
            if (m.value.length >= 2) out += m.value
        }
        Regex("[\\u4e00-\\u9fff]+").findAll(text).forEach { m ->
            val run = m.value
            if (run.length == 1) out += run
            else for (i in 0 until run.length - 1) out += run.substring(i, i + 2)
        }
        return out
    }

    /**
     * 读取一条记忆(走解密)
     */
    suspend fun retrieve(personaId: String, key: String): MemoryItem? =
        memoryDao.getByKey(personaId, key)?.toDomain()

    /**
     * 编辑一条记忆(走加密)
     */
    suspend fun edit(personaId: String, key: String, newValue: String, newSalience: Float = 0.5f): Boolean {
        validateKey(key)
        require(newSalience in 0.0f..1.0f) { "salience must be in [0, 1]" }

        // **I 步**:加密层
        val stored = crypto.encryptIfNeeded(key, newValue)

        return memoryDao.update(
            personaId = personaId,
            key = key,
            value = stored,
            salience = newSalience,
        ) > 0
    }

    /**
     * 删除一条记忆
     */
    suspend fun delete(personaId: String, key: String): Boolean {
        validateKey(key)
        return memoryDao.deleteByKey(personaId, key) > 0
    }

    /**
     * 观察某前缀下的记忆(用于对话上下文组装)— 解密
     */
    fun observeByPrefix(personaId: String, keyPrefix: String, limit: Int = 20): Flow<List<MemoryItem>> =
        memoryDao.observeByKeyPrefix(personaId, keyPrefix, limit).map { list -> list.map { it.toDomain() } }

    /**
     * 观察某人所有记忆 — 解密
     */
    fun observeByPersona(personaId: String): Flow<List<MemoryItem>> =
        memoryDao.observeByPersona(personaId).map { list -> list.map { it.toDomain() } }

    /**
     * 显著度 top-N(用于 M2 对话上下文注入)— 解密
     */
    suspend fun getTopBySalience(personaId: String, minSalience: Float, limit: Int): List<MemoryItem> =
        memoryDao.getTopBySalience(personaId, minSalience, limit).map { it.toDomain() }

    /**
     * 计数(用于 UI 调试)
     */
    suspend fun count(personaId: String): Int = memoryDao.countByPersona(personaId)

    /**
     * 清空某人所有记忆(调试 / 重置)
     *
     * @param keepProfile 记忆 4.1:true 时保留人格画像 `persona:<TYPE>:profile.*`
     */
    suspend fun clearAll(personaId: String, keepProfile: Boolean = false): Int =
        if (keepProfile) {
            val type = personaId.removePrefix("persona-")
            memoryDao.deleteAllForPersonaExceptPrefix(personaId, "persona:$type:profile.")
        } else {
            memoryDao.deleteAllForPersona(personaId)
        }

    /** 记忆 4.1:清空全部本地记忆(设置页危险操作,需 UI 二次确认) */
    suspend fun clearAllMemories(): Int = memoryDao.deleteAll()

    /** 记忆 4.1:全库条目数 / 平均显著度(基座 MemoryStats) */
    suspend fun countAll(): Int = memoryDao.countAll()

    suspend fun averageSalience(): Float = memoryDao.averageSalience() ?: 0f

    // ----- 校验 -----

    companion object {
        /** GAP-7:trustStatus 合法值(对齐鸿元 v1.1 JSON Schema) */
        private val VALID_TRUST_STATUS = setOf("UNVERIFIED", "TRUSTED", "TAINTED")

        /** system: 命名空间归属的 persona_id */
        const val SYSTEM_PERSONA_ID = "system"

        /** PRIVATE 人格作用域 id(同步/导出强制排除) */
        const val PRIVATE_PERSONA_ID = "persona-PRIVATE"
    }

    private fun validateKey(key: String) {
        require(key.startsWith("persona:") || key.startsWith("system:")) {
            "记忆 key 必须以 'persona:' 或 'system:' 开头,实际: $key"
        }
    }

    // ----- Entity ↔ Domain -----

    private fun MemoryItemEntity.toDomain(): MemoryItem = MemoryItem(
        key = memoryKey,
        // **I 步**:解密
        value = crypto.decryptIfNeeded(memoryKey, value),
        personaId = personaId,
        salience = salience,
        validTime = validTime,
        transactionTime = transactionTime,
        embedding = embedding,
        provenance = provenance,
        // ===== GAP-7:鸿元 8 字段透出 =====
        entryUuid = entryUuid,
        decay = decay,
        trustStatus = trustStatus,
        riskScore = riskScore,
        linksJson = linksJson,
        entitiesJson = entitiesJson,
        reviewedBy = reviewedBy,
        reviewNotes = reviewNotes,
    )
}
