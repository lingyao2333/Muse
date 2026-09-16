// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PinnedPublicKeyStore — pinned 公钥管理(Sprint 27.2)
//
// 用法:
//   - SDK 团队公钥:pinned 在 app config(代码常量)
//   - 本地自生成 keypair:SecureStore 加密存储(每个 Muse 实例独立)
//
// 存储方式(Android):
//   - 优先 EncryptedSharedPreferences(Jetpack Security Crypto)
//   - 备选 SharedPreferences(明文,仅供调试)
//
// 存储方式(iOS):
//   - Keychain(本类暂不实装,后续 Sprint 27.5 iOS Loader 提供)

package com.muse.plugin.verify

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import java.security.KeyPair

/**
 * PinnedPublicKeyStore — pinned 公钥持久化
 *
 * 双 key:
 *   - sdk_team_pubkey:SDK 团队公钥 hex(全局 pinned,Muse 启动时校验)
 *   - local_pubkey:本地自生成公钥 hex(用于自签)
 *   - local_privkey:本地私钥 hex(base64 url 编码,SecureStore 加密)
 *
 * 注:本类设计为接口,具体实装 Sprint 27.7 在 :feature:settings 实现
 */
interface PinnedPublicKeyStore {

    /**
     * SDK 团队 pinned 公钥(全局 pinned,代码常量或首次启动从签名 manifest 写入)
     */
    fun getSdkTeamPublicKeyHex(): String?

    fun setSdkTeamPublicKeyHex(hex: String)

    /**
     * 本地自生成 keypair
     */
    fun getOrCreateLocalKeyPair(): KeyPair

    fun getLocalPublicKeyHex(): String?
}

/**
 * DefaultPinnedPublicKeyStore — 默认实装(SharedPreferences)
 *
 * 生产环境应使用 EncryptedSharedPreferences(Sprint 27.7 接入)
 */
class DefaultPinnedPublicKeyStore(context: Context) : PinnedPublicKeyStore {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("muse_plugin_keys", Context.MODE_PRIVATE)

    override fun getSdkTeamPublicKeyHex(): String? =
        prefs.getString(KEY_SDK_TEAM_PUBKEY, null)

    override fun setSdkTeamPublicKeyHex(hex: String) {
        prefs.edit().putString(KEY_SDK_TEAM_PUBKEY, hex).apply()
    }

    @Synchronized
    override fun getOrCreateLocalKeyPair(): KeyPair {
        val existingPriv = prefs.getString(KEY_LOCAL_PRIVKEY, null)
        val existingPub = prefs.getString(KEY_LOCAL_PUBKEY, null)
        if (existingPriv != null && existingPub != null) {
            return try {
                val priv = Ed25519Signer.privateKeyFromHex(
                    String(android.util.Base64.decode(existingPriv, android.util.Base64.URL_SAFE))
                        .let { hexStr -> hexStr } // already hex
                )
                val pub = Ed25519Signer.publicKeyFromHex(existingPub)
                KeyPair(pub, priv)
            } catch (e: Exception) {
                Log.w(TAG, "failed to load existing keypair, regenerating: ${e.message}")
                generateAndStore()
            }
        }
        return generateAndStore()
    }

    override fun getLocalPublicKeyHex(): String? =
        prefs.getString(KEY_LOCAL_PUBKEY, null)

    private fun generateAndStore(): KeyPair {
        val kp = Ed25519Signer.generateKeyPair()
        val privHex = Ed25519Signer.privateKeyToHex(kp.private)
        val pubHex = Ed25519Signer.publicKeyToHex(kp.public)
        prefs.edit()
            .putString(KEY_LOCAL_PRIVKEY, android.util.Base64.encodeToString(
                privHex.toByteArray(), android.util.Base64.URL_SAFE
            ))
            .putString(KEY_LOCAL_PUBKEY, pubHex)
            .apply()
        return kp
    }

    companion object {
        private const val TAG = "PinnedPublicKeyStore"
        private const val KEY_SDK_TEAM_PUBKEY = "sdk_team_pubkey_hex"
        private const val KEY_LOCAL_PUBKEY = "local_pubkey_hex"
        private const val KEY_LOCAL_PRIVKEY = "local_privkey_hex"
    }
}

/**
 * 编译期 pinned SDK 团队公钥
 *
 * 实际生产从 config 读取;此处先用占位符
 *
 * TODO Sprint 27.7:替换为真实签名 manifest 解析出来的 pubkey
 */
object SdkTeamPublicKey {
    /**
     * SDK 团队 pinned 公钥(编译期常量)
     *
     * 每次发版时,SDK 团队用私钥签名 manifest,公钥嵌入 app
     */
    val HEX: String = "0000000000000000000000000000000000000000000000000000000000000000"

    /**
     * 是否已配置真实公钥
     */
    fun isConfigured(): Boolean = HEX != "0000000000000000000000000000000000000000000000000000000000000000"
}
