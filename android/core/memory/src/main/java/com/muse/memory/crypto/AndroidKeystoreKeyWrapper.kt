// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// AndroidKeystoreKeyWrapper — PassphraseKeyWrapper 的 AndroidKeystore 实现
//
// M3.5 改进:支持双 alias 渐进式 biometric 启用
//   - ALIAS_NOBIO  (默认,向后兼容 M3 部署):setUserAuthenticationRequired(false)
//   - ALIAS_BIO    (用户在 Settings 开启 bio 后):setUserAuthenticationRequired(true) + AUTH_BIOMETRIC_STRONG
//
// 关键设计:
//   - M3 的 wrapped_passphrase_v1.bin 用 NOBIO alias 加密
//   - 用户在 Settings 开启 bio → DatabaseKeyManager 检测到 mode 切换,re-wrap(用 BIO alias 重新加密)
//   - 用不同 alias 隔离保证:即使 strict 模式启动失败,也能 fallback 回 NOBIO 重试
//
// 注意:此实现要求设备有 RKPD(Android 12+)可达,emulator 国内访问会卡 RKPD timeout。
//   替代实现见 SoftwareFallbackKeyWrapper(emulator + debug only)。

package com.muse.memory.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android Keystore AES-256-GCM 包装器(双 alias 模式)
 *
 * M3.5 重要变更:
 *  - 两个 alias:`muse_master_dek_nobio_v1`(默认)/ `muse_master_dek_bio_v1`(strict)
 *  - alias 选择走 mode StateFlow(NOBIO / BIO)
 *  - cipher 初始化也走同一个 alias 拿 master key
 */
@Singleton
class AndroidKeystoreKeyWrapper @Inject constructor(
    @Suppress("UNUSED_PARAMETER") context: Context,  // 保留供 M4 后续用
) : PassphraseKeyWrapper {

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        const val ALIAS_NOBIO = "muse_master_dek_nobio_v1"  // M3 默认,向后兼容
        const val ALIAS_BIO = "muse_master_dek_bio_v1"      // M3.5 strict biometric
        private const val GCM_IV_LENGTH = 12  // 96 bits(标准 GCM 长度)
        private const val GCM_TAG_LENGTH = 128 // 16 字节
    }

    private val keyStore: KeyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply {
        load(null)
    }

    private val _mode = MutableStateFlow(PassphraseKeyWrapper.Mode.NOBIO)
    override val mode: StateFlow<PassphraseKeyWrapper.Mode> = _mode.asStateFlow()

    /**
     * 根据当前 mode 取对应 alias 的 master key
     *
     * alias 不存在时懒生成;两种 mode 的 spec 不同(主要是 setUserAuthenticationRequired)。
     */
    private fun getOrCreateMasterKey(mode: PassphraseKeyWrapper.Mode): SecretKey {
        val alias = if (mode == PassphraseKeyWrapper.Mode.BIO) ALIAS_BIO else ALIAS_NOBIO
        return keyStore.getKey(alias, null)?.let { it as SecretKey }
            ?: generateMasterKey(mode)
    }

    /**
     * 生成新 master key
     *
     * spec 关键差异:
     *   - NOBIO: setUserAuthenticationRequired(false) — 启动即可用,无阻塞
     *   - BIO:   setUserAuthenticationRequired(true) + setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG)
     */
    private fun generateMasterKey(mode: PassphraseKeyWrapper.Mode): SecretKey {
        val alias = if (mode == PassphraseKeyWrapper.Mode.BIO) ALIAS_BIO else ALIAS_NOBIO
        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val builder = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)  // 强制随机 IV

        if (mode == PassphraseKeyWrapper.Mode.BIO) {
            // BIO 模式: 必须 biometric 验证后才能用 key
            //   setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG) =
            //     0 = timeout(0 表示每次都需要 bio,不能缓存)
            //     AUTH_BIOMETRIC_STRONG = Class 3 生物认证(指纹/人脸,>= Android P)
            builder.setUserAuthenticationRequired(true)
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        }
        // NOBIO 模式: 不调 setUserAuthenticationRequired = 默认 false
        //
        // ⚠️ 必须 init(builder.build()):KeyGenerator 拿到 spec 才知道 alias/用途/算法参数,
        // 不 init 就 generateKey() 会在平台侧抛 IllegalStateException("Not initialized")。
        // 2026-10-22 实测:release 包(非 debuggable → 走本实现而非 SoftwareFallback)
        // 首次启动必崩,debug+emulator 走软件回退所以从未暴露。
        keyGen.init(builder.build())
        return keyGen.generateKey()
    }

    override fun encrypt(plaintext: ByteArray, mode: PassphraseKeyWrapper.Mode): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey(mode))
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
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(mode), spec)
        return cipher.doFinal(ct)
    }

    override fun setMode(newMode: PassphraseKeyWrapper.Mode) {
        _mode.value = newMode
    }

    /**
     * 删当前 mode 对应 alias 的 master key(M3.5:bio 切换迁移用)
     */
    override fun deleteMasterKey() {
        val alias = if (_mode.value == PassphraseKeyWrapper.Mode.BIO) ALIAS_BIO else ALIAS_NOBIO
        if (keyStore.containsAlias(alias)) {
            keyStore.deleteEntry(alias)
        }
    }
}
