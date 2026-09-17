// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Hongyuan Team / Muse (灵犀) Project
//
// JnaHongyuanMemoryLinkClient — Sprint 22 v45.13 memory_links.go 4 个 C-ABI JNA wrapper
//
// 覆盖:
//   - HongyuanSDK_MemoryAddLink / GetLinks / GetReverseLinks / RemoveLink
//
// 输入/输出均为 JSON 字符串或简单 string,内部 readOwnedCString 内存契约。

package com.hongyuan.sdk.v45

import com.sun.jna.Pointer

class JnaHongyuanMemoryLinkClient internal constructor(
    private val native: HongyuanV45Native,
    private val handle: Long,
) {

    fun addLink(linkJSON: String): String? =
        readOwnedCString(native.HongyuanSDK_MemoryAddLink(handle, linkJSON))

    fun getLinks(entryID: String): String? =
        readOwnedCString(native.HongyuanSDK_MemoryGetLinks(handle, entryID))

    fun getReverseLinks(entryID: String): String? =
        readOwnedCString(native.HongyuanSDK_MemoryGetReverseLinks(handle, entryID))

    fun removeLink(sourceID: String, targetID: String, linkType: String): String? =
        readOwnedCString(native.HongyuanSDK_MemoryRemoveLink(handle, sourceID, targetID, linkType))

    private fun readOwnedCString(p: Pointer?): String? {
        if (p == null) return null
        val s = p.getString(0, "UTF-8")
        if (native.HongyuanSDK_CStringIsOwned(p) != 0) {
            native.HongyuanSDK_FreeCString(p)
        }
        return s
    }
}