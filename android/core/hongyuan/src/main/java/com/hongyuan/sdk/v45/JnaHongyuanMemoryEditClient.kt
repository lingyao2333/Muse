// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Hongyuan Team / Muse (灵犀) Project
//
// JnaHongyuanMemoryEditClient — Sprint 24 v45.17 memory_edit.go 2 个 wrapper
//
// 覆盖:
//   - HongyuanSDK_MemoryDelete (单 string key,返回 Int 错误码)
//   - HongyuanSDK_MemoryEdit (3 string 入参,返回 Int 错误码)
//
// 不需要 handle(global key-value edit registry)。

package com.hongyuan.sdk.v45

class JnaHongyuanMemoryEditClient internal constructor(
    private val native: HongyuanV45Native,
) {

    data class EditResult(val ok: Boolean, val code: Int)

    fun delete(key: String): EditResult {
        val code = native.HongyuanSDK_MemoryDelete(key)
        return EditResult(ok = code == 0, code = code)
    }

    fun edit(key: String, value: String, provenanceJSON: String): EditResult {
        val code = native.HongyuanSDK_MemoryEdit(key, value, provenanceJSON)
        return EditResult(ok = code == 0, code = code)
    }
}