// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PrivacySettingsStore — BYO 云模型配置持久化(Sprint 41)
//
// 仅存**公开元数据**(BaseURL + 模型名),不放 API key。
// API key 由 ApiKeyStore 走 Android Keystore AES-256-GCM 加密后存
// EncryptedSharedPreferences(AGENTS.md 铁律:禁止明文偏好/SharedPreferences)。
//
// 单一 BYO 模式:用户自带第三方 OpenAI 兼容端点(OpenAI/DeepSeek/月之暗面
// /Ollama/vLLM/LM Studio 等)。Muse 不持有 key,不当 MuseCloud 中转。

package com.muse.remote

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.privacyDataStore: DataStore<Preferences> by preferencesDataStore(name = "byo_config")

data class ByoConfig(
    val baseUrl: String = "",
    val modelName: String = "",
)

@Singleton
class PrivacySettingsStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private object Keys {
        val BYO_BASE_URL = stringPreferencesKey("byo_base_url")
        val BYO_MODEL = stringPreferencesKey("byo_model_name")
    }

    val config: Flow<ByoConfig> = context.privacyDataStore.data.map { prefs ->
        ByoConfig(
            baseUrl = prefs[Keys.BYO_BASE_URL] ?: "",
            modelName = prefs[Keys.BYO_MODEL] ?: "",
        )
    }

    suspend fun setByoConfig(baseUrl: String, modelName: String) {
        context.privacyDataStore.edit { prefs ->
            prefs[Keys.BYO_BASE_URL] = baseUrl.trim()
            prefs[Keys.BYO_MODEL] = modelName.trim()
        }
    }
}
