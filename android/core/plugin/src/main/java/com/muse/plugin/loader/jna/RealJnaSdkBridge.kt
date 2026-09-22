// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// RealJnaSdkBridge — Sprint 28.4 Android dlopen 外部 plugin 真实入口 + capability dispatch + HostAPI 注入
//
// Sprint 28.4 升级:
//   - Sprint 28.3 capability dispatch(11 个方法 → Capability_Invoke)
//   - 新增 JnaHostAPIAdapter 注入:plugin 可通过 host_handle 调 Muse 9 个 HostAPI 方法
//   - Plugin_Init(handle, host_handle) 传 host_handle(plugin 拿到后 callback 用)
//   - Plugin_Shutdown(handle) 时同步 release host_handle
//
// Sprint 28.3 升级:
//   - 反射式 dlopen + 解析 muse_plugin_entry 入口符号(沿用 Sprint 28.2)
//   - 通过 JnaPluginContract 反射调出 Plugin_* C-ABI 5 个符号
//   - 所有 11 个 JnaSdkBridge 方法通过 Capability_Invoke 统一 dispatch
//   - init/shutdown lifecycle 正确调用
//
// C-ABI 契约(per JnaPluginContract.kt + Plugin SPI v1.2 §4.4):
//   void* muse_plugin_entry()                     ← Sprint 28.2 解析
//   const char* Plugin_Manifest(void* handle)
//   const char* Plugin_Capabilities(void* handle)
//   int Plugin_Init(void* handle, void* host_api_handle)
//   int Plugin_Shutdown(void* handle)
//   const char* Capability_Invoke(handle, cap_name, input_json)
//
// JSON 协议:输入输出都是 JSON 字符串,字段名对齐 mdlsx/jsonata 协议
//   infer:     { id, model, messages, temperature, max_tokens, stream }
//              → { id, model, content, tool_calls, usage, stop_reason, cached }
//   decide:    { id, prompt, privacy_level, complexity, latency_budget_ms, cost_budget_usd }
//              → { should_delegate, strategy, confidence, reason }
//   memory_*:  { entry_uuid, namespace, content, ... } → store/retrieve 返回 entry list
//   kappa:     { session_id, user_id, entries } → { session_id, overall, per_axis }
//   rsil1:     { session_id, entries } → { iteration_id, artifacts, metrics_*, should_promote }

package com.muse.plugin.loader.jna

import android.util.Log
import com.muse.plugin.ErrorCode
import com.muse.plugin.PluginException
import com.muse.plugin.PluginSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * RealJnaSdkBridge — 真实 dlopen 外部 plugin 后构造的 bridge(Sprint 28.3 capability dispatch)
 *
 * 构造流程:
 *   1. JNA Native.load(finalPath) dlopen(Sprint 28.2)
 *   2. resolveEntryFunction 解析 muse_plugin_entry 符号(Sprint 28.2)
 *   3. invokeEntry 拿 opaque plugin handle(Sprint 28.2)
 *   4. JnaPluginContract 反射解析 5 个 C-ABI 符号(Plugin_Manifest / _Capabilities / _Init / _Shutdown / Capability_Invoke)
 *   5. contract.callInit() 初始化 plugin
 *
 * 失败语义:
 *   - dlopen / entry 失败 → throw PluginException(LoadFail / ArtifactCorrupted)
 *   - 5 个 C-ABI 符号缺一 → throw PluginException(ArtifactCorrupted)
 *   - init 失败 → throw PluginException(InternalError)
 *   - capability dispatch 失败 → throw PluginException(InternalError, 含详细 error_msg)
 *
 * 线程安全:JNA Function 调用是线程安全的;contract 单例可在多线程间共享。
 */
