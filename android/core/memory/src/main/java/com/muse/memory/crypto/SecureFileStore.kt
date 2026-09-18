// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SecureFileStore — wrapped key 文件持久化抽象接口
//
// 设计动机:
//   生产环境用 AndroidX security-crypto (EncryptedFile + MasterKey 派生 key)。
//   emulator 上 MasterKey 也走 Keystore → RKPD timeout,需要 fallback。
//
// 实现:
//   - AndroidKeystoreFileStore  — 生产(原 SecureFileStore 行为)
//   - SoftwareFallbackFileStore — emulator + debug(裸文件)
//
// M4 muse-cloud 范围:可加 SaasFileStore 走云端同步。

package com.muse.memory.crypto

/**
 * wrapped key 文件持久化抽象
 *
 * 写入字节到 filesDir/keystore/<filename> 并加密(生产实现用 EncryptedFile)
 * 读取时解密回原字节。
 */
interface SecureFileStore {
    /** 写入字节 */
    suspend fun writeBytes(filename: String, data: ByteArray)

    /** 读取字节(不存在返 null) */
    suspend fun readBytes(filename: String): ByteArray?

    /** 删文件 */
    fun delete(filename: String)

    /** 文件是否存在 */
    fun exists(filename: String): Boolean
}
