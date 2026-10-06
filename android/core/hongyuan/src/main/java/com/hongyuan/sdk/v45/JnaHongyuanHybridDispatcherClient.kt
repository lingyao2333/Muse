// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// JnaHongyuanHybridDispatcherClient — GAP-1.5 remote BYO 直连 JNA 客户端
//
// 生命周期(2026-09-29 云端档回归 · 基座直连语义):
//   1. create():HongyuanSDK_New("", "") 拿 SDK instance handle
//   2. registerRemote(byo):RegisterHybridDispatcher(handle, configJSON)
//      remote 槽 = {enabled, name, model, address, api_key} —— 用户 BYO 配置
//      进基座内存 adapter(不落盘、不进日志),直连厂商 API
//   3. completeOnline(input):HybridComplete("hybrid:online-only", input, 1)
//      进程级 default dispatcher → remote 档真 provider → 厂商 HTTP
//
// 安全:
//   - api_key 只在注册 JSON 参数里出现一次,此后只活在基座进程内存
//   - 私有边界由调用方(Muse 端 HongyuanRemoteProvider 双层防御第一层)保证
//   - HybridComplete 返回 JSON 不含 key;stats 的 remote_real 只报布尔

package com.hongyuan.sdk.v45

import com.sun.jna.Pointer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** remote 槽注册配置(用户 BYO;api_key 进基座内存后即弃) */
data class HybridRemoteSlot(
    val vendor: String,   // "openai-compat" / "deepseek" / "anthropic" / "ollama"
    val model: String,
    val address: String,  // 空串 = 基座厂商默认端点
    val apiKey: String,   // ollama 可空
)

/**
 * 基座/上游错误(区别于"不可用"= 返回 null)。
 *
 * 基座错误契约:失败时返回 cstrConst("error: " + err) 非 JSON 文本(hybrid.go),
 * 此前 Muse 侧解析失败静默得 null → 401/429/欠费等真实原因被吞、最终被编排兜底
 * 的 Echo mock 冒充正文(2026-10-07 修复:识别前缀并抛出,由 UI 层透传)。
 */
class HybridRemoteException(message: String) : Exception(message)

/** HybridComplete 结果(鸿元 HybridResponse JSON 镜像,snake_case 对齐基座) */
data class HybridCompletionResult(
    val output: String,
    val source: String,
    val latencyMs: Long,
    val fromOnline: Boolean,
)

/**
 * 鸿元 hybrid dispatcher JNA 客户端(BYO 云端档)
 *
 * 单例使用(app DI);Native.load 失败(无 .so)时 [available] = false,
 * 上层(MuseHybridDispatcher)自动跳过 remote 档。
 */
