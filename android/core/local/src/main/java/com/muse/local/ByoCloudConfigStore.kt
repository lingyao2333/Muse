// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ByoCloudConfigStore — BYO 云端档(基座直连)用户配置存储(2026-09-29)
//
// 三模型架构回归后的云端档配置:用户自填厂商 API key + 确认模型名,
// 推理流量从设备直连厂商,不经任何中间转发方。
//
// 存储分层(沿用 Sprint 41 ApiKeyStore 模式):
//   - api_key:AES-256-GCM(Android Keystore 主密钥 alias "muse_byo_key")加密
//     后进 SharedPreferences —— 永不存明文
//   - vendor / model / address / enabled:非敏感,明文 SharedPreferences
//
// 铁律:
//   - key 不打印、不写日志、不进任何 DataStore 明文
//   - Keystore alias 卸载重装即失效(用户重填,Sprint 41 起 UX 接受)
//   - enabled 默认 false(云端默认关闭 opt-in;PRIVATE 人格不读此开关)

package com.muse.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** BYO 云端档配置(不含 api_key;api_key 单独走 Keystore 加密) */
data class ByoCloudConfig(
    val vendor: String = "",   // "openai-compat" / "deepseek" / "anthropic" / "ollama"
    val model: String = "",    // 用户确认的模型名(如 deepseek-chat)
    val address: String = "",  // 空串 = 基座厂商默认端点;openai-compat/ollama 必填
    val enabled: Boolean = false,
)

private const val KEYSTORE_ALIAS = "muse_byo_key"
private const val PREFS_CONFIG = "byo_cloud_config"
private const val PREFS_KEY = "byo_api_key"
private const val GCM_TAG_BITS = 128

@Singleton
class ByoCloudConfigStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private val configPrefs by lazy { context.getSharedPreferences(PREFS_CONFIG, Context.MODE_PRIVATE) }
    private val keyPrefs by lazy { context.getSharedPreferences(PREFS_KEY, Context.MODE_PRIVATE) }

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<ByoCloudConfig> = _config.asStateFlow()

    fun hasApiKey(): Boolean = keyPrefs.contains("ct") && keyPrefs.contains("iv")

    /** 保存完整配置;apiKey 为空串/null 表示清除 key */
    fun save(config: ByoCloudConfig, apiKey: String?) {
        configPrefs.edit()
            .putString("vendor", config.vendor)
            .putString("model", config.model)
            .putString("address", config.address)
            .putBoolean("enabled", config.enabled)
            .apply()
        saveApiKey(apiKey)
        _config.value = config
    }

    fun setEnabled(on: Boolean) {
        configPrefs.edit().putBoolean("enabled", on).apply()
        _config.value = _config.value.copy(enabled = on)
    }

    fun loadApiKey(): String? {
        val ctB64 = keyPrefs.getString("ct", null) ?: return null
        val ivB64 = keyPrefs.getString("iv", null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey(),
                GCMParameterSpec(GCM_TAG_BITS, Base64.decode(ivB64, Base64.NO_WRAP)),
            )
            String(cipher.doFinal(Base64.decode(ctB64, Base64.NO_WRAP)), Charsets.UTF_8)
        }.getOrNull()
    }

    /** Sprint 59 C5:清除已存 key(云端档自动停用由调用方 ViewModel 负责) */
    fun clearApiKey() {
        keyPrefs.edit().remove("ct").remove("iv").apply()
    }

    private fun saveApiKey(plaintext: String?) {
        if (plaintext.isNullOrBlank()) {
            keyPrefs.edit().remove("ct").remove("iv").apply()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        keyPrefs.edit()
            .putString("ct", Base64.encodeToString(ct, Base64.NO_WRAP))
            .putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    private fun loadConfig(): ByoCloudConfig = ByoCloudConfig(
        vendor = configPrefs.getString("vendor", "") ?: "",
        model = configPrefs.getString("model", "") ?: "",
        address = configPrefs.getString("address", "") ?: "",
        enabled = configPrefs.getBoolean("enabled", false),
    )

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(KEYSTORE_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }
}
