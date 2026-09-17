// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Hongyuan Team / Muse (灵犀) Project
//
// JnaHongyuanDualModelExtrasClient — Sprint 22-23 dual_model.go + hybrid.go + memory.go 8 个补 binding
//
// 覆盖 (之前漏接的 8 个):
//   - DualModelDelegateWithStrategy       (单 JSON 参)
//   - DualModelGetHandoffStrategyMetrics  (无参)
//   - DualModelResetHandoffStrategyMetrics (无参)
//   - DualModelConfigure                 (单 JSON 参)
//   - DualModelStream                    (单 JSON 参)
//   - GetHybridDispatcherStats           (无参)
//   - UnregisterHybridDispatcher         (无参,返回 Int 0/1)
//   - MemoryGetByID                      (单 string entryID)
//
// 与 JnaHongyuanDualModelClient(decide) 和 JnaHongyuanMemoryBackend(storeEntry/retrieveByQuery/...)
// 是平行 wrapper,用于不通过 HongyuanDualModelClient / HongyuanMemoryBackend protocol 接口的
// 高级操作(直接 JSON-in / JSON-out)。

package com.hongyuan.sdk.v45

import com.sun.jna.Pointer

class JnaHongyuanDualModelExtrasClient internal constructor(
    private val native: HongyuanV45Native,
    private val handle: Long,
) {

    // ============ DualModel (5) ============

    /** DualModelDelegateWithStrategy:同 decide 但 caller 指定策略 */
    fun delegateWithStrategy(inputJSON: String): String? =
        readOwnedCString(native.HongyuanSDK_DualModelDelegateWithStrategy(handle, inputJSON))

    /** DualModelGetHandoffStrategyMetrics:无参,取 handoff 路由 metrics JSON */
    fun getHandoffStrategyMetrics(): String? =
        readOwnedCString(native.HongyuanSDK_DualModelGetHandoffStrategyMetrics(handle))

    /** DualModelResetHandoffStrategyMetrics:无参,清零 metrics */
    fun resetHandoffStrategyMetrics(): String? =
        readOwnedCString(native.HongyuanSDK_DualModelResetHandoffStrategyMetrics(handle))

    /** DualModelConfigure:单 JSON 参 {policy, fallback_chain, mode} */
    fun configure(configJSON: String): String? =
        readOwnedCString(native.HongyuanSDK_DualModelConfigure(handle, configJSON))

    /** DualModelStream:流式决策 */
    fun stream(inputJSON: String): String? =
        readOwnedCString(native.HongyuanSDK_DualModelStream(handle, inputJSON))

    // ============ Hybrid (2) ============

    /** GetHybridDispatcherStats:dispatcher 路由统计 */
    fun getHybridDispatcherStats(): String? =
        readOwnedCString(native.HongyuanSDK_GetHybridDispatcherStats(handle))

    /** UnregisterHybridDispatcher:反注册 dispatcher (返回 0=ok / 1=not_registered) */
    fun unregisterHybridDispatcher(): Int =
        native.HongyuanSDK_UnregisterHybridDispatcher(handle)

    // ============ Memory (1) ============

    /** MemoryGetByID:按 entryID 查单条 */
    fun memoryGetByID(entryID: String): String? =
        readOwnedCString(native.HongyuanSDK_MemoryGetByID(handle, entryID))

    private fun readOwnedCString(p: Pointer?): String? {
        if (p == null) return null
        val s = p.getString(0, "UTF-8")
        if (native.HongyuanSDK_CStringIsOwned(p) != 0) {
            native.HongyuanSDK_FreeCString(p)
        }
        return s
    }
}