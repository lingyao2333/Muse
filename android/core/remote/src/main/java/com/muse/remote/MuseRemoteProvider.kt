// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseRemoteProvider — 鸿元 HybridDispatcher remote Provider 实现
//
// 短期:stub(Phase M4 MuseCloud HTTP 实装后接真接口)
// 中期:接 MuseCloud `/api/v1/chat` endpoint(OpenAI 兼容)
// 长期:接用户第三方 AI(豆包/文心/OpenAI)— 但仅在用户启用"云端推理"时
//
// 法规约束(必须做):
// - PRIVATE persona 永远不走 remote(强制本地)
// - 每次调用审计日志(QuotaGet/QuotaCharge)
// - 用户必须开启"云端推理"开关才能用
//
// 详细缺口见 docs/Hongyuan-CABI-gaps.md 缺口 6(AgentRunWithTools)

package com.muse.remote

import com.muse.protocol.HybridResponse
import com.muse.protocol.hongyuan.HongyuanHybridProvider
import com.muse.protocol.hongyuan.HybridRequest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 鸿元 remote provider — Muse 端实现
 *
 * 当前 stub:Phase M4 MuseCloud HTTP 实装后接 MuseCloudApiClient
 */
@Singleton
class MuseRemoteProvider @Inject constructor() : HongyuanHybridProvider {

    override fun name(): String = "muse-remote-musecloud"

    override fun available(): Boolean = false  // Phase M4 后改为 true

    override suspend fun complete(request: HybridRequest): HybridResponse? {
        // Phase M4 实现:
        //   1) 检查 user 启用"云端推理"开关(PrivacySettings.cloudReasoningEnabled)
        //   2) 检查 persona.isPrivate == false(强制本地)
        //   3) HTTP POST MuseCloud `/api/v1/chat` with bearer token
        //   4) 解析响应 → HybridResponse(source="remote", fromOnline=true)
        // 短期:返回 null 表示"此 provider 不可用",鸿元 dispatcher 降级
        return null
    }
}
