// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// LoginService — Muse 端 email+password 登录/注册(纯 stateless HTTP 客户端)
//
// 流程(对齐 MuseCloud /api/v1/auth):
//   register(email, password) → POST /auth/register {email, password}
//                              server: Argon2id hash + 存 DB + 创建 device
//                              返 access_token / refresh_token / user_id / device_id
//   login(email, password)    → POST /auth/login {email, password}
//                              server: Argon2id verify
//                              返同上
//
// 安全注意:
//   - 当前传输明文(debug build over HTTP)— M5+ 切 HTTPS 必须
//   - Server 端 Argon2id hash 防 DB 泄漏,本类不参与 hash(避免双重 hash 误配)
//
// 依赖:feature/sync 的 MuseCloudSyncApi(已有 /auth/register /login 接口)。
//       M4.5-B 把这两个 endpoint 提到 core:crypto 共享,避免上层再 import sync。
//       简化:M4.5-B 暂复用 feature/sync 的 api,后续 M5+ 抽公共 module。
//
// 遗留 3(2026-09-10):LoginService 拆出 AuthSessionStore,本类只做 HTTP 调用。
// 之前 LoginResponse 暂存职责 → AuthSessionStore(同 module)。
// LoginViewModel 在 submit() 成功后手动调 AuthSessionStore.setLastResponse(resp)。

package com.muse.crypto

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.POST
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import retrofit2.create
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/** API 接口(对齐 MuseCloud /api/v1/auth) */
interface AuthApi {
    @POST("api/v1/auth/register")
    suspend fun register(@Body req: RegisterRequest): RegisterResponse

    @POST("api/v1/auth/login")
    suspend fun login(@Body req: LoginRequest): LoginResponse
}

@Serializable
data class RegisterRequest(val email: String, val password: String)

@Serializable
data class RegisterResponse(
    val access_token: String,
    val refresh_token: String,
    val user_id: String,
    val device_id: String,
    val expires_in: Int,
)

@Serializable
data class LoginRequest(val email: String, val password: String)

@Serializable
data class LoginResponse(
    val access_token: String,
    val refresh_token: String,
    val user_id: String,
    val device_id: String,
    val expires_in: Int,
)

/**
 * Muse 端登录/注册服务 — 纯 stateless HTTP 客户端
 *
 * 实际生产建议:HTTPS + 服务端 Argon2id 校验(已在 server 实现)。
 * Muse 端不重复 hash,只负责把 email+password 安全送到服务端。
 *
 * 注:登录成功后由调用方(LoginViewModel)把 LoginResponse 写入 AuthSessionStore,
 * 本类不持有任何 session state。
 */
@Singleton
class LoginService @Inject constructor(
    @Named("museCloudBaseUrl") private val baseUrl: String,
) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val api: AuthApi by lazy {
        val contentType = "application/json".toMediaType()
        Retrofit.Builder()
            .baseUrl(baseUrl.trimEnd('/') + "/")
            .client(OkHttpClient.Builder().build())
            .addConverterFactory(json.asConverterFactory(contentType))
            .build()
            .create()
    }

    /**
     * 注册新用户。
     *
     * @throws IllegalStateException 注册失败(server 返 4xx)
     */
    suspend fun register(email: String, password: CharArray): Result<LoginResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val resp = api.register(RegisterRequest(email, String(password)))
            // server register 返的字段与 login 一致(都是 LoginResponse)
            LoginResponse(
                access_token = resp.access_token,
                refresh_token = resp.refresh_token,
                user_id = resp.user_id,
                device_id = resp.device_id,
                expires_in = resp.expires_in,
            )
        }.onFailure { password.fill('\u0000') }
    }

    /**
     * 登录已存在用户。
     *
     * @throws IllegalStateException 登录失败(凭证错误 / 网络问题)
     */
    suspend fun login(email: String, password: CharArray): Result<LoginResponse> = withContext(Dispatchers.IO) {
        runCatching {
            api.login(LoginRequest(email, String(password)))
        }.onFailure { password.fill('\u0000') }
    }
}
