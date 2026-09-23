// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseCloudTokenSource — Sprint 42 MuseRemoteProvider 拿到 MuseCloud access_token 的接口
//
// 设计意图:
//   - :core:remote 不直接依赖 :feature:sync(后者带 libsodium + WorkManager,体积大)
//   - token 提供者走接口,具体实现由 :app/CryptoModule.kt 注入
//   - 接口放 :core:remote 让 :core:remote 内部自然用,避免反向依赖

package com.muse.remote

interface MuseCloudTokenSource {
    /**
     * 当前 MuseCloud access_token(可能为空)
     *
     * - 空 → MuseRemoteProvider 返 null,d降级 cache/local
     * - 非空 → 走 Bearer 调 MuseCloud /api/v1/chat/completions
     *
     * 实现需保证 thread-safe 且每次调用都重新读取(因为 token 可能 refresh)。
     */
    fun currentToken(): String?
}