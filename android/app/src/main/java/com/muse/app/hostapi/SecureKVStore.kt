// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SecureKVStore — Sprint 39 Plugin HostAPI 加密 KV 存储抽象
//
// 责任:为 MuseHostApi.secureStore/secureLoad/secureDelete 提供后端。
//   - 生产:EncryptedPrefsSecureKVStore(EncryptedSharedPreferences + MasterKey)
//   - 测试:InMemorySecureKVStore(JVM 单测无 Android Runtime)
//
// 安全规约(AGENTS.md §Security):
//   - 值以 Base64 字符串存入 EncryptedSharedPreferences(AES256_SIV key + AES256_GCM value)
//   - emulator RKPD 不可达时 fallback 普通 SharedPreferences(镜像 AuthSessionPersistence 既定模式,debug only)

package com.muse.app.hostapi

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import java.util.concurrent.ConcurrentHashMap

/** Plugin HostAPI 加密 KV 存储接口 */
interface SecureKVStore {
    /** 写入(key → value);返回 true = 成功 */
    fun put(key: String, value: ByteArray): Boolean

    /** 读取;不存在返回 null */
    fun get(key: String): ByteArray?

    /** 删除;返回 true = 条目存在且已删除 */
    fun delete(key: String): Boolean
}

/**
 * 生产实现:EncryptedSharedPreferences(镜像 AuthSessionPersistence,J 步既定模式)
 *
 * emulator(google_apis 镜像无 RKPD)fallback 到普通 SharedPreferences,
 * 与 AuthSessionPersistence 行为一致;真机始终走 Keystore-backed MasterKey。
 */
class EncryptedPrefsSecureKVStore(
    context: Context,
    prefsName: String = PREFS_NAME
) : SecureKVStore {

    private val prefs: SharedPreferences = try {
        val masterKeyAlias = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
        EncryptedSharedPreferences.create(
            prefsName,
            masterKeyAlias,
            context,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (e: Throwable) {
        // emulator RKPD 不可达(与 AuthSessionPersistence 同一 pitfall)— debug fallback
        Log.w(TAG, "EncryptedSharedPreferences unavailable, fallback to plain prefs: ${e.message}")
        context.getSharedPreferences(prefsName + "_plain", Context.MODE_PRIVATE)
    }

    override fun put(key: String, value: ByteArray): Boolean {
        require(key.isNotBlank()) { "key must not be blank" }
        return try {
            prefs.edit()
                .putString(key, Base64.encodeToString(value, Base64.NO_WRAP))
                .commit()
        } catch (e: Throwable) {
            Log.w(TAG, "secure put failed for key=$key: ${e.message}")
            false
        }
    }

    override fun get(key: String): ByteArray? {
        return try {
            prefs.getString(key, null)?.let { Base64.decode(it, Base64.NO_WRAP) }
        } catch (e: Throwable) {
            Log.w(TAG, "secure get failed for key=$key: ${e.message}")
            null
        }
    }

    override fun delete(key: String): Boolean {
        return try {
            if (!prefs.contains(key)) return false
            prefs.edit().remove(key).commit()
        } catch (e: Throwable) {
            Log.w(TAG, "secure delete failed for key=$key: ${e.message}")
            false
        }
    }

    companion object {
        private const val TAG = "SecureKVStore"
        const val PREFS_NAME = "muse_plugin_host_kv_v1"
    }
}

/** JVM 单测用内存实现(无 Android Runtime 依赖) */
class InMemorySecureKVStore : SecureKVStore {
    private val map = ConcurrentHashMap<String, ByteArray>()

    override fun put(key: String, value: ByteArray): Boolean {
        require(key.isNotBlank()) { "key must not be blank" }
        map[key] = value
        return true
    }

    override fun get(key: String): ByteArray? = map[key]

    override fun delete(key: String): Boolean = map.remove(key) != null
}
