// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SoftwareFallbackFileStore — emulator + debug only
//
// 为什么需要:
//   AndroidKeystoreFileStore 用 AndroidX security-crypto MasterKey,emulator 上
//   MasterKey 走 Keystore → RKPD timeout,跟 AndroidKeystoreKeyWrapper 同样的问题。
//
// 本实现:裸 FileInputStream / FileOutputStream(无加密)。
// ⚠️ 安全妥协:wrapped key 在 emulator 上是裸密文存储,**仅 emulator + debug**。
//   release build / 真机走 AndroidKeystoreFileStore。

package com.muse.memory.crypto

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 软件裸文件存储(emulator + debug only)
 */
@Singleton
class SoftwareFallbackFileStore @Inject constructor(
    @ApplicationContext private val context: Context,
) : SecureFileStore {
    companion object {
        private const val KEYSTORE_DIR = "keystore"
    }

    private val baseDir: File = File(context.filesDir, KEYSTORE_DIR).apply { mkdirs() }

    override suspend fun writeBytes(filename: String, data: ByteArray) =
        withContext(Dispatchers.IO) {
            val file = File(baseDir, filename)
            file.writeBytes(data)
        }

    override suspend fun readBytes(filename: String): ByteArray? =
        withContext(Dispatchers.IO) {
            val file = File(baseDir, filename)
            if (!file.exists()) return@withContext null
            file.readBytes()
        }

    override fun delete(filename: String) {
        File(baseDir, filename).delete()
    }

    override fun exists(filename: String): Boolean = File(baseDir, filename).exists()
}
