// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// LocalModelManager — 本地 GGUF 模型文件管理(Sprint 41 模型设置页数据层)
//
// 职责:
//   1. 扫描 filesDir/models/ 下的 .gguf 模型
//   2. SAF(uri)导入 + URL 流式下载(带进度)
//   3. 删除模型文件
//   4. 用户选中模型 DataStore 持久化
//   5. 启动时 resolveModelPath():选中 > 默认名 > 最大的 gguf
//
// 历史 bug 修复:原先 MuseLocalProvider.defaultModelPath() 硬编码
//   qwen3.8-1.5b-q4_k_m.gguf,与 MuseApp 提示推送的
//   dflash2-qwen38-27b-Q4_K_M.gguf 不一致 — 由 resolveModelPath() 统一。
//
// Sprint 43(2026-09-23)端侧模型迁移到 OpenBMB MiniCPM 系列:
//   - 默认改用 MiniCPM-2B-dpo-Q4_5.gguf(~1.5GB,中英双语,Samsung/高通 SoC 优化)
//   - 弃用 Qwen3-1.7B-Instruct / Qwen3.8-27B-DFlash2 系列(产品决策)

package com.muse.local

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private val Context.localModelDataStore by preferencesDataStore(name = "local_model_prefs")

@Singleton
class LocalModelManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    data class ModelFileInfo(
        val name: String,
        val sizeBytes: Long,
        val isSelected: Boolean,
    )

    sealed interface DownloadState {
        data object Idle : DownloadState
        data class Running(val progress: Float, val downloadedBytes: Long, val totalBytes: Long) : DownloadState
        data class Done(val fileName: String) : DownloadState
        data class Failed(val message: String) : DownloadState
    }

    val modelsDir: File get() = File(context.filesDir, "models").apply { mkdirs() }

    private val _downloadState = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val downloadState: StateFlow<DownloadState> = _downloadState.asStateFlow()

    private val selectedKey = stringPreferencesKey("selected_model_name")

    /** 用户在设置页选中的模型名(DataStore 持久化) */
    val selectedModelName: Flow<String?> =
        context.localModelDataStore.data.map { prefs -> prefs[selectedKey] }

    companion object {
        /** 官方默认模型(Sprint 43 切到 OpenBMB MiniCPM 系列) */
        const val DEFAULT_MODEL_NAME = "MiniCPM-2B-dpo-Q4_5.gguf"
        private const val MIN_MODEL_BYTES = 100_000_000L // 与 MuseApp 加载阈值一致
    }

    /** 扫描 models 目录,返回按大小降序的模型列表(isSelected 由 ViewModel 合并) */
    fun listModels(): List<ModelFileInfo> {
        val files = modelsDir.listFiles { f -> f.isFile && f.name.endsWith(".gguf") } ?: emptyArray()
        return files.map { ModelFileInfo(it.name, it.length(), isSelected = false) }
            .sortedByDescending { it.sizeBytes }
    }

    /** 启动加载用:选中 > 默认名 > 最大的 .gguf(挂起,启动协程内调用) */
    suspend fun resolveModelPath(): String? {
        val selected = context.localModelDataStore.data.map { it[selectedKey] }.first()
        val candidates = modelsDir.listFiles { f -> f.isFile && f.name.endsWith(".gguf") }
            ?.filter { it.length() >= MIN_MODEL_BYTES }
            ?.sortedByDescending { it.length() } ?: emptyList()
        val chosen = candidates.firstOrNull { it.name == selected }
            ?: candidates.firstOrNull { it.name == DEFAULT_MODEL_NAME }
            ?: candidates.firstOrNull()
        return chosen?.absolutePath
    }

    suspend fun setSelectedModel(name: String) {
        context.localModelDataStore.edit { it[selectedKey] = name }
    }

    /** SAF 导入:从 content uri 流式拷贝到 models 目录 */
    suspend fun importFromUri(uri: Uri): Result<ModelFileInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val displayName = resolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null, null, null,
            )?.use { cursor ->
                val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
            } ?: "imported-${System.currentTimeMillis()}.gguf"
            val fileName = if (displayName.endsWith(".gguf")) displayName else "$displayName.gguf"
            val dest = File(modelsDir, fileName)
            resolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { out -> input.copyTo(out, DEFAULT_BUFFER_SIZE * 16) }
            } ?: error("无法打开所选文件")
            require(dest.length() >= MIN_MODEL_BYTES) { "文件过小(${dest.length()} B),不是有效模型" }
            ModelFileInfo(dest.name, dest.length(), isSelected = false)
        }
    }

    /** URL 流式下载到 models 目录(OkHttp,带进度回调)— Sprint 41 暂禁 */
    suspend fun downloadFromUrl(url: String): Result<ModelFileInfo> =
        Result.failure(UnsupportedOperationException("URL 下载暂未启用,请用「选择文件」从本机导入"))

    suspend fun deleteModel(name: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val f = File(modelsDir, name)
            check(f.exists()) { "文件不存在" }
            check(f.delete()) { "删除失败" }
            val selected = context.localModelDataStore.data.map { it[selectedKey] }.first()
            if (selected == name) {
                context.localModelDataStore.edit { it.remove(selectedKey) }
            }
        }
    }
}
