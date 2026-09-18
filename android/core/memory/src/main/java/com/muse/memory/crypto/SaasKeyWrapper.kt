// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SaasKeyWrapper — SaaS 派生密钥 wrapper 占位(M4 muse-cloud 范围)
//
// 设计意图(M4 实装时实现):
//   - 用户本地生成 32 字节 SQLCipher 主密钥(不发送到服务端)
//   - 客户端用 BIP39 助记词 → seed → ECDH(secp256k1 或 X25519) 派生密钥包
//   - 加密后的密钥包上传 muse-cloud 备份
//   - 恢复:用户在另一台设备输入助记词 → 从 muse-cloud 拉回密钥包 → 本地解密
//   - **muse-cloud 永远看不到明文密钥**(信封加密 / 端到端加密)
//
// 关键边界(摘自 M3.5-HANDOFF §10 + muse-cloud 边界表):
//   - 密钥包用客户端公钥加密,服务端只存密文
//   - 离线设备不能用(必须连 muse-cloud 拉密钥包)
//   - GDPR / 个保法风险:服务端不存明文 → 服务端无密钥恢复义务
//
// 当前状态:仅占位接口,实装留到 M4。

package com.muse.memory.crypto

/**
 * SaaS 派生密钥 wrapper(M4 占位)
 *
 * @throws UnsupportedOperationException 总是 — M3.5 不实装,留给 M4
 */
class SaasKeyWrapper : PassphraseKeyWrapper {

    override val mode: kotlinx.coroutines.flow.StateFlow<PassphraseKeyWrapper.Mode>
        get() = throw UnsupportedOperationException(
            "SaasKeyWrapper 在 M4 muse-cloud 范围实装,当前 M3.5 不支持",
        )

    override fun decrypt(combined: ByteArray, mode: PassphraseKeyWrapper.Mode): ByteArray =
        throw UnsupportedOperationException(
            "SaasKeyWrapper 在 M4 muse-cloud 范围实装,当前 M3.5 不支持",
        )

    override fun encrypt(plaintext: ByteArray, mode: PassphraseKeyWrapper.Mode): ByteArray =
        throw UnsupportedOperationException(
            "SaasKeyWrapper 在 M4 muse-cloud 范围实装,当前 M3.5 不支持",
        )

    override fun setMode(newMode: PassphraseKeyWrapper.Mode) {
        throw UnsupportedOperationException(
            "SaasKeyWrapper 在 M4 muse-cloud 范围实装,当前 M3.5 不支持",
        )
    }

    override fun deleteMasterKey() =
        throw UnsupportedOperationException(
            "SaasKeyWrapper 在 M4 muse-cloud 范围实装,当前 M3.5 不支持",
        )
}
