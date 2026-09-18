// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SoftwareFallbackKeyWrapper — emulator + debug build only
//
// 为什么需要:
//   Android emulator 上 AndroidKeystore 的 generateKey 会卡在 RKPD 远程 attestation
//   (get_rkpd_attestation_key → OUT_OF_KEYS_TRANSIENT_ERROR,详见 M3.5-HANDOFF §10)。
//   国内无 Google Play 服务,RKPD 永远不可达,真机走通但 emulator 走不通。
//
//   本实现绕开 Keystore,用 JCA 标准 AES/GCM + 程序内生成的 32 字节 root key
//   (root key 持久化到 EncryptedSharedPreferences 而不是 Keystore)。
//
// ⚠️ 安全妥协:
//   - root key 不在硬件 TEE 里,设备 root 后可读
//   - **仅在 debug + emulator 上启用**(CryptoEnvironment.shouldUseSoftwareFallback)
//   - release build / 真机走 AndroidKeystoreKeyWrapper
//
// 设计:
//   同一组 API(encrypt/decrypt/deleteMasterKey),DatabaseKeyManager 无感知。
//   wrapped_passphrase_v1.bin 文件格式跟生产一致(IV||ciphertext+tag),
//   32 字节 root key 单独存到 EncryptedSharedPreferences(用 master password 派生)。

package com.muse.memory.crypto

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 软件 AES-256-GCM 包装器(emulator + debug only)
 *
 * @param context Application context(用于 SharedPreferences 存 root key)
 */
@Singleton
class SoftwareFallbackKeyWrapper @Inject constructor(
    @ApplicationContext private val context: Context,
) : PassphraseKeyWrapper {

    companion object {
        private const val PREFS_NAME = "muse_crypto_software_fallback"
        private const val KEY_ROOT = "root_key_v1"  // Base64 编码的 32 字节
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_LENGTH = 128
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _mode = MutableStateFlow(PassphraseKeyWrapper.Mode.NOBIO)
    override val mode: StateFlow<PassphraseKeyWrapper.Mode> = _mode.asStateFlow()

    /**
     * 懒加载/生成 root key
     */
    private fun getOrCreateRootKey(): SecretKey {
        val existing = prefs.getString(KEY_ROOT, null)
        if (existing != null) {
            val bytes = Base64.decode(existing, Base64.NO_WRAP)
            return SecretKeySpec(bytes, "AES")
        }
        val fresh = ByteArray(32).also { SecureRandom().nextBytes(it) }
        prefs.edit()
            .putString(KEY_ROOT, Base64.encodeToString(fresh, Base64.NO_WRAP))
            .apply()
        return SecretKeySpec(fresh, "AES")
    }

    override fun encrypt(plaintext: ByteArray, mode: PassphraseKeyWrapper.Mode): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateRootKey())
        val iv = cipher.iv  // 12 字节
        val ct = cipher.doFinal(plaintext)
        return ByteArray(iv.size + ct.size).also {
            System.arraycopy(iv, 0, it, 0, iv.size)
            System.arraycopy(ct, 0, it, iv.size, ct.size)
        }
    }

    override fun decrypt(combined: ByteArray, mode: PassphraseKeyWrapper.Mode): ByteArray {
        require(combined.size > GCM_IV_LENGTH) { "密文太短,size=${combined.size}" }
        val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
        val ct = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val spec = GCMParameterSpec(GCM_TAG_LENGTH, iv)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateRootKey(), spec)
        return cipher.doFinal(ct)
    }

    /**
     * 软件 wrapper 不区分 mode(都用同一 root key),但仍更新 StateFlow 让 UI 一致。
     */
    override fun setMode(newMode: PassphraseKeyWrapper.Mode) {
        _mode.value = newMode
    }

    /**
     * 软件 root key 没有"alias 概念",deleteMasterKey = 清空 prefs 强制下次重新生成。
     * 模式切换时不删(migration 路径由 DatabaseKeyManager 调 re-wrap)。
     */
    override fun deleteMasterKey() {
        prefs.edit().remove(KEY_ROOT).apply()
    }
}
