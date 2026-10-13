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

    /** Sprint 59 C5:下载取消旗标(读循环每块检查) */
    private val downloadCancelled = java.util.concurrent.atomic.AtomicBoolean(false)

    /** 当前解析到的模型文件名(resolveModelPath 后更新;UI 徽标显示用) */
    private val _activeModelName = MutableStateFlow<String?>(null)
    val activeModelName: StateFlow<String?> = _activeModelName.asStateFlow()

    private val selectedKey = stringPreferencesKey("selected_model_name")

    /** 用户在设置页选中的模型名(DataStore 持久化) */
    val selectedModelName: Flow<String?> =
        context.localModelDataStore.data.map { prefs -> prefs[selectedKey] }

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

    /**
     * 这些文件名属于语音识别包,**不是聊天模型**。
     *
     * 必须排除,否则会出很难查的错:resolveModelPath() 的兜底规则是
     * "选中 > 默认名 > 最大的 .gguf",而 Qwen3-ASR-0.6B(804MB)比
     * Qwen3.5-0.8B(532MB)还大 —— 一旦用户装了语音包又没手动选过模型,
     * 启动就会把 ASR 模型当聊天模型加载,而它没有对应的
     * `<stem>-mmproj.gguf`,于是"语音能转写、聊天全废"。
     * (2026-10-13 装 ASR 包后首次启动实锤)
     */
    private fun isAsrPackFile(name: String): Boolean =
        AsrModelCatalog.list().any { it.modelFileName == name || it.projectorFileName == name }

    /** 扫描 models 目录,返回按大小降序的**聊天模型**列表(语音包文件已排除) */
    fun listModels(): List<ModelFileInfo> {
        val files = modelsDir.listFiles { f ->
            f.isFile && f.name.endsWith(".gguf") && !isAsrPackFile(f.name)
        } ?: emptyArray()
        return files.map { ModelFileInfo(it.name, it.length(), isSelected = false) }
            .sortedByDescending { it.sizeBytes }
    }

    /** 启动加载用:选中 > 默认名 > 最大的聊天模型 .gguf(语音包文件已排除) */
    suspend fun resolveModelPath(): String? {
        val selected = context.localModelDataStore.data.map { it[selectedKey] }.first()
        val candidates = modelsDir.listFiles { f ->
            f.isFile && f.name.endsWith(".gguf") &&
                !isAsrPackFile(f.name) &&
                f.length() >= MIN_MODEL_BYTES
        }?.sortedByDescending { it.length() } ?: emptyList()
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
            check(!dest.exists()) { "同名模型已存在: $fileName(请先在列表中删除)" }
            resolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { out -> input.copyTo(out, DEFAULT_BUFFER_SIZE * 16) }
            } ?: error("无法打开所选文件")
            require(dest.length() >= MIN_MODEL_BYTES) { "文件过小(${dest.length()} B),不是有效模型" }
            require(isGgufMagic(dest)) { "文件不是有效的 GGUF 模型(magic 校验失败)" }
            ModelFileInfo(dest.name, dest.length(), isSelected = false)
        }
    }

    /**
     * URL 流式下载到 models 目录(Sprint 58 启用;Sprint 41-57 为 stub)
     *
     * - 文件名取 URL 末段(URL 解码),非 .gguf 后缀自动补
     * - 先写 .part 临时文件,完成后原子重命名;失败/取消清理残留
     * - 进度经 [downloadState] 暴露(Running/Done/Failed);[cancelDownload] 可中断
     * - 校验:大小 ≥ MIN_MODEL_BYTES + GGUF magic("GGUF" 前 4 字节)
     * - 重名防护:目标已存在直接报错(不静默覆盖)
     */
    suspend fun downloadFromUrl(url: String): Result<ModelFileInfo> = withContext(Dispatchers.IO) {
        val name = url.substringBefore('?').substringAfterLast('/')
            .let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
            .ifBlank { "downloaded-${System.currentTimeMillis()}.gguf" }
            .let { if (it.endsWith(".gguf")) it else "$it.gguf" }
        val dest = File(modelsDir, name)
        val part = File(modelsDir, "$name.part")
        downloadCancelled.set(false)
        runCatching {
            check(!dest.exists()) { "同名模型已存在: $name(请先在列表中删除)" }
            _downloadState.value = DownloadState.Running(0f, 0, -1)
            val client = okhttp3.OkHttpClient.Builder()
                .connectTimeout(java.time.Duration.ofSeconds(20))
                .readTimeout(java.time.Duration.ofSeconds(60))
                .build()
            client.newCall(okhttp3.Request.Builder().url(url.trim()).build()).execute().use { resp ->
                require(resp.isSuccessful) { "HTTP ${resp.code}(检查 URL / 网络)" }
                val body = resp.body ?: error("空响应")
                val total = body.contentLength()
                require(total <= 0L || total >= MIN_MODEL_BYTES) { "文件过小($total B),不是有效模型" }
                var copied = 0L
                var lastReport = 0L
                body.byteStream().use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(DEFAULT_BUFFER_SIZE * 32)
                        while (true) {
                            if (downloadCancelled.get()) throw IllegalStateException("已取消")
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            copied += n
                            if (total > 0 && copied - lastReport >= 1_000_000) {
                                lastReport = copied
                                _downloadState.value = DownloadState.Running(copied.toFloat() / total, copied, total)
                            }
                        }
                    }
                }
                require(copied >= MIN_MODEL_BYTES) { "下载不完整($copied B)" }
                require(isGgufMagic(part)) { "文件不是有效的 GGUF 模型(magic 校验失败)" }
                check(part.renameTo(dest)) { "重命名失败" }
                _downloadState.value = DownloadState.Done(dest.name)
                ModelFileInfo(dest.name, dest.length(), isSelected = false)
            }
        }.onFailure {
            part.delete()
            _downloadState.value = DownloadState.Failed(it.message ?: "下载失败")
        }
    }

    /** Sprint 59 C5:取消进行中的下载(读循环每块检查,抛"已取消") */
    fun cancelDownload() {
        downloadCancelled.set(true)
    }

    /** GGUF magic 校验:文件前 4 字节必须为 "GGUF" */
    private fun isGgufMagic(f: File): Boolean = runCatching {
        f.inputStream().use { ins ->
            val b = ByteArray(4)
            var n = 0
            while (n < 4) {
                val r = ins.read(b, n, 4 - n)
                if (r < 0) break
                n += r
            }
            n == 4 && String(b, Charsets.US_ASCII) == "GGUF"
        }
    }.getOrDefault(false)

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
