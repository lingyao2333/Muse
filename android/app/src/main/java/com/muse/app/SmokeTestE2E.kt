// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SmokeTestE2E — 临时调试用:通过 SystemProperty 触发,跑通完整 sync e2e 链路
//
// 用法:
//   adb shell setprop debug.muse.smoke 1
//   adb shell am force-stop com.muse.app.debug
//   adb shell monkey -p com.muse.app.debug -c android.intent.category.LAUNCHER 1
//   adb logcat -s MuseApp:V SmokeE2E:V
//
// 行为:
//   1. POST /api/v1/auth/register (email = smoke-<timestamp>@test.local)
//   2. AuthSession.update(register response)
//   3. SyncKeyRegistry.registerOnBoot() → PUT /auth/devices/{id}/public-key
//   4. SyncPushSender.push([1 envelope record])
//   5. SyncPullReceiver.pull() — fetch back

package com.muse.app

import android.app.Application
import android.util.Log
import com.muse.feature.sync.SyncKeyRegistry
import com.muse.feature.sync.SyncPullReceiver
import com.muse.feature.sync.SyncPushSender
import com.muse.feature.sync.api.AuthSession
import com.muse.feature.sync.api.LoginRequestDto
import com.muse.feature.sync.api.LoginResponseDto
import com.muse.feature.sync.api.MuseCloudSyncApi
import com.muse.feature.sync.api.RegisterRequestDto
import com.muse.feature.sync.api.RegisterResponseDto
import com.muse.feature.sync.keystore.SyncKeyPairStore
import com.muse.protocol.SyncRecord
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 通过 Hilt EntryPoint 直接拿 @Singleton beans(无需 ViewModel 注入,运行时不进 Compose 树)
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface SmokeE2EEntryPoint {
    fun api(): MuseCloudSyncApi
    fun authSession(): AuthSession
    fun keyStore(): SyncKeyPairStore
    fun keyRegistry(): SyncKeyRegistry
    fun pushSender(): SyncPushSender
    fun pullReceiver(): SyncPullReceiver
    /** M4.5-C: PRIVATE persona 创建验证 */
    fun personaEngine(): com.muse.persona.PersonaEngine
}

object SmokeTestE2E {
    private const val TAG = "SmokeE2E"

    suspend fun run(app: Application) = withContext(Dispatchers.IO) {
        val ep = EntryPointAccessors.fromApplication(app.applicationContext, SmokeE2EEntryPoint::class.java)
        val api = ep.api()
        val authSession = ep.authSession()
        val keyRegistry = ep.keyRegistry()
        val pushSender = ep.pushSender()
        val pullReceiver = ep.pullReceiver()
        val personaEngine = ep.personaEngine()

        val ts = System.currentTimeMillis()
        val email = "smoke-$ts@test.local"
        val password = "Password1!"

        // 1. Register
        Log.i(TAG, "1) POST /auth/register email=$email")
        val reg: RegisterResponseDto = api.register(RegisterRequestDto(email, password))
        Log.i(TAG, "   ✓ user=${reg.user_id} device=${reg.device_id}")

        // 2. AuthSession
        authSession.update(
            AuthSession.State(
                accessToken = reg.access_token,
                refreshToken = reg.refresh_token,
                userId = reg.user_id,
                deviceId = reg.device_id,
            ),
        )

        // 3. registerOnBoot → PUT public-key
        Log.i(TAG, "3) SyncKeyRegistry.registerOnBoot()")
        keyRegistry.registerOnBoot()

        // 4. envelope push
        Log.i(TAG, "4) SyncPushSender.push()")
        val plaintext = "smoke-e2e-$ts".toByteArray()
        val pushResp = pushSender.push(
            records = listOf(
                SyncRecord(
                    collection = "messages",
                    key = "smoke-$ts",
                    payload = plaintext,
                    version = 1L,
                    deleted = false,
                    createdAt = ts,
                ),
            ),
            sourceDeviceId = reg.device_id,
        )
        Log.i(TAG, "   ✓ push accepted=${pushResp.accepted.size} rejected=${pushResp.rejected.size}")

        // 5. pull
        Log.i(TAG, "5) SyncPullReceiver.pull()")
        val pull = pullReceiver.pull(sourceDeviceId = reg.device_id, sinceVersionVectors = emptyMap(), limit = 10)
        Log.i(TAG, "   ✓ pull records=${pull.records.size} hasMore=${pull.hasMore} vv=${pull.nextVersionVectors}")

        Log.i(TAG, "SMOKE E2E SUCCESS ✓")

        // M4.5-C: PRIVATE persona 真 X25519 keypair 创建
        Log.i(TAG, "M4.5-C: testing PRIVATE persona createPersona...")
        ep.personaEngine().ensureInitialized()
        val privResult = ep.personaEngine().createPersona(
            type = com.muse.protocol.PersonaType.PRIVATE,
            name = "TestPrivate",
        )
        Log.i(TAG, "   ✓ PRIVATE created: isSuccess=${privResult.isSuccess}")
        val priv = privResult.getOrNull()
        if (priv != null) {
            val pk = priv.publicKeyX25519
            if (pk != null) {
                val allZero = pk.all { it == 0.toByte() }
                Log.i(TAG, "   ✓ PRIVATE pubkey size=${pk.size} allZero=$allZero")
            } else {
                Log.e(TAG, "   ✗ PRIVATE pubkey is null!")
            }
        }
    }
}

/**
 * 反射绕开 android.os.SystemProperties 在 API 29+ 的 @hide 限制
 */
object SystemPropertiesProxy {
    fun get(key: String, default: String): String = try {
        val cls = Class.forName("android.os.SystemProperties")
        val m = cls.getMethod("get", String::class.java, String::class.java)
        (m.invoke(null, key, default) as? String) ?: default
    } catch (e: Throwable) {
        default
    }
}
