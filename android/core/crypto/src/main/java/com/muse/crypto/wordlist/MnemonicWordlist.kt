// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MnemonicWordlist — BIP39 词表枚举
//
// 词表文件位置:android core/crypto/src/main/assets/bip39-<lang>.txt
// - ENGLISH:              BIP39 官方 2048 词(全球钱包互通)
// - CHINESE_SIMPLIFIED:   BIP39 中文 2048 词(国内用户体验,部分钱包不兼容)

package com.muse.crypto.wordlist

enum class MnemonicWordlist {
    ENGLISH,
    CHINESE_SIMPLIFIED;

    /** UI 显示名 */
    fun displayName(): String = when (this) {
        ENGLISH -> "English"
        CHINESE_SIMPLIFIED -> "简体中文"
    }
}
