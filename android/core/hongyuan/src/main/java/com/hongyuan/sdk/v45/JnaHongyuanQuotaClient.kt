// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Hongyuan Team / Muse (灵犀) Project
//
// JnaHongyuanQuotaClient — Sprint 22 v45.15 quota.go 2 个 C-ABI JNA wrapper
//
// 覆盖:
//   - HongyuanSDK_QuotaGet (返回 JSON snapshot)
//   - HongyuanSDK_QuotaCharge (返回 Int 错误码:0=ok, 1=exceeded, 2=suspended, -1=internal)
//
// 不需要 handle(global tenant registry)。

package com.hongyuan.sdk.v45

import com.sun.jna.Pointer

class JnaHongyuanQuotaClient internal constructor(
    private val native: HongyuanV45Native,
) {

    fun get(tenantID: String): String? =
        readOwnedCString(native.HongyuanSDK_QuotaGet(tenantID))

    /**
     * @return QuotaResult.ok=true 表示成功扣费;false 表示超额/挂起/失败
     *         (语义保留:0=ok, 1=exceeded, 2=suspended, -1=internal)
     */
    data class QuotaResult(val ok: Boolean, val code: Int)

    fun charge(tenantID: String): QuotaResult {
        val code = native.HongyuanSDK_QuotaCharge(tenantID)
        return QuotaResult(ok = code == 0, code = code)
    }

    private fun readOwnedCString(p: Pointer?): String? {
        if (p == null) return null
        val s = p.getString(0, "UTF-8")
        if (native.HongyuanSDK_CStringIsOwned(p) != 0) {
            native.HongyuanSDK_FreeCString(p)
        }
        return s
    }
}