class JnaHongyuanHybridDispatcherClient private constructor(
    private val native: HongyuanV45Native,
    private val handle: Long,
) {

    /** native 库与 SDK instance 是否就绪(handle != 0) */
    val available: Boolean = handle != 0L

    /**
     * 注册 remote 槽(BYO 直连配置)。重复注册覆盖旧配置。
     * @return true = 注册成功(含 remote 真.provider 激活)
     */
    fun registerRemote(slot: HybridRemoteSlot): Boolean {
        if (!available) return false
        val cfgJson = CFG_JSON.encodeToString(
            RegisterConfigJson.serializer(),
            RegisterConfigJson(
                mode = "auto",
                online_hint = 1,
                remote = SlotJson(
                    enabled = true,
                    name = slot.vendor,
                    model = slot.model,
                    address = slot.address,
                    api_key = slot.apiKey,
                ),
            ),
        )
        val code = native.HongyuanSDK_RegisterHybridDispatcher(handle, cfgJson)
        return code == 0
    }

    /** remote 槽是否已激活为真 provider(stats.remote_real) */
    fun isRemoteReal(): Boolean {
        if (!available) return false
        val json = readOwnedCString(native.HongyuanSDK_GetHybridDispatcherStats(handle)) ?: return false
        return runCatching { CFG_JSON.decodeFromString(StatsJson.serializer(), json).remote_real }
            .getOrDefault(false)
    }

    /**
     * 在线档完成一次补全(强制 online-only,只走 remote)
     * @return null = dispatcher 未配置(调用方降级本地)
     * @throws HybridRemoteException 基座/上游真错误(401/429/欠费等,必须透传用户而非降级)
     */
    fun completeOnline(input: String): HybridCompletionResult? {
        if (!available) return null
        val json = readOwnedCString(
            native.HongyuanSDK_HybridComplete(prefix = "hybrid:online-only", input = input, mode = 1),
        ) ?: return null
        if (json.startsWith("error:")) {
            throw HybridRemoteException(
                json.removePrefix("error:").trim().ifBlank { "上游返回错误" },
            )
        }
        return runCatching {
            val r = CFG_JSON.decodeFromString(HybridResponseJson.serializer(), json)
            HybridCompletionResult(
                output = r.output,
                source = r.source,
                latencyMs = r.latency_ms,
                fromOnline = r.from_online,
            )
        }.getOrNull()
    }

    private fun readOwnedCString(p: Pointer?): String? {
        if (p == null) return null
        val s = p.getString(0, "UTF-8")
        if (native.HongyuanSDK_CStringIsOwned(p) != 0) {
            native.HongyuanSDK_FreeCString(p)
        }
        return s
    }

    // ── GAP-1.6 流式(轮询式契约)──

    /**
     * 起 remote 档流式。
     * @return stream id(>0);null = 无 dispatcher / 无流能力(echo 占位或未启用)
     */
    fun streamStart(input: String): Int? {
        if (!available) return null
        val id = native.HongyuanSDK_HybridCompleteStreamStart(
            prefix = "hybrid:online-only",
            input = input,
            mode = 1,
        )
        return id.takeIf { it > 0 }
    }

    /**
     * 取下一个 chunk(基座侧阻塞最长 30s)。
     * 契约:done=true 时 output = 权威全文,chunk 停止;timeout=true 可继续轮询。
     */
    fun streamNext(id: Int): StreamNextResult? {
        val json = readOwnedCString(native.HongyuanSDK_HybridCompleteStreamNext(id)) ?: return null
        return runCatching { CFG_JSON.decodeFromString(StreamNextJson.serializer(), json) }
            .map { StreamNextResult(chunk = it.chunk, done = it.done, output = it.output, latencyMs = it.latency_ms, timeout = it.timeout, error = it.error) }
            .getOrNull()
    }

    /** 主动清理流(用户取消/异常路径);未知 id 返回 false */
    fun streamEnd(id: Int): Boolean = available && native.HongyuanSDK_HybridCompleteStreamEnd(id) == 0

    data class StreamNextResult(
        val chunk: String,
        val done: Boolean,
        val output: String,
        val latencyMs: Long,
        val timeout: Boolean,
        val error: String?,
    )

    @Serializable
    private data class StreamNextJson(
        val chunk: String = "",
        val done: Boolean = false,
        val output: String = "",
        val latency_ms: Long = 0,
        val timeout: Boolean = false,
        val error: String? = null,
    )

    @Serializable
    private data class SlotJson(
        val enabled: Boolean,
        val name: String = "",
        val model: String = "",
        val address: String = "",
        val api_key: String = "",
    )

    @Serializable
    private data class RegisterConfigJson(
        val mode: String = "auto",
        val online_hint: Int = 1,
        val remote: SlotJson,
    )

    @Serializable
    private data class StatsJson(val remote_real: Boolean = false)

    @Serializable
    private data class HybridResponseJson(
        val output: String = "",
        val source: String = "",
        val latency_ms: Long = 0,
        val from_cache: Boolean = false,
        val from_local: Boolean = false,
        val from_online: Boolean = false,
    )

    companion object {
        private val CFG_JSON = Json { ignoreUnknownKeys = true }

        /** Native.load + SDK instance 创建;任一失败返回 null(UI 侧云端档显示不可用) */
        fun createOrNull(): JnaHongyuanHybridDispatcherClient? = runCatching {
            val native = com.sun.jna.Native.load("hongyuan-sdk", HongyuanV45Native::class.java)
            val handle = native.HongyuanSDK_New(apiKey = "", baseURL = "")
            if (handle == 0L) null else JnaHongyuanHybridDispatcherClient(native, handle)
        }.getOrNull()
    }
}
