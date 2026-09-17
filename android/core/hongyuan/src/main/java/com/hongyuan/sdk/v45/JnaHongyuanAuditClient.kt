// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Hongyuan Team / Muse (灵犀) Project
//
// JnaHongyuanAuditClient — Sprint 22 v45.15 audit.go 1 个 C-ABI JNA wrapper
//
// 覆盖:
//   - HongyuanSDK_AuditQuery (4 string + 1 int 入参,返回 JSON array)
//
// 不需要 handle(global audit log)。

package com.hongyuan.sdk.v45

import com.sun.jna.Pointer

class JnaHongyuanAuditClient internal constructor(
    private val native: HongyuanV45Native,
) {

    fun query(
        tenantID: String,
        actor: String,
        sinceISO: String,
        untilISO: String,
        limit: Int,
    ): String? =
        readOwnedCString(native.HongyuanSDK_AuditQuery(tenantID, actor, sinceISO, untilISO, limit))

    private fun readOwnedCString(p: Pointer?): String? {
        if (p == null) return null
        val s = p.getString(0, "UTF-8")
        if (native.HongyuanSDK_CStringIsOwned(p) != 0) {
            native.HongyuanSDK_FreeCString(p)
        }
        return s
    }
}