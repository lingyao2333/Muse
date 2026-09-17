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