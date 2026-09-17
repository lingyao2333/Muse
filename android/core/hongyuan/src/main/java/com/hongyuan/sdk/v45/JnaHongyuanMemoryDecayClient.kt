// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Hongyuan Team / Muse (灵犀) Project
//
// JnaHongyuanMemoryDecayClient — Sprint 22 v45.13 memory_decay.go 4 个 C-ABI JNA wrapper
//
// 覆盖:
//   - HongyuanSDK_DecayConfigure / DecayApply / DecaySweep / DecayStats
//
// DecayApply 和 DecayStats 无 JSON 入参(走 handle 拿当前状态)。

package com.hongyuan.sdk.v45

import com.sun.jna.Pointer

class JnaHongyuanMemoryDecayClient internal constructor(
    private val native: HongyuanV45Native,
    private val handle: Long,
) {

    fun configure(configJSON: String): String? =
        readOwnedCString(native.HongyuanSDK_DecayConfigure(handle, configJSON))

    fun apply(): String? =
        readOwnedCString(native.HongyuanSDK_DecayApply(handle))

    fun sweep(sweepJSON: String): String? =
        readOwnedCString(native.HongyuanSDK_DecaySweep(handle, sweepJSON))

    fun stats(): String? =
        readOwnedCString(native.HongyuanSDK_DecayStats(handle))

    private fun readOwnedCString(p: Pointer?): String? {
        if (p == null) return null
        val s = p.getString(0, "UTF-8")
        if (native.HongyuanSDK_CStringIsOwned(p) != 0) {
            native.HongyuanSDK_FreeCString(p)
        }
        return s
    }
}