// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// RsiSuggestionService — B4:RSI 建议列表 / 接受(消费鸿元 AutoTune suggestions)
//
// 基座侧 GrandSource/core/skills/evolve/auto_tune.go 已实现
// GetAutoTuneSuggestions / AcceptSuggestion;Muse 侧此前只有触发入口、没有审阅入口。

package com.muse.feature.settings.rsi

import com.hongyuan.sdk.v45.JnaHongyuanAutoTuneClient
import com.muse.memory.repo.MemoryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

/** 一条 RSI 建议(对应基座 Suggestion JSON) */
data class RsiSuggestion(
    val id: String,
    val kind: String,
    val payload: String,
    val confidence: Float,
    val status: String,
)

@Singleton
class RsiSuggestionService @Inject constructor(
    private val autoTuneClient: JnaHongyuanAutoTuneClient,
    /** 记忆 4.1:接受记录写入 system: 命名空间(全局事实消费者: FastPathBackend) */
    private val memoryRepository: MemoryRepository,
) {

    /** 拉取建议列表 */
    suspend fun listSuggestions(limit: Int = 20): Result<List<RsiSuggestion>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = autoTuneClient.getAutoTuneSuggestions("""{"limit":$limit}""")
                    ?: error("鸿元未返回 suggestions")
                if (raw.startsWith("error:")) error(raw)
                val root = Json.parseToJsonElement(raw).jsonObject
                val arr = root["suggestions"]?.jsonArray ?: JsonArray(emptyList())
                arr.map { el ->
                    val o = el.jsonObject
                    RsiSuggestion(
                        id = o["id"]?.jsonPrimitive?.contentOrNull ?: "",
                        kind = o["kind"]?.jsonPrimitive?.contentOrNull ?: "",
                        payload = o["payload"]?.let {
                            if (it is JsonPrimitive) it.content else it.toString()
                        } ?: "",
                        confidence = o["confidence"]?.jsonPrimitive?.floatOrNull ?: 0f,
                        status = o["status"]?.jsonPrimitive?.contentOrNull ?: "",
                    )
                }.filter { it.id.isNotBlank() }
            }
        }

    /** 接受一条建议(原子提交到基座 L1 pipeline) */
    suspend fun accept(id: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val req = buildJsonObject {
                put("suggestion_id", id)
                put("actor", "muse-android")
                put("scope", "settings")
                put("note", "accepted from Muse RSI review")
            }.toString()
            val raw = autoTuneClient.acceptSuggestion(req) ?: error("鸿元未返回结果")
            if (raw.startsWith("error:")) error(raw)
            val ok = Json.parseToJsonElement(raw).jsonObject["ok"]
                ?.jsonPrimitive?.booleanOrNull == true
            if (!ok) error("基座拒绝接受: $raw")
            // 记忆 4.1:system: 命名空间生产者(接受审计,后续由 prompt 注入消费)
            runCatching {
                memoryRepository.storeSystem(
                    key = "system:rsi:accepted.$id",
                    value = "RSI 建议已接受: $id",
                    salience = 0.7f,
                    provenance = "rsi",
                )
            }
            Unit
        }
    }
}
