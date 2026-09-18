// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// AuthInterceptor — Bearer JWT 注入 + D 步(2026-09-10)401 自动 refresh
//
// 流程:
//   1. 拦截 HTTP 请求,若有 access_token → 加 Authorization: Bearer <token>
//   2. 发请求,server 返 401(可能是 access_token 过期)
//      → 用 refresh_token POST /api/v1/auth/refresh → 拿新 access_token
//      → 更新 AuthSession.state(autosave by debounce in J 步)
//      → 用新 token 重试原请求(仅 1 次)
//   3. refresh 也失败(401 / 网络错)
//      → AuthSession.signOut()
//      → 后续 D.2 跳 login(由 MuseNavGraph 触发)
//
// 安全考虑:
//   - **同一请求最多 refresh 1 次**:避免 refresh_token 泄漏 → 攻击者重试循环刷 token
//   - **RefreshRequestBody 用原始 refresh_token**:即使 access_token 已被撤销,refresh_token
//     仍有效(server 端 short-lived access + long-lived refresh 的标准 OAuth 设计)
//   - **并发请求去重**:多个 HTTP 请求同时遇到 401 → 共享同一个 refresh call(避免
//     refresh token 配额耗尽)— 暂未实装,M5+ 多线程场景再补
//
// 限制:
//   - **OkHttp Interceptor 是同步的**,refresh 是 suspend 函数 → 用 runBlocking 阻塞
//     (OkHttp 推荐做法,见 https://square.github.io/okhttp/features/interceptors/)
//   - **AuthInterceptor 单例 + runBlocking 副作用**:如果有循环依赖 refresh,会卡死;
//     加 MAX_RETRY=1 防止
//
// @see <a href="https://datatracker.ietf.org/doc/html/rfc6749#section-6">RFC 6749 OAuth 2.0 Refresh</a>

package com.muse.feature.sync.api

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

class AuthInterceptor(
    private val session: AuthSession,
    private val apiProvider: () -> MuseCloudSyncApi,
) : Interceptor {

    companion object {
        private const val HEADER_AUTHORIZATION = "Authorization"
        private const val HEADER_BEARER_PREFIX = "Bearer "
        private const val REFRESH_MARKER = "X-Muse-Refreshed"
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()

        // 1. 如果请求已经被 refresh 过一次(由"重试"路径加的 marker),不再 refresh,
        //    避免无限循环
        val alreadyRefreshed = originalRequest.header(REFRESH_MARKER) != null

        // 2. 注入 Bearer token(若已登录)
        val initialRequest = injectAuth(originalRequest)

        // 3. 发请求
        val response = chain.proceed(initialRequest)

        // 4. 若 401 且没 refresh 过 → refresh + 重试
        if (response.code == 401 && !alreadyRefreshed) {
            response.close()  // 关掉旧响应,避免泄漏
            val refreshed = runBlocking {
                runRefresh()
            }
            if (refreshed) {
                // 5. 用新 token 重试原请求(带 marker 标记已 refresh 过,避免循环)
                val retried = injectAuth(
                    originalRequest.newBuilder()
                        .header(REFRESH_MARKER, "1")
                        .build(),
                )
                return chain.proceed(retried)
            } else {
                // refresh 失败 → 返 401 + 空 body(由上层 caller 处理 signOut / 跳 login)
                return Response.Builder()
                    .request(originalRequest)
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(401)
                    .message("refresh failed, sign out required")
                    .body("".toResponseBody(null))
                    .build()
            }
        }

        return response
    }

    /**
     * 给 Request 加 Authorization 头(若 token 不空)
     */
    private fun injectAuth(req: Request): Request {
        val token = session.state.value.accessToken
        if (token.isBlank()) return req
        return req.newBuilder()
            .header(HEADER_AUTHORIZATION, HEADER_BEARER_PREFIX + token)
            .build()
    }

    /**
     * D 步:用 refresh_token 换新 access_token
     *
     * @return true = refresh 成功并已更新 session;false = refresh_token 无效 / 网络错
     */
    private suspend fun runRefresh(): Boolean {
        val current = session.state.value
        if (current.refreshToken.isBlank()) {
            session.signOut()  // 没 refresh_token → sign out
            return false
        }
        return try {
            val resp = apiProvider().refresh(RefreshRequestDto(current.refreshToken))
            session.update(
                current.copy(
                    accessToken = resp.access_token,
                    refreshToken = resp.refresh_token,
                ),
            )
            true
        } catch (e: Throwable) {
            // refresh_token 失效 → sign out
            session.signOut()
            false
        }
    }
}
