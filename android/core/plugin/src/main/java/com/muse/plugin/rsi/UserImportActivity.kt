// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// UserImportActivity — Android Intent 入口(Sprint 27.9)
//
// 4 种触发方式 → 全部汇聚到 UserModelManager.importFile():
//   1. ACTION_OPEN_DOCUMENT(SAF 文件选择器)
//   2. ACTION_SEND(Share Sheet "Open in Muse")
//   3. ACTION_VIEW(content:// URI)
//   4. AirDrop / FileProvider
//
// 使用纯 Android API,无 androidx 依赖(轻量)
// 在 AndroidManifest.xml 注册:
//
//   <activity
//       android:name="com.muse.plugin.rsi.UserImportActivity"
//       android:exported="true"
//       android:launchMode="singleTask">
//       <intent-filter>
//           <action android:name="android.intent.action.SEND" />
//           <category android:name="android.intent.category.DEFAULT" />
//           <data android:mimeType="application/octet-stream" />
//       </intent-filter>
//       <intent-filter>
//           <action android:name="android.intent.action.VIEW" />
//           <category android:name="android.intent.category.DEFAULT" />
//           <data android:mimeType="all-types" />
//       </intent-filter>
//   </activity>

package com.muse.plugin.rsi

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream

/**
 * UserImportActivity — 处理来自外部的导入 intent
 */
class UserImportActivity : Activity() {

    companion object {
        private const val TAG = "UserImportActivity"
        private const val REQUEST_PICK_FILE = 0xC0DE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK_FILE && resultCode == RESULT_OK && data != null) {
            val uri = data.data
            if (uri != null) {
                handleImportUri(uri, ImportSource.FILE_PICKER)
            }
        }
        finish()
    }

    private fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val uri: Uri? = intent.getParcelableExtra(Intent.EXTRA_STREAM)
                if (uri != null) {
                    handleImportUri(uri, ImportSource.SHARE_SHEET)
                } else {
                    finish()
                }
            }
            Intent.ACTION_VIEW -> {
                intent.data?.let {
                    handleImportUri(it, ImportSource.AIRDROP)
                } ?: finish()
            }
            else -> {
                // 启动 picker 等待用户选择
                val pickIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    type = "*/*"
                    addCategory(Intent.CATEGORY_OPENABLE)
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                startActivityForResult(pickIntent, REQUEST_PICK_FILE)
                return
            }
        }
        finish()
    }

    /**
     * 处理 import URI(从 content:// 复制到 user_imports/)
     */
    private fun handleImportUri(uri: Uri, source: ImportSource) {
        try {
            val tempFile = copyUriToTemp(uri)
            val manager = UserModelManager(
                context = this,
                loader = null,
                pinnedKeyStore = null
            )
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    manager.importFile(tempFile, source)
                    Log.i(TAG, "imported from URI: $uri (source=$source)")
                } catch (e: Throwable) {
                    Log.e(TAG, "import failed", e)
                } finally {
                    tempFile.delete()
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "failed to handle URI: $uri", e)
        }
    }

    /**
     * 从 content:// 复制到临时文件
     */
    private fun copyUriToTemp(uri: Uri): File {
        val tempFile = File.createTempFile("import_", ".tmp", cacheDir)
        contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(tempFile).use { output ->
                input.copyTo(output)
            }
        } ?: throw IllegalStateException("cannot open URI: $uri")
        return tempFile
    }
}
