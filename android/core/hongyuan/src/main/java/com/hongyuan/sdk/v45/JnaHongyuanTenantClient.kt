// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Hongyuan Team / Muse (灵犀) Project
//
// JnaHongyuanTenantClient — Sprint 22 v45.15 tenant.go 6 个 C-ABI JNA wrapper
//
// 覆盖:
//   - Provision / Suspend / Resume / Delete / Get / List
//
// 不需要 handle(global tenant registry)。
// Provision/Suspend/Resume/Delete 返回 Int 错误码(Get/List 返回 JSON)。

package com.hongyuan.sdk.v45

import com.sun.jna.Pointer

class JnaHongyuanTenantClient internal constructor(
    private val native: HongyuanV45Native,
) {

    data class TenantResult(val ok: Boolean, val code: Int)

    fun provision(tenantID: String, planJSON: String): TenantResult {
        val code = native.HongyuanSDK_TenantProvision(tenantID, planJSON)
        return TenantResult(ok = code == 0, code = code)
    }

    fun suspend(tenantID: String): TenantResult {
        val code = native.HongyuanSDK_TenantSuspend(tenantID)
        return TenantResult(ok = code == 0, code = code)
    }

    fun resume(tenantID: String): TenantResult {
        val code = native.HongyuanSDK_TenantResume(tenantID)
        return TenantResult(ok = code == 0, code = code)
    }

    fun delete(tenantID: String): TenantResult {
        val code = native.HongyuanSDK_TenantDelete(tenantID)
        return TenantResult(ok = code == 0, code = code)
    }

    fun get(tenantID: String): String? =
        readOwnedCString(native.HongyuanSDK_TenantGet(tenantID))

    fun list(): String? =
        readOwnedCString(native.HongyuanSDK_TenantList())

    private fun readOwnedCString(p: Pointer?): String? {
        if (p == null) return null
        val s = p.getString(0, "UTF-8")
        if (native.HongyuanSDK_CStringIsOwned(p) != 0) {
            native.HongyuanSDK_FreeCString(p)
        }
        return s
    }
}