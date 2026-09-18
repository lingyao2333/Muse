// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseCloudSyncApi — Retrofit interface for /api/v1/{sync,auth}/devices
//
// DTO 与 server-side 严格对齐(internal/cifr/sync.go + internal/auth/device.go):
//   - SyncPushRequest / SyncPushResponse    POST /api/v1/sync/push
//   - SyncPullRequest / SyncPullResponse    POST /api/v1/sync/pull
//   - DeviceResponse list                   GET  /api/v1/auth/devices
//   - DeviceUpdatePublicKeyRequest          PUT  /api/v1/auth/devices/{id}/public-key (M4-G2)
//
// kotlinx-serialization 处理 JSON,byte[] 字段 base64 编码由 kotlinx 自动转成 String。

package com.muse.feature.sync.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.PUT
import retrofit2.http.POST
import retrofit2.http.Path

// ─── sync ─────────────────────────────────────────────

@Serializable
data class RegisterRequestDto(
    val email: String,
    val password: String,
)

@Serializable
data class RegisterResponseDto(
    val access_token: String,
    val refresh_token: String,
    val user_id: String,
    val device_id: String,
    val expires_in: Int,
)

@Serializable
data class LoginRequestDto(
    val email: String,
    val password: String,
)

@Serializable
data class LoginResponseDto(
    val access_token: String,
    val refresh_token: String,
    val user_id: String,
    val device_id: String,
    val expires_in: Int,
)

// ─── D 步(2026-09-10): refresh_token 续期 ────────────────
//
// 假定 server 端 POST /api/v1/auth/refresh 接受 {refresh_token} → 返新 access_token + 新 refresh_token
// (server 实现待补 — 客户端先实装 D.1 interceptor,server 端 D.2 上线后联通)
@Serializable
data class RefreshRequestDto(
    val refresh_token: String,
)

@Serializable
data class RefreshResponseDto(
    val access_token: String,
    val refresh_token: String,
    val expires_in: Int,
)

@Serializable
data class SyncRecordDto(
    val id: String? = null,            // server 分配,可空
    val collection: String,
    val device_id: String,
    val version: Long,
    val payload: String,                // base64(payload bytes)
    val deleted: Boolean = false,
    val created_at: String,             // ISO8601 UTC,epoch millis 由 server 转
)

@Serializable
data class SyncPushRequestDto(
    val device_id: String,
    val records: List<SyncRecordDto>,
)

@Serializable
data class SyncRejectedRecordDto(
    val key: String,
    val reason: String,
)

@Serializable
data class SyncPushResponseDto(
    val accepted: List<JsonElement> = emptyList(),  // server 可能回 record JSON
    val rejected: List<SyncRejectedRecordDto> = emptyList(),
)

@Serializable
data class SyncPullRequestDto(
    val device_id: String,
    val since_version_vectors: Map<String, Long> = emptyMap(),
    val limit: Int = 100,
)

@Serializable
data class SyncPullResponseDto(
    val records: List<SyncRecordDto> = emptyList(),
    val next_version_vectors: Map<String, Long> = emptyMap(),
    val has_more: Boolean = false,
)

// ─── auth/devices ─────────────────────────────────────

@Serializable
data class DeviceResponseDto(
    val id: String,
    val name: String,
    val public_key_x25519: String,     // base64(32B X25519 pubkey)
    val disabled_at: String? = null,
    val last_seen_at: String? = null,
    val created_at: String,
)

@Serializable
data class DeviceUpdatePublicKeyRequestDto(
    val public_key_x25519: String,     // base64(32B X25519 pubkey)
)

// ─── Retrofit ─────────────────────────────────────────

interface MuseCloudSyncApi {

    @POST("api/v1/auth/register")
    suspend fun register(@Body req: RegisterRequestDto): RegisterResponseDto

    @POST("api/v1/auth/login")
    suspend fun login(@Body req: LoginRequestDto): LoginResponseDto

    /** D 步(2026-09-10): refresh_token 换新 access_token */
    @POST("api/v1/auth/refresh")
    suspend fun refresh(@Body req: RefreshRequestDto): RefreshResponseDto

    @POST("api/v1/sync/push")
    suspend fun push(@Body req: SyncPushRequestDto): SyncPushResponseDto

    @POST("api/v1/sync/pull")
    suspend fun pull(@Body req: SyncPullRequestDto): SyncPullResponseDto

    @GET("api/v1/auth/devices")
    suspend fun listDevices(): List<DeviceResponseDto>

    @PUT("api/v1/auth/devices/{id}/public-key")
    suspend fun putPublicKey(
        @Path("id") deviceId: String,
        @Body req: DeviceUpdatePublicKeyRequestDto,
    )
}