// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// HybridResponse — 基座 HybridComplete C-ABI 的响应解析器
//
// Phase E 实装:Phase C FastPathBackend 改调基座 hybridComplete 后,需要
// 解析 C-ABI 返回的字符串为 Kotlin data class。
//
// **基座版本兼容性**(M2-E 决策):
//   - **Phase E 后**(GrandSource hybrid.go 含 JSON 序列化):返回 JSON 字符串
//     `{"output":"...","source":"local","latency_ms":N,...}`
//   - **Phase C 旧版**(current libhongyuan-sdk-android.so 9.19 MB, Sep 4 编译):
//     返回 echo 字符串 `Echo[N]: {prompt} [nonce:xxx]` 或 dispatcher 错误 `error: ...`
//   - **未来兼容**:重编 .so 后的 JSON 输出必须能无缝解析
//
// **设计**:sealed class + companion object.parseFromCString() 三分支解析器。
// 业务层用 `when (result)` 分流:Success / Echo / Error。

package com.muse.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 基座 HybridComplete 调用结果
 */
sealed class HybridResponse {

    /**
     * 解析成功(Phase E 后的 JSON 输出)
     */
    @Serializable
    data class Success(
        val output: String,
        val source: String,
        val latencyMs: Int,
        val fromCache: Boolean = false,
        val fromLocal: Boolean = false,
        val fromOnline: Boolean = false,
    ) : HybridResponse()

    /**
     * Phase C 旧版 echo 字符串(如 `Echo[1]: hello [nonce:abc123]`)
     * 保留给 Muse 端在升级 AAR 前能跑通场景
     */
    data class Echo(
        val raw: String,
        val count: Int,
        val prompt: String,
        val nonce: String,
    ) : HybridResponse()

    /**
     * 基座 dispatcher 未配置或调度错误(如 `error: hybrid dispatcher not configured`)
     */
    data class Error(
        val message: String,
    ) : HybridResponse()

    companion object {
        private val jsonParser = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        // Phase C 旧版 echo 模式: "Echo[<count>]: <prompt> [nonce:<nonce>]"
        // 例: "Echo[1]: hello world [nonce:abc123]"
        private val ECHO_REGEX = Regex(
            """^Echo\[(\d+)]:\s*(.*?)\s*\[nonce:([^\]]+)]$""",
            RegexOption.DOT_MATCHES_ALL,
        )

        /**
         * 解析基座 C-ABI 返回的字符串为 HybridResponse 子类型
         *
         * 解析策略(按顺序):
         *   1. 以 "error: " 开头 → Error
         *   2. 以 "{" 开头且以 "}" 结尾 → 尝试 JSON 解析 → Success
         *   3. 匹配 Echo 模式 → Echo
         *   4. 其他 → Error(message=raw)
         */
        fun parseFromCString(raw: String): HybridResponse {
            val trimmed = raw.trim()

            // 1. error 路径
            if (trimmed.startsWith("error:")) {
                return Error(message = trimmed.removePrefix("error:").trim())
            }

            // 2. JSON 路径
            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                return try {
                    jsonParser.decodeFromString<Success>(trimmed)
                } catch (e: Exception) {
                    // JSON 解析失败,fall through 到 echo/error 路径
                    Error(message = "JSON parse failed: ${e.message} (raw=${trimmed.take(200)})")
                }
            }

            // 3. Echo 路径(Phase C 旧版 mock)
            ECHO_REGEX.matchEntire(trimmed)?.let { match ->
                val count = match.groupValues[1].toIntOrNull() ?: 0
                val prompt = match.groupValues[2]
                val nonce = match.groupValues[3]
                return Echo(raw = raw, count = count, prompt = prompt, nonce = nonce)
            }

            // 4. fallback
            return Error(message = "unrecognized cstring: ${raw.take(200)}")
        }
    }
}
