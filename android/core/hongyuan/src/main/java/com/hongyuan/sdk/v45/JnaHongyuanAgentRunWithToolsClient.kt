// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Hongyuan Team / Muse (灵犀) Project
//
// JnaHongyuanAgentRunWithToolsClient — Sprint 23 v45.16 agent_run_with_tools.go 1 个 C-ABI wrapper
//
// 覆盖:
//   - HongyuanSDK_AgentRunWithTools (单 JSON 参,多步 tool-calling agent run)
//
// 输入 JSON:{agent_id, query, tools[], max_steps, timeout_sec}
// 返回 JSON:{steps[{thought, action, observation}], final_response, tool_calls_count, total_ms}

package com.hongyuan.sdk.v45

import com.sun.jna.Pointer

class JnaHongyuanAgentRunWithToolsClient internal constructor(
    private val native: HongyuanV45Native,
    private val handle: Long,
) {

    fun runWithTools(requestJSON: String): String? =
        readOwnedCString(native.HongyuanSDK_AgentRunWithTools(handle, requestJSON))

    private fun readOwnedCString(p: Pointer?): String? {
        if (p == null) return null
        val s = p.getString(0, "UTF-8")
        if (native.HongyuanSDK_CStringIsOwned(p) != 0) {
            native.HongyuanSDK_FreeCString(p)
        }
        return s
    }
}