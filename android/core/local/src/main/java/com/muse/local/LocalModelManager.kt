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
// Sprint 44(2026-09-23)端侧模型最终选择 = TinyLlama-1.1B-Chat-v1.0 Q4_K_M(~0.7GB):
//   - 三次试错: Qwen2.5 → Qwen1.5 → TinyLlama
//   - 第一次选 Qwen2.5-1.5B-Instruct,Muse 的 llama.cpp v0.4.0 不支持新架构
//   - 第二次选 Qwen1.5-1.8B-Chat,Muse llama.cpp v0.4.0 加载也失败(GGUF metadata 不匹配)
//   - 第三次选 TinyLlama-1.1B-Chat(Meta Llama2 架构简化版):
//     * HuggingFace 官方 GGUF(社区维护的 TheBloke/TinyLlama-1.1B-Chat-v1.0-GGUF)
//     * Llama2 架构,Muse llama.cpp v0.4.0 完美支持(发布时 Llama2 是主线)
//     * Q4_K_M 量化 ~0.7GB,适配 4GB+ RAM 安卓手机
//     * 从 hf-mirror.com/TheBloke/TinyLlama-1.1B-Chat-v1.0-GGUF 下载
//   - 中英文都支持,英文略强(Qwen 中文强但 Llama2 系列也支持中文 token)
//   - 1.1B 参数,小但端侧实用;后续可加 7B 模型作 desktop tier
//
// 弃用: Qwen3-1.7B / Qwen3.8-27B / MiniCPM-2B-dpo / Qwen2.5 / Qwen1.5 系列(都不被 llama.cpp v0.4.0 加载)

package com.muse.local

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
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

    /** 当前解析到的模型文件名(resolveModelPath 后更新;UI 徽标显示用) */
    private val _activeModelName = MutableStateFlow<String?>(null)
    val activeModelName: StateFlow<String?> = _activeModelName.asStateFlow()

    private val selectedKey = stringPreferencesKey("selected_model_name")
    private val cloudEnabledKey = booleanPreferencesKey("cloud_enabled")

    /** 用户在设置页选中的模型名(DataStore 持久化) */
    val selectedModelName: Flow<String?> =
        context.localModelDataStore.data.map { prefs -> prefs[selectedKey] }

    /**
     * Sprint 53:是否允许云端(MuseCloud remote 档)参与调度。
     * 对齐鸿元 hybrid dispatcher 三层流程(cache → 端侧 → 云端兜底):
     *   - true  → FastPathBackend 走 OFFLINE_FIRST(端侧优先,云端兜底)
     *   - false → OFFLINE(纯端侧,不发云端请求)
     * PRIVATE 人格永远 OFFLINE,不受此开关影响(FastPathBackend 铁律)。
     */
    val cloudEnabled: Flow<Boolean> =
        context.localModelDataStore.data.map { prefs -> prefs[cloudEnabledKey] ?: false }

    fun setCloudEnabled(on: Boolean) {
        ioScope.launch {
            context.localModelDataStore.edit { it[cloudEnabledKey] = on }
        }
    }

    private val ioScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )

    companion object {
        /**
         * 默认模型(Sprint 49 owner 方向:中文 instruct 模型)。
         * Qwen2.5-1.5B-Instruct Q4_K_M ~1.1GB,中英双语。
         * Sprint 44 "Qwen2.5 不被 llama.cpp v0.4.0 加载"结论被 Sprint 49 实测推翻
         * (当年 native .so 根本没编出来;v0.4.0 vendor 树含 2025 特性,Qwen2 架构完美支持,
         *  MuseLlamaRuntimeInstrumentedTest 3/3 PASS)
         */
        const val DEFAULT_MODEL_NAME = "qwen2.5-1.5b-instruct-q4_k_m.gguf"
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
        _activeModelName.value = chosen?.name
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
