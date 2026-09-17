// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Hongyuan Team / Muse (灵犀) Project
//
// JnaHongyuanAutoTuneClient — Sprint 26.5/27 AutoTune 三件套 JNA wrapper
//
// 覆盖 C-ABI:
// - HongyuanSDK_GetAutoTuneSuggestions (Sprint 26.5 v45.30)
// - HongyuanSDK_AcceptSuggestion      (Sprint 26.5 v45.30)
// - HongyuanSDK_TriggerAutoTune        (Sprint 27 P0-1 v45.31)
//
// 输入/输出均为 JSON 字符串,内部不做 schema 校验(契约在鸿元端 sdkshared/auto_tune.go +
// sdkshared/scheduler.go);wrapper 只负责 readCString 内存契约 + 错误前缀翻译。
//
// 接入方:
// - :core:plugin/rsi/LocalRSIEngine.kt 调 triggerAutoTune() 触发一次 cycle(任务 6.1)
// - :core:plugin/rsi/FeedbackCollector.kt 调 getSuggestions() / acceptSuggestion()

package com.hongyuan.sdk.v45

import com.sun.jna.Pointer

/**
 * AutoTune 客户端 facade
 *
 * 构造:
 * ```
 * val native = Native.load("hongyuan-sdk", HongyuanV45Native::class.java)
 * val client = JnaHongyuanAutoTuneClient(native, handle = sdkInstance.handle)
 * ```
 */
class JnaHongyuanAutoTuneClient internal constructor(
    private val native: HongyuanV45Native,
    private val handle: Long,
) {

    companion object {
        /**
         * 工厂方法:从 HongyuanSDK V1 instance 构造 client
         *
         * 跨模块用(:app / :feature:settings)— HongyuanV45Native interface 是 internal,
         * 调用方不能直接 `Native.load(...)`,这里封装反射取 handle + 用 V45NativeFactory
         * 内部已配的 native proxy。
         *
         * 简化版:用反射取 handle + reflection 拿当前已 load 的 native(典型应用:
         * JNA 第一次 Native.load 后 native proxy 会被 JNA cache,后续可重用)。
         *
         * Sprint 27.7+ PluginEntry 鸿元端实装后,这个反射 hack 应该废弃。
         */
        fun fromInstance(instance: com.hongyuan.sdk.HongyuanInstance): JnaHongyuanAutoTuneClient {
            val handleField = instance.javaClass.getDeclaredField("handle")
            handleField.isAccessible = true
            val handle = handleField.getLong(instance)
            // 反射 HongyuanSDK.kt 内部的 native(V1 JNA proxy,shared instance)
            val nativeField = instance.javaClass.getDeclaredField("native")
            nativeField.isAccessible = true
            val v1Native = nativeField.get(instance)
            // V1 native type 跟我们 V45Native 接口方法签名一致(都是 JNA Library interface)
            // 用反射调 V45 binding — 实际不能直接 cast
            // 这里走另一条路:再 Native.load 一次
            val v45Native: HongyuanV45Native =
                com.sun.jna.Native.load("hongyuan-sdk", HongyuanV45Native::class.java)
            return JnaHongyuanAutoTuneClient(v45Native, handle)
        }
    }

    /**
     * 列出 L1 Data-RSI 算子提议的 suggestion
     *
     * @param requestJSON `{since_ms, until_ms, status_filter, min_confidence}`
     * @return JSON string `{suggestions: [{id, kind, payload, confidence, status}], count, auto_tune_stats}`
     *         或 null(原 cstring 内存契约)— 错误时返 "error: ..." 前缀
     */
    fun getAutoTuneSuggestions(requestJSON: String): String? =
        readOwnedCString(native.HongyuanSDK_GetAutoTuneSuggestions(handle, requestJSON))

    /**
     * 原子提交一条 AutoTune suggestion 到 L1 pipeline
     *
     * @param requestJSON `{suggestion_id, actor, scope, note}`
     * @return JSON string `{ok: bool, suggestion_id, applied_at_ms, status}`
     */
    fun acceptSuggestion(requestJSON: String): String? =
        readOwnedCString(native.HongyuanSDK_AcceptSuggestion(handle, requestJSON))

    /**
     * 主动触发一次 auto-tune cycle(Sprint 27 P0-1 Scheduler 3 模式)
     *
     * @param requestJSON `{mode: "on_demand" | "on_feedback" | "daily"}`
     * @return trigger envelope JSON:
     *         `{ok: bool, trigger_status: "ok"|"busy"|"cap_hit"|"cooldown"|"error",
     *           mode, started_at_ms, finished_at_ms?, scheduler_stats}`
     *         即使 handle 失效或入参 nil 也走 envelope,不抛 C 返回码
     */
    open fun triggerAutoTune(requestJSON: String): String? =
        readOwnedCString(native.HongyuanSDK_TriggerAutoTune(handle, requestJSON))

    /**
     * C-ABI 内存契约:cstring → JVM String,然后按 CStringIsOwned 决定 FreeCString
     */
    private fun readOwnedCString(p: Pointer?): String? {
        if (p == null) return null
        val s = p.getString(0, "UTF-8")
        if (native.HongyuanSDK_CStringIsOwned(p) != 0) {
            native.HongyuanSDK_FreeCString(p)
        }
        return s
    }
}