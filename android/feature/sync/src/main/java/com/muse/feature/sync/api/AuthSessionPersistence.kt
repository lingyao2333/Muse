// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// AuthSessionPersistence — J 步(2026-09-10):token 持久化
//
// 设计:见 README 同文件位置历史 commit

package com.muse.feature.sync.api

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthSessionPersistence @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    companion object {
        private const val TAG = "AuthSessionPersist"
        private const val PREFS_NAME = "muse_auth_session_v1"

        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_DEVICE_ID = "device_id"
    }

    /** security-crypto 1.0.0 派生 master key alias(可缓存) */
    private val masterKeyAlias: String by lazy {
        MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
    }

    /**
     * J 步:构造 EncryptedSharedPreferences(可能 fallback 到普通 prefs)
     */
    private val prefs: SharedPreferences = try {
        EncryptedSharedPreferences.create(
            PREFS_NAME,
            masterKeyAlias,
            context,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    } catch (e: Throwable) {
        Log.w(TAG, "EncryptedSharedPreferences init failed, falling back to plain prefs: ${e.message}")
        context.getSharedPreferences(PREFS_NAME + "_plain", Context.MODE_PRIVATE)
    }

    fun read(): AuthSession.State = AuthSession.State(
        accessToken = prefs.getString(KEY_ACCESS_TOKEN, "") ?: "",
        refreshToken = prefs.getString(KEY_REFRESH_TOKEN, "") ?: "",
        userId = prefs.getString(KEY_USER_ID, "") ?: "",
        deviceId = prefs.getString(KEY_DEVICE_ID, "") ?: "",
    ).also {
        Log.i(TAG, "read: state=${if (it.accessToken.isBlank()) "EMPTY" else "SET(user=${it.userId.take(8)}...)"}")
    }

    fun write(state: AuthSession.State) {
        prefs.edit()
            .putString(KEY_ACCESS_TOKEN, state.accessToken)
            .putString(KEY_REFRESH_TOKEN, state.refreshToken)
            .putString(KEY_USER_ID, state.userId)
            .putString(KEY_DEVICE_ID, state.deviceId)
            .apply()
    }

    fun clear() {
        prefs.edit()
            .remove(KEY_ACCESS_TOKEN)
            .remove(KEY_REFRESH_TOKEN)
            .remove(KEY_USER_ID)
            .remove(KEY_DEVICE_ID)
            .apply()
    }
}
