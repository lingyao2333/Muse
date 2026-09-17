// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Hongyuan Team / Muse (灵犀) Project
//
// JnaHongyuanPredicateClient — Sprint 25 v45.18 memory_predicate.go 1 个 wrapper
//
// 覆盖:
//   - HongyuanSDK_PredicateEvaluate (2 个 string: predicatesJSON, ruleJSON,返回 JSON)

package com.hongyuan.sdk.v45

import com.sun.jna.Pointer

class JnaHongyuanPredicateClient internal constructor(
    private val native: HongyuanV45Native,
    private val handle: Long,
) {

    fun evaluate(predicatesJSON: String, ruleJSON: String): String? =
        readOwnedCString(native.HongyuanSDK_PredicateEvaluate(handle, predicatesJSON, ruleJSON))

    private fun readOwnedCString(p: Pointer?): String? {
        if (p == null) return null
        val s = p.getString(0, "UTF-8")
        if (native.HongyuanSDK_CStringIsOwned(p) != 0) {
            native.HongyuanSDK_FreeCString(p)
        }
        return s
    }
}