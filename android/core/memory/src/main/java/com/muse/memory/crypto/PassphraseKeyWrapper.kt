// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PassphraseKeyWrapper — 32 字节 SQLCipher 主密钥的「包装层」抽象接口
//
// 设计动机:
//   M3 时期只有 AndroidKeystore 一条路径(emulator 国内访问不通 RKPD 卡死)。
//   M3.5 加 BIO mode 双 alias。
//   后续(emulator dev / SaaS 派生)需要不同实现,但 DatabaseKeyManager 不应该感知差异。
//
//   本接口把 "32 字节 passphrase ↔ 持久化密文" 的转换抽出来,后续新增实现:
//     - SoftwareFallbackKeyWrapper(emulator + debug only)
//     - SaasKeyWrapper(M4: SaaS 派生密钥,client 用 BIP39 助记词派生 + ECDH 信封)
//
//   DatabaseKeyManager 通过 CryptoEnvironment 决定绑定哪个实现,业务代码不变。

package com.muse.memory.crypto

/**
 * 包装 32 字节 SQLCipher 主密钥的策略接口
 *
 * 实现负责:
 *   - 生成新主密钥(ensureUnlocked 首次启动时)
 *   - 加密/解密持久化的 wrapped key 文件
 *   - Mode 切换(NO-BIO ↔ BIO)时的 re-wrap
 *   - 删 master key(setMode 迁移时清理旧 alias)
 *
 * 调用方不感知具体实现(Keystore / software / SaaS)。
 */
interface PassphraseKeyWrapper {

    /** 当前 mode(供 UI 层观察) */
    val mode: kotlinx.coroutines.flow.StateFlow<Mode>

    /**
     * 解密持久化 wrapped key → 32 字节明文
     *
     * @throws IllegalStateException wrapped file 不存在或损坏
     */
    fun decrypt(combined: ByteArray, mode: Mode = this.mode.value): ByteArray

    /**
     * 加密 32 字节明文 → wrapped key(IV||ciphertext+tag)
     */
    fun encrypt(plaintext: ByteArray, mode: Mode = this.mode.value): ByteArray

    /**
     * 切换 wrapper 内部 mode(AndroidKeystore 走不同 alias,Software 走同一 key)
     */
    fun setMode(newMode: Mode)

    /**
     * 删 master key(模式切换迁移用)
     */
    fun deleteMasterKey()

    /** 模式枚举(M3.5 双 alias) */
    enum class Mode {
        NOBIO,  // 默认,无需 bio 验证
        BIO,    // strict,需 biometric 认证
    }
}
