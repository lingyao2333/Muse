// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseHostApi — Sprint 39 生产 HostAPI 实现(host_net 最后一公里)
//
// 补齐 Plugin SPI HostAPI 10/10 callback 的最后一块:此前 hostNet 经
// JnaHostAPIAdapter → HostAPI.net() 时,Muse 端只有测试 mock,没有生产实现。
//
// 各方法落地:
//   log          → android.util.Log(tag=PluginHost)
//   secureStore  → SecureKVStore(EncryptedSharedPreferences 生产 / InMemory 测试)
//   net          → OkHttp + NetPolicy 强制校验(scheme / host allowlist / maxBytes / timeout)
//                  + PRIVATE 人格强制禁网(SPEC P2:隐私默认)
//   schedule     → 共享 cached thread pool
//   scheduleDelayed / scheduleDelayedWithCallback / cancelScheduled / pollScheduled
//                → ScheduledTaskRegistry + PluginTaskDispatcher
//   metrics      → Log.i(计数 + kv)
//   now          → unix epoch nanos(Instant)
//   uuid         → UUID v4
//   personaInfo  → PersonaInfoProvider(PersonaEngine + AuthSession 由 Hilt 装配)
//
// 线程安全:全部方法可被 plugin 任意线程并发调用;
//   OkHttp / EncryptedSharedPreferences / ScheduledTaskRegistry 各自线程安全。

package com.muse.app.hostapi

import android.util.Log
import com.muse.plugin.HostAPI
import com.muse.plugin.LogLevel
import com.muse.plugin.NetPolicy
import com.muse.plugin.NetRequest
import com.muse.plugin.NetResponse
import com.muse.plugin.PersonaInfo
import com.muse.plugin.loader.jna.HostScheduleCallback
import com.muse.plugin.loader.jna.ScheduledTaskRegistry
import java.io.IOException
import java.net.URL
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** 当前 persona 信息提供者(由 Hilt 装配,隔离 PersonaEngine 直接依赖便于单测) */
fun interface PersonaInfoProvider {
    fun current(): PersonaInfo
}