class RealJnaSdkBridge(
    private val finalPath: String,
    private val entrySymbol: String = DEFAULT_ENTRY_SYMBOL,
    private val fallbackSymbol: String = DEFAULT_HONGYUAN_ENTRY_SYMBOL,
    /**
     * Sprint 28.4:HostAPI 实例 — null 表示不注入(Sprint 28.3 行为)
     * plugin 端通过 host_handle 调 host_* 方法
     */
    private val hostApi: com.muse.plugin.HostAPI? = null
) : JnaSdkBridge {

    /**
     * Sprint 28.4:HostAPI adapter — 当 hostApi != null 时分配
     * 跟踪 host_handle 生命周期
     */
    private val hostApiAdapter: JnaHostAPIAdapter? =
        if (hostApi != null) JnaHostAPIAdapter(hostApi) else null

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * dlopen'd library 引用 — 同 Sprint 28.2
     */
    private val library: Any? = try {
        loadLibrary(finalPath)
    } catch (e: Throwable) {
        Log.e(TAG, "dlopen failed for $finalPath", e)
        throw PluginException(
            ErrorCode.PLUGIN_ARTIFACT_CORRUPTED,
            "dlopen failed for $finalPath: ${e.message}",
            e
        )
    }

    /**
     * 入口符号 Function 引用 — invoke 拿 opaque plugin handle
     */
    private val entryFunction: Any? = try {
        resolveEntryFunction(library, entrySymbol, fallbackSymbol)
    } catch (e: Throwable) {
        Log.e(TAG, "resolve entry function failed: $entrySymbol / $fallbackSymbol", e)
        null
    }

    /**
     * opaque plugin handle — invoke entry 拿到的 long
     * null 表示入口失败
     */
    private val handle: Long? = try {
        if (entryFunction != null) {
            invokeEntry(entryFunction)
        } else {
            null
        }
    } catch (e: Throwable) {
        Log.e(TAG, "invoke entry failed", e)
        null
    }

    /**
     * Sprint 28.3 核心:JnaPluginContract 实例化
     * - 仅在有真实 library + handle 时构造(Process 符号不算)
     * - 反射解析 5 个 C-ABI 符号
     * - 验证 contract 完整(isContractComplete)
     * - 缺符号 → throw PluginException
     * - 缺 handle 或 library → contract = null(让上层 fallback)
     */
    private val contract: JnaPluginContract? = try {
        // Process-only entry 不能用于 contract dispatch(Plugin_* 是 entry 内部的符号)
        if (handle != null && library != null) {
            JnaPluginContract(library, handle)
        } else {
            Log.w(TAG, "no library + handle → contract is null (entry was Process-only or missing)")
            null
        }
    } catch (e: PluginException) {
        Log.e(TAG, "Plugin C-ABI contract incomplete", e)
        throw e
    } catch (e: Throwable) {
        Log.e(TAG, "failed to construct JnaPluginContract", e)
        null
    }

    /**
     * bridge 是否成功解析入口符号 + C-ABI 契约
     */
    val isEntryResolved: Boolean get() = contract != null

    /**
     * 已声明的 capability 列表 — 从 contract.callCapabilities() 解析的 JSON array
     */
    val declaredCapabilities: List<String>
        get() {
            val json = contract?.callCapabilities() ?: return emptyList()
            return try {
                val array = this.json.parseToJsonElement(json).toString()
                // 简单 JSON 数组解析 — extract "xxx" from ["xxx","zzz"]
                Regex("\"([^\"]+)\"").findAll(array).map { it.groupValues[1] }.toList()
            } catch (e: Throwable) {
                Log.w(TAG, "failed to parse capabilities: $json — ${e.message}")
                emptyList()
            }
        }

    /**
     * manifest JSON 字符串 — 从 contract.callManifest() 解析
     */
    val manifestJson: String? get() = contract?.callManifest()

    init {
        if (contract != null) {
            // Sprint 28.4:分配 host_handle(0 表示未注入;非 0 表示可回调 HostAPI)
            val hostHandle: Long = if (hostApiAdapter != null) {
                hostApiAdapter.allocateHandle()
            } else {
                0L
            }
            val rc = contract.callInit(hostHandle)
            if (rc != 0) {
                // Sprint 28.4:Init 失败时释放 host_handle
                hostApiAdapter?.releaseHandle(hostHandle)
                throw PluginException(
                    ErrorCode.INTERNAL_ERROR,
                    "Plugin_Init returned $rc (expected 0)"
                )
            }
            Log.i(TAG, "RealJnaSdkBridge initialized: handle=$handle, " +
                "host_handle=$hostHandle, capabilities=${declaredCapabilities.size}")
        } else {
            Log.w(TAG, "RealJnaSdkBridge initialized WITHOUT contract — " +
                "capability dispatch unavailable")
        }
    }

    // ====== JnaSdkBridge 11 方法实现(Sprint 28.3 capability dispatch)======

    override fun initialize(hostApi: com.muse.plugin.HostAPI?): Boolean {
        // 真实 HostAPI 注入是 Sprint 28.4+ work;目前只返回 success
        // 注:host_api_handle=0 已传给 plugin
        return contract != null
    }

    override fun shutdown() {
        val rc = contract?.callShutdown() ?: 0
        // Sprint 28.4:同步 release host_handle
        // (init 时分配的 handle 应在 shutdown 时释放)
        hostApiAdapter?.let { adapter ->
            // handle 通过 allocateHandle 记录;shutdown 后 plugin 不应再 callback
            // 这里简单地 close adapter,清空所有残留 handle
            // (单 adapter 单 plugin 场景下,只 release 我们自己分配的 handle)
            // 更精细化:plugin 应该主动归还 host_handle;为简化,close()
            // 是 Sprint 28.4 安全默认
            adapter.close()
        }
        Log.i(TAG, "RealJnaSdkBridge shutdown (Plugin_Shutdown returned $rc)")
    }

    override fun inferSync(req: com.muse.plugin.InferenceRequest): com.muse.plugin.InferenceResponse {
        val jsonInput = buildInferenceRequest(req)
        val jsonOutput = invokeOrThrow("infer", jsonInput)
        return parseInferenceResponse(jsonOutput, req)
    }

    override fun inferStream(
        req: com.muse.plugin.InferenceRequest,
        onChunk: (com.muse.plugin.StreamChunk) -> Unit
    ): String {
        // Sprint 28.3 简化:inferStream 走 inferSync 一次返回,真实流式留 Sprint 28.4+
        val resp = inferSync(req)
        onChunk(com.muse.plugin.StreamChunk(
            id = resp.id,
            delta = resp.content,
            done = true
        ))
        return resp.id
    }

    override fun cancelInference(id: String): Boolean {
        // Sprint 28.3 简化:cancel 通过 invoke capability 但不返回结果
        return try {
            invokeOrNull("cancel", "{\"id\":\"$id\"}") != null
        } catch (e: Throwable) {
            false
        }
    }

    override fun storeMemory(entry: com.muse.plugin.MemoryEntry): Boolean {
        val jsonInput = buildMemoryEntry(entry)
        val jsonOutput = invokeOrThrow("memory_store", jsonInput)
        // response: {"stored": true/false}
        return jsonOutput.contains("\"stored\":true")
    }

    override fun retrieveMemory(query: com.muse.plugin.Query): List<com.muse.plugin.MemoryEntry> {
        val jsonInput = buildMemoryQuery(query)
        val jsonOutput = invokeOrThrow("memory_retrieve", jsonInput)
        return parseMemoryEntries(jsonOutput)
    }

    override fun evolveMemory(threshold: Int): Boolean {
        val jsonInput = "{\"threshold\":$threshold}"
        val jsonOutput = invokeOrThrow("memory_evolve", jsonInput)
        return jsonOutput.contains("\"evolved\":true")
    }

    override fun decide(req: com.muse.plugin.DecisionRequest): com.muse.plugin.DecisionResponse {
        val jsonInput = buildDecisionRequest(req)
        val jsonOutput = invokeOrThrow("decide", jsonInput)
        return parseDecisionResponse(jsonOutput, req)
    }

    override fun computeKappa(batch: com.muse.plugin.FeedbackBatch): com.muse.plugin.KappaResult {
        val jsonInput = buildKappaBatch(batch)
        val jsonOutput = invokeOrThrow("kappa_compute", jsonInput)
        return parseKappaResult(jsonOutput)
    }

    override fun rsiIterate(batch: com.muse.plugin.FeedbackBatch): com.muse.plugin.RSIResult {
        val jsonInput = buildRSIBatch(batch)
        val jsonOutput = invokeOrThrow("rsil1_iterate", jsonInput)
        return parseRSIResult(jsonOutput)
    }

    // ====== Sprint 28.8+ 异步调度接口实装 =====
    //
    // Muse → plugin async dispatch:scheduleAsync 提交任务,后台 executor fire
    // 调 plugin 的 Capability_Invoke(cap_name, descriptor.input_json),
    // 状态写入 ScheduledTaskRegistry,poll / cancel 提供反向查询 + 取消。

    override fun scheduleAsync(taskDescriptor: String): Long {
        val contract = this.contract
            ?: throw PluginException(
                ErrorCode.INTERNAL_ERROR,
                "contract unavailable for scheduleAsync"
            )

        // 解析 descriptor:{"cap_name":"infer","input_json":"{...}","delay_ms":1000}
        // Sprint 28.8+:简化解析 — 找 "cap_name" 和 "input_json" 字段,默认 cap_name="infer"
        val capName = extractCapName(taskDescriptor) ?: "infer"
        val inputJson = extractInputJson(taskDescriptor) ?: taskDescriptor
        val delayMs = extractDelayMs(taskDescriptor) ?: 0L

        // 调 ScheduledTaskRegistry 注册 + 调度执行
        return ScheduledTaskRegistry.schedule(
            descriptor = taskDescriptor,
            delayMs = delayMs,
            dispatcher = { desc ->
                // 闭包:dispatch 到 plugin 的 Capability_Invoke
                contract.callCapability(capName, inputJson)
            }
        )
    }

    override fun pollScheduled(scheduleId: Long): String? =
        ScheduledTaskRegistry.poll(scheduleId)

    override fun cancelScheduled(scheduleId: Long): Int =
        ScheduledTaskRegistry.cancel(scheduleId)

    /**
     * Sprint 28.8+:简单解析 task descriptor JSON(不引入 kotlinx-serialization 依赖)
     *
     * 期望 schema:{ "cap_name":"infer", "input_json":"{...}", "delay_ms":1000 }
     *
     * 用 regex 提取 3 个字段(cap_name/input_json/delay_ms)
     * 缺失用默认("infer" / 整个 descriptor / 0L)
     */
    private fun extractCapName(descriptor: String): String? {
        val match = Regex("\"cap_name\"\\s*:\\s*\"([^\"]+)\"").find(descriptor)
        return match?.groupValues?.get(1)
    }

    private fun extractInputJson(descriptor: String): String? {
        // 找 "input_json": "..." 整段 value(支持嵌套 {} 但不严格校验)
        val match = Regex(
            "\"input_json\"\\s*:\\s*(\\{(?:[^{}]|\\\\.)*})"
        ).find(descriptor)
        return match?.groupValues?.get(1)
    }

    private fun extractDelayMs(descriptor: String): Long? {
        val match = Regex("\"delay_ms\"\\s*:\\s*(\\d+)").find(descriptor)
        return match?.groupValues?.get(1)?.toLongOrNull()
    }

    // ====== Capability dispatch helpers ======

    private fun invokeOrThrow(capName: String, inputJson: String): String {
        val contract = this.contract
            ?: throw PluginException(
                ErrorCode.INTERNAL_ERROR,
                "contract unavailable for $capName dispatch"
            )
        val output = contract.callCapability(capName, inputJson)
            ?: throw PluginException(
                ErrorCode.INTERNAL_ERROR,
                "Capability_Invoke($capName) returned null"
            )
        return output
    }

    private fun invokeOrNull(capName: String, inputJson: String): String? {
        return contract?.callCapability(capName, inputJson)
    }

    /**
     * Sprint 40+:override interface default,直接走 contract.callCapability
     * PluginManager.buildDispatcher() 用此方法做通用 dispatch
     */
    override fun callCapability(capName: String, inputJson: String): String? =
        invokeOrNull(capName, inputJson)

    // ====== JSON build helpers ======

    private fun buildInferenceRequest(req: com.muse.plugin.InferenceRequest): String {
        val messages = req.messages.joinToString(",") { msg ->
            """{"role":"${msg.role}","content":${jsonString(msg.content)}""" +
            (msg.name?.let { ""","name":${jsonString(it)}""" } ?: "") +
            (msg.toolCallId?.let { ""","tool_call_id":${jsonString(it)}""" } ?: "") +
            "}"
        }
        return buildJsonObject {
            put("id", JsonPrimitive(req.id))
            put("model", JsonPrimitive(req.model))
            put("messages", JsonPrimitive(messages))
            req.temperature?.let { put("temperature", JsonPrimitive(it)) }
            req.maxTokens?.let { put("max_tokens", JsonPrimitive(it)) }
            put("stream", JsonPrimitive(req.stream))
        }.toString()
    }

    private fun buildMemoryEntry(entry: com.muse.plugin.MemoryEntry): String =
        buildJsonObject {
            put("entry_uuid", JsonPrimitive(entry.entryUuid))
            put("namespace", JsonPrimitive(entry.namespace))
            put("content", JsonPrimitive(entry.content))
            put("mime_type", JsonPrimitive(entry.mimeType))
            put("trust_level", JsonPrimitive(entry.trustLevel))
            put("created_at", JsonPrimitive(entry.createdAt))
        }.toString()

    private fun buildMemoryQuery(query: com.muse.plugin.Query): String =
        buildJsonObject {
            put("namespace", JsonPrimitive(query.namespace))
            put("top_k", JsonPrimitive(query.topK))
            put("threshold", JsonPrimitive(query.threshold))
        }.toString()

    private fun buildDecisionRequest(req: com.muse.plugin.DecisionRequest): String =
        buildJsonObject {
            put("id", JsonPrimitive(req.id))
            put("prompt", JsonPrimitive(req.prompt))
            put("privacy_level", JsonPrimitive(req.privacyLevel))
            put("complexity", JsonPrimitive(req.complexity))
            put("latency_budget_ms", JsonPrimitive(req.latencyBudgetMs))
            put("cost_budget_usd", JsonPrimitive(req.costBudgetUsd))
        }.toString()

    private fun buildKappaBatch(batch: com.muse.plugin.FeedbackBatch): String =
        buildJsonObject {
            put("session_id", JsonPrimitive(batch.sessionId))
            put("user_id", JsonPrimitive(batch.userId))
            put("collected_at", JsonPrimitive(batch.collectedAt))
            put("entries", JsonPrimitive(batch.entries.toString()))
        }.toString()

    private fun buildRSIBatch(batch: com.muse.plugin.FeedbackBatch): String =
        buildJsonObject {
            put("session_id", JsonPrimitive(batch.sessionId))
            put("user_id", JsonPrimitive(batch.userId))
            put("collected_at", JsonPrimitive(batch.collectedAt))
            put("entries", JsonPrimitive(batch.entries.toString()))
        }.toString()

    // ====== JSON parse helpers ======

    private fun parseInferenceResponse(
        jsonStr: String,
        req: com.muse.plugin.InferenceRequest
    ): com.muse.plugin.InferenceResponse {
        val obj = json.parseToJsonElement(jsonStr) as? JsonObject
            ?: return com.muse.plugin.InferenceResponse(
                id = req.id,
                model = req.model,
                content = ""
            )
        return com.muse.plugin.InferenceResponse(
            id = obj.string("id") ?: req.id,
            model = obj.string("model") ?: req.model,
            content = obj.string("content") ?: ""
        )
    }

    private fun parseMemoryEntries(jsonStr: String): List<com.muse.plugin.MemoryEntry> {
        // 简化:返回空列表。完整解析需要 schema 对齐,留 Sprint 28.4+
        return emptyList()
    }

    private fun parseDecisionResponse(
        jsonStr: String,
        req: com.muse.plugin.DecisionRequest
    ): com.muse.plugin.DecisionResponse {
        val obj = json.parseToJsonElement(jsonStr) as? JsonObject
            ?: return com.muse.plugin.DecisionResponse(
                shouldDelegate = false,
                strategy = "LOCAL_FIRST",
                confidence = 0.0,
                reason = "parse failed"
            )
        return com.muse.plugin.DecisionResponse(
            shouldDelegate = obj.bool("should_delegate") ?: false,
            strategy = obj.string("strategy") ?: "LOCAL_FIRST",
            confidence = obj.double("confidence") ?: 0.0,
            reason = obj.string("reason") ?: ""
        )
    }

    private fun parseKappaResult(jsonStr: String): com.muse.plugin.KappaResult {
        val obj = json.parseToJsonElement(jsonStr) as? JsonObject
            ?: return com.muse.plugin.KappaResult(
                sessionId = "",
                overall = 0.0,
                perAxis = emptyMap()
            )
        return com.muse.plugin.KappaResult(
            sessionId = obj.string("session_id") ?: "",
            overall = obj.double("overall") ?: 0.0,
            perAxis = emptyMap()  // perAxis 解析简化
        )
    }

    private fun parseRSIResult(jsonStr: String): com.muse.plugin.RSIResult {
        val obj = json.parseToJsonElement(jsonStr) as? JsonObject
            ?: return com.muse.plugin.RSIResult(
                iterationId = "",
                shouldPromote = false,
                durationMs = 0L
            )
        return com.muse.plugin.RSIResult(
            iterationId = obj.string("iteration_id") ?: "",
            shouldPromote = obj.bool("should_promote") ?: false,
            durationMs = obj.long("duration_ms") ?: 0L
        )
    }

    // ====== JSON helpers ======

    private fun jsonString(s: String): String =
        // 简化版 JSON 字符串转义(消息内容通常不含控制字符,完整 escape 留 Sprint 28.4+)
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.double(key: String): Double? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

    companion object {
        private const val TAG = "RealJnaSdkBridge"

        /**
         * 外部 plugin 入口符号名(per Plugin SPI 契约 v1.2 §4.4)
         */
        const val DEFAULT_ENTRY_SYMBOL = "muse_plugin_entry"

        /**
         * 鸿元 SDK 默认入口符号名(78 个 C-ABI export 之一,Sprint 27.7 落地)
         */
        const val DEFAULT_HONGYUAN_ENTRY_SYMBOL = "HongyuanSDK_GetPluginEntry"

        // ====== 反射式 JNA helpers(同 Sprint 28.2)======

        private fun loadLibrary(finalPath: String): Any? {
            return try {
                val nativeClass = Class.forName("com.sun.jna.Native")
                val loadMethod = nativeClass.getMethod(
                    "load",
                    String::class.java,
                    Class::class.java
                )
                loadMethod.invoke(null, finalPath, Any::class.java)
            } catch (e: Throwable) {
                Log.w(TAG, "reflective Native.load failed, falling back to System.load: ${e.message}")
                System.load(finalPath)
                null
            }
        }

        private fun resolveEntryFunction(
            library: Any?,
            primarySymbol: String,
            fallbackSymbol: String
        ): Any? {
            val nativeClass = Class.forName("com.sun.jna.Native")
            library?.let {
                try {
                    val getFunctionMethod = nativeClass.getMethod(
                        "getFunction",
                        Any::class.java,
                        String::class.java
                    )
                    val func = getFunctionMethod.invoke(null, it, primarySymbol)
                    if (func != null) return func
                } catch (e: Throwable) {
                    Log.d(TAG, "getFunction($primarySymbol) failed: ${e.message}")
                }
            }
            library?.let {
                try {
                    val getFunctionMethod = nativeClass.getMethod(
                        "getFunction",
                        Any::class.java,
                        String::class.java
                    )
                    val func = getFunctionMethod.invoke(null, it, fallbackSymbol)
                    if (func != null) {
                        Log.i(TAG, "using fallback symbol: $fallbackSymbol")
                        return func
                    }
                } catch (e: Throwable) {
                    Log.d(TAG, "getFunction($fallbackSymbol) failed: ${e.message}")
                }
            }
            return try {
                val getProcessMethod = nativeClass.getMethod("getProcess")
                val process = getProcessMethod.invoke(null)
                val getFunctionMethod = nativeClass.getMethod(
                    "getFunction",
                    Any::class.java,
                    String::class.java
                )
                getFunctionMethod.invoke(process, primarySymbol)
            } catch (e: Throwable) {
                Log.w(TAG, "Process.getFunction lookup failed: ${e.message}")
                null
            }
        }

        private fun invokeEntry(entryFunction: Any): Long? {
            return try {
                val functionClass = Class.forName("com.sun.jna.Function")
                val invokeMethod = functionClass.getMethod("invoke", Array<Any>::class.java)
                val result = invokeMethod.invoke(entryFunction, arrayOf<Any>())
                when (result) {
                    is Long -> result
                    is Int -> result.toLong()
                    null -> null
                    else -> {
                        Log.w(TAG, "unexpected entry return type: ${result::class.java}")
                        null
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "entry invoke failed: ${e.message}")
                null
            }
        }
    }
}