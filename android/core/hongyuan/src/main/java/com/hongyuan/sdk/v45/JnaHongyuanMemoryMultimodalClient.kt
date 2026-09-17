// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Hongyuan Team / Muse (灵犀) Project
//
// JnaHongyuanMemoryMultimodalClient — Sprint 23 v45.16 memory_multimodal.go 2 个 wrapper
//
// 覆盖:
//   - HongyuanSDK_MemoryStoreMultimodal (单 JSON 参,存多模态 entry)
//   - HongyuanSDK_MemoryGetMultimodal (单 string entryID,取多模态内容)

package com.hongyuan.sdk.v45

import com.sun.jna.Pointer

class JnaHongyuanMemoryMultimodalClient internal constructor(
    private val native: HongyuanV45Native,
    private val handle: Long,
) {

    fun store(multimodalJSON: String): String? =
        readOwnedCString(native.HongyuanSDK_MemoryStoreMultimodal(handle, multimodalJSON))

    fun get(entryID: String): String? =
        readOwnedCString(native.HongyuanSDK_MemoryGetMultimodal(handle, entryID))

    private fun readOwnedCString(p: Pointer?): String? {
        if (p == null) return null
        val s = p.getString(0, "UTF-8")
        if (native.HongyuanSDK_CStringIsOwned(p) != 0) {
            native.HongyuanSDK_FreeCString(p)
        }
        return s
    }
}