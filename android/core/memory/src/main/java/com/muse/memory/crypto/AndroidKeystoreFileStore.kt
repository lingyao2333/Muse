// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// AndroidKeystoreFileStore — SecureFileStore 的生产实现
// 原 SecureFileStore 行为,只是包名改了 + 实现 SecureFileStore 接口
//
// API 注:androidx.security:security-crypto:1.0.0 stable 用 MasterKeys(复数)
// + getOrCreate(KeyGenParameterSpec) → 返回 master key alias,作为 EncryptedFile
// 构造的第 3 个参数。1.1.0-alpha06+ 才引入 MasterKey 单数类,M3 选 1.0.0 stable
// 锁定 alpha 风险。

package com.muse.memory.crypto

import android.content.Context
import androidx.security.crypto.EncryptedFile
import androidx.security.crypto.MasterKeys
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android Keystore 加密文件存储(EncryptedFile 包装)
 *
 * 用途:把 PassphraseKeyWrapper.encrypt() 包装后的 32+12+16 字节密文
 * 持久化到 filesDir/keystore/ 目录下,KeySet 由 MasterKey 保护
 */
@Singleton
class AndroidKeystoreFileStore @Inject constructor(
    @ApplicationContext private val context: Context,
) : SecureFileStore {
    companion object {
        private const val KEYSTORE_DIR = "keystore"
    }

    private val baseDir: File = File(context.filesDir, KEYSTORE_DIR).apply { mkdirs() }

    private val masterKeyAlias: String by lazy {
        MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
    }

    override suspend fun writeBytes(filename: String, data: ByteArray) =
        withContext(Dispatchers.IO) {
            val file = File(baseDir, filename)
            if (file.exists()) file.delete()
            val encrypted = EncryptedFile.Builder(
                file,
                context,
                masterKeyAlias,
                EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB,
            ).build()
            encrypted.openFileOutput().use { out -> out.write(data) }
        }

    override suspend fun readBytes(filename: String): ByteArray? =
        withContext(Dispatchers.IO) {
            val file = File(baseDir, filename)
            if (!file.exists()) return@withContext null
            val encrypted = EncryptedFile.Builder(
                file,
                context,
                masterKeyAlias,
                EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB,
            ).build()
            encrypted.openFileInput().use { it.readBytes() }
        }

    override fun delete(filename: String) {
        File(baseDir, filename).delete()
    }

    override fun exists(filename: String): Boolean = File(baseDir, filename).exists()
}
