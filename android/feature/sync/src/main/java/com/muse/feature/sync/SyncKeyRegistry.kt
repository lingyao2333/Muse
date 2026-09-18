// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SyncKeyRegistry — Muse App 启动时同步注册本机 X25519 公钥到 muse-cloud
//
// 流程(严格按 plan §VIII.1 + MuseCloud M4-G2):
//   1. SyncKeyPairStore.getOrCreate() → 本机 X25519 公钥 + 私钥(落地 EncryptedFile)
//   2. POST /api/v1/auth/login(由 MuseApp 主流程触发,不在本类)
//   3. GET /api/v1/auth/devices → 找本 device_id 对应的 public_key_x25519
//   4. 如果为空,PUT /api/v1/auth/devices/{id}/public-key {public_key_x25519: base64(pub)}
//   5. 失败重试 3 次(指数退避)
//
// 调用时机:MuseApp.onCreate() → SyncKeyRegistry.registerOnBoot()
//
// 注:本类不持 token;调用者需先 update AuthSession 后再调用。

package com.muse.feature.sync

import com.muse.feature.sync.api.AuthSession
import com.muse.feature.sync.api.DeviceUpdatePublicKeyRequestDto
import com.muse.feature.sync.api.MuseCloudSyncApi
import com.muse.feature.sync.keystore.SyncKeyPairStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SyncKeyRegistry @Inject constructor(
    private val api: MuseCloudSyncApi,
    private val keyStore: SyncKeyPairStore,
    private val session: AuthSession,
) {

    /**
     * 启动时同步注册公钥(只在 logged in 时执行)。
     * 已注册过(服务器返回非空 public_key_x25519)→ 跳过。
     */
    suspend fun registerOnBoot() = withContext(Dispatchers.IO) {
        if (!session.isLoggedIn()) return@withContext
        val deviceId = session.state.value.deviceId
        if (deviceId.isBlank()) return@withContext

        // Step 1: 拉设备列表,看本设备是否已绑定公钥
        val devices = runCatching { api.listDevices() }.getOrNull() ?: return@withContext
        val myDevice = devices.firstOrNull { it.id == deviceId } ?: return@withContext
        if (myDevice.public_key_x25519.isNotBlank()) {
            // 已注册,跳过
            return@withContext
        }

        // Step 2: 上传本机公钥(指数退避 3 次)
        // server (auth/device.go) 用 base64.StdEncoding 解码,不要用 UrlEncoder
        val pubKey = keyStore.publicKey()
        val pubB64 = Base64.getEncoder().encodeToString(pubKey)
        repeat(3) { attempt ->
            try {
                api.putPublicKey(deviceId, DeviceUpdatePublicKeyRequestDto(pubB64))
                return@withContext
            } catch (t: Throwable) {
                if (attempt == 2) throw t
                delay(1000L * (1L shl attempt))  // 1s, 2s, 4s
            }
        }
    }
}