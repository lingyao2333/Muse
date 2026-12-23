// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// CloudModelListClient — 云端直连 BYO「获取模型列表」(对齐 Ghost Job)
//
// OpenAI 兼容服务普遍提供 GET {baseURL}/models → {"data":[{"id":"..."}]}
// 用户填 端点 URL + API Key 后可直接拉取模型列表选择,不必手敲模型名。

package com.muse.feature.settings.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class CloudModelListClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) {

    /**
     * 拉取模型列表。
     *
     * @param baseUrl OpenAI 兼容 baseURL(如 https://api.deepseek.com/v1);也容忍用户填完整 /chat/completions
     * @param apiKey  Bearer key(Ollama 可空)
     */
    suspend fun fetchModels(baseUrl: String, apiKey: String): List<String> =
        withContext(Dispatchers.IO) {
            val root = normalizeBaseUrl(baseUrl)
            require(root.isNotBlank()) { "端点 URL 为空" }
            val req = Request.Builder()
                .url("$root/models")
                .get()
                .apply {
                    if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey")
                }
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    error("HTTP ${resp.code}: ${body.take(200)}")
                }
                parseModelIds(body)
            }
        }

    companion object {
        /** 去掉尾部斜杠;若误填完整 /chat/completions 端点则裁回 baseURL */
        fun normalizeBaseUrl(raw: String): String =
            raw.trim()
                .trimEnd('/')
                .removeSuffix("/chat/completions")
                .trimEnd('/')

        /** 解析 {"data":[{"id":"model-a"}]} → 去重排序后的 id 列表 */
        fun parseModelIds(body: String): List<String> {
            val root = Json.parseToJsonElement(body).jsonObject
            val arr = root["data"]?.jsonArray ?: return emptyList()
            return arr.mapNotNull { el ->
                el.jsonObject["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            }.distinct().sorted()
        }
    }
}
