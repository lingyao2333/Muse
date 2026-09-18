// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// CloudPathBackend — 云端推理(Phase C 占位,M4 muse-cloud 实现)
//
// Phase C 行为:isAvailable = false;Infer 抛 NotImplementedError
// 避免"看似可用实际跳到 mock"的假阳性
//
// M4 实现路线(详见 MuseCloud/docs/INTEGRATION_MUSE.md):
//   1. JWT 注入(从 MuseCloud /api/v1/auth/login 拿 access_token)
//   2. POST {muse-cloud}/api/v1/metering/record (先记账)
//   3. POST 第三方 LLM API(走 muse-cloud relay)
//   4. POST {muse-cloud}/api/v1/metering/record 收尾

package com.muse.inference

import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CloudPathBackend @Inject constructor() : InferenceBackend {

    override val path: InferencePath = InferencePath.CLOUD_PATH

    /**
     * Phase C:Cloud path 未实现,isAvailable = false(Router 不会路由到这里)
     * M4 muse-cloud 客户端实装后改为 true
     */
    override val isAvailable: Boolean = false

    override suspend fun infer(request: InferenceRequest): InferenceResponse {
        // 显式抛错:即便被意外路由到这里,也立即暴露"未实现"事实
        throw NotImplementedError(
            "CloudPath 尚未实装;预计 M4(muse-cloud HTTP 客户端 + JWT 注入)接入。" +
                "当前请求 persona=${request.personaType}, input='${request.input.take(50)}'"
        )
    }
}