@Singleton
class MuseHostApi @Inject constructor(
    private val secureKV: SecureKVStore,
    /** plugin 专用裸客户端(无 AuthInterceptor,与 sync 鉴权客户端隔离) */
    @Named("pluginHostOkHttp") private val httpClient: OkHttpClient,
    private val personaInfoProvider: PersonaInfoProvider,
    private val taskDispatcher: PluginTaskDispatcher,
) : HostAPI {

    /** plugin schedule() 专用线程池(daemon,cached) */
    private val scheduleExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "Muse-PluginSchedule").apply { isDaemon = true }
    }

    /** metrics 本地计数(name → 次数),便于 debug 查看 */
    private val metricsCount = ConcurrentHashMap<String, AtomicLong>()

    // ===== log =====

    override fun log(level: LogLevel, msg: String, vararg kv: Pair<String, String>) {
        val full = if (kv.isEmpty()) msg else "$msg ${kv.joinToString(" ") { (k, v) -> "$k=$v" }}"
        when (level) {
            LogLevel.DEBUG -> Log.d(LOG_TAG, full)
            LogLevel.INFO -> Log.i(LOG_TAG, full)
            LogLevel.WARN -> Log.w(LOG_TAG, full)
            LogLevel.ERROR -> Log.e(LOG_TAG, full)
        }
    }

    // ===== secure store =====

    override fun secureStore(key: String, value: ByteArray): Boolean = secureKV.put(key, value)

    override fun secureLoad(key: String): ByteArray? = secureKV.get(key)

    override fun secureDelete(key: String): Boolean = secureKV.delete(key)

    // ===== net(NetPolicy 强制校验 + PRIVATE 禁网)=====

    override fun net(policy: NetPolicy, req: NetRequest): NetResponse {
        // P2 隐私默认:PRIVATE 人格下 plugin 禁止任何网络访问
        if (personaInfoProvider.current().isPrivate) {
            throw SecurityException("PRIVATE 人格强制禁网(SPEC P2);plugin net() 被拒绝")
        }
        enforcePolicy(policy, req)

        val client = httpClient.newBuilder()
            .callTimeout(policy.timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .followRedirects(false) // 防重定向绕过 host allowlist
            .build()

        val request = Request.Builder().apply {
            url(req.url)
            req.headers.forEach { (k, v) -> addHeader(k, v) }
            method(req.method.uppercase(), req.body?.toRequestBody())
        }.build()

        client.newCall(request).execute().use { resp ->
            val bodyBytes = resp.body?.let { readCapped(it.byteStream(), policy.maxBytes) }
                ?: ByteArray(0)
            val headers = resp.headers.toMultimap()
                .mapValues { (_, v) -> v.joinToString(",") }
            return NetResponse(resp.code, headers, bodyBytes)
        }
    }

    /**
     * NetPolicy 强制校验(不满足即抛 SecurityException):
     *   1. scheme 必须在 allowedSchemes(默认仅 https)
     *   2. host 必须精确匹配 allowedHosts,或是其子域名
     */
    private fun enforcePolicy(policy: NetPolicy, req: NetRequest) {
        val url = try {
            URL(req.url)
        } catch (e: Throwable) {
            throw SecurityException("非法 URL: ${req.url.take(80)}")
        }
        val scheme = url.protocol.lowercase()
        val allowedSchemes = policy.allowedSchemes.map { it.lowercase() }
        if (scheme !in allowedSchemes) {
            throw SecurityException("scheme '$scheme' 不在 NetPolicy.allowedSchemes=$allowedSchemes")
        }
        val host = url.host?.lowercase()
            ?: throw SecurityException("URL 缺少 host: ${req.url.take(80)}")
        val allowed = policy.allowedHosts.any { entry ->
            val a = entry.lowercase()
            host == a || host.endsWith(".$a")
        }
        if (!allowed) {
            throw SecurityException("host '$host' 不在 NetPolicy.allowedHosts=${policy.allowedHosts}")
        }
    }

    /** 受限读取响应体:超过 maxBytes 立即抛 IOException(防内存打爆) */
    private fun readCapped(input: java.io.InputStream, maxBytes: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) {
                throw IOException("响应体超过 NetPolicy.maxBytes=$maxBytes")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    // ===== schedule(委托 ScheduledTaskRegistry + PluginTaskDispatcher)=====

    override fun schedule(task: () -> Unit): Boolean {
        return try {
            scheduleExecutor.execute {
                try {
                    task()
                } catch (e: Throwable) {
                    Log.e(LOG_TAG, "scheduled task failed: ${e.message}", e)
                }
            }
            true
        } catch (e: Throwable) {
            Log.w(LOG_TAG, "schedule rejected: ${e.message}")
            false
        }
    }

    override fun scheduleDelayed(taskDescriptor: String): Long {
        return try {
            ScheduledTaskRegistry.schedule(
                descriptor = taskDescriptor,
                delayMs = extractDelayMs(taskDescriptor),
                dispatcher = taskDispatcher::dispatch
            )
        } catch (e: Throwable) {
            Log.w(LOG_TAG, "scheduleDelayed failed: ${e.message}")
            0L
        }
    }

    override fun scheduleDelayedWithCallback(
        taskDescriptor: String,
        delayMs: Long,
        callback: HostScheduleCallback?,
        userData: com.sun.jna.Pointer?
    ): Long {
        return try {
            ScheduledTaskRegistry.scheduleWithCallback(
                descriptor = taskDescriptor,
                delayMs = delayMs,
                callback = callback,
                userData = userData,
                dispatcher = taskDispatcher::dispatch
            )
        } catch (e: Throwable) {
            Log.w(LOG_TAG, "scheduleDelayedWithCallback failed: ${e.message}")
            0L
        }
    }

    override fun cancelScheduled(scheduleId: Long): Int =
        ScheduledTaskRegistry.cancel(scheduleId)

    override fun pollScheduled(scheduleId: Long): String? =
        ScheduledTaskRegistry.poll(scheduleId)

    /** 从 descriptor JSON 提取 delay_ms(对齐 Sprint 28.8+ 兼容行为) */
    private fun extractDelayMs(descriptor: String): Long {
        val match = Regex("\"delay_ms\"\\s*:\\s*(\\d+)").find(descriptor)
        return match?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    }

    // ===== metrics / now / uuid / personaInfo =====

    override fun metrics(name: String, value: Double, vararg kv: Pair<String, String>) {
        val count = metricsCount.getOrPut(name) { AtomicLong(0) }.incrementAndGet()
        val kvStr = if (kv.isEmpty()) "" else " ${kv.joinToString(" ") { (k, v) -> "$k=$v" }}"
        Log.i(LOG_TAG, "metric $name=$value (count=$count)$kvStr")
    }

    override fun now(): Long {
        val instant = Instant.now()
        return instant.epochSecond * 1_000_000_000L + instant.nano
    }

    override fun uuid(): String = UUID.randomUUID().toString()

    override fun personaInfo(): PersonaInfo = personaInfoProvider.current()

    companion object {
        private const val LOG_TAG = "PluginHost"
    }
}

