// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// HostAPI 反向调用接口(Muse 注入给 SDK)
// Sprint 27.1:对齐 sdkshared/plugin_entry.go HostAPI

package com.muse.plugin

import kotlinx.serialization.Serializable

/** 日志级别(对齐 sdkshared.LogLevel) */
enum class LogLevel { DEBUG, INFO, WARN, ERROR }

/**
 * 受限网络策略(SDK 调用 HostAPI.Net() 时强制校验)
 */
@Serializable
data class NetPolicy(
    val allowedHosts: List<String>,
    val allowedSchemes: List<String> = listOf("https"),
    val maxBytes: Long = 10 * 1024 * 1024,
    val timeoutMs: Int = 30000
)

@Serializable
data class NetRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray? = null
)

@Serializable
data class NetResponse(
    val statusCode: Int,
    val headers: Map<String, String>,
    val body: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NetResponse) return false
        if (statusCode != other.statusCode) return false
        if (headers != other.headers) return false
        if (!body.contentEquals(other.body)) return false
        return true
    }

    override fun hashCode(): Int {
        var result = statusCode
        result = 31 * result + headers.hashCode()
        result = 31 * result + body.contentHashCode()
        return result
    }
}

@Serializable
data class PersonaInfo(
    val personaId: String,
    val personaName: String,
    val isPrivate: Boolean,
    val userId: String
)

/**
 * HostAPI 是 Muse 注入给 SDK 的反向调用接口
 *
 * SDK 在 init() 时收到 HostAPI,之后通过它调用 Muse 提供的服务:
 *   - log:结构化日志
 *   - secureStore/Load/Delete:加密存储
 *   - net:受限网络访问
 *   - schedule:调度任务
 *   - metrics:上报度量
 *   - now/uuid:时间与唯一 ID
 *   - personaInfo:当前 persona 信息
 *
 * @see com.hongyuan.sdk.sdkshared.HostAPI
 */
interface HostAPI {
    /** 结构化日志(level + msg + kv pairs) */
    fun log(level: LogLevel, msg: String, vararg kv: Pair<String, String>)

    /** 加密存储(写入) */
    fun secureStore(key: String, value: ByteArray): Boolean

    /** 加密存储(读取) */
    fun secureLoad(key: String): ByteArray?

    /** 删除加密条目 */
    fun secureDelete(key: String): Boolean

    /** 受限网络访问 */
    fun net(policy: NetPolicy, req: NetRequest): NetResponse

    /** 调度任务到 SDK 自己的协程/线程池 */
    fun schedule(task: () -> Unit): Boolean

    /** 上报度量(name + value + kv pairs) */
    fun metrics(name: String, value: Double, vararg kv: Pair<String, String>)

    /** 当前时间(unix nano) */
    fun now(): Long

    /** 生成 UUID v4 字符串 */
    fun uuid(): String

    /** 当前 persona 信息(只读) */
    fun personaInfo(): PersonaInfo
}
