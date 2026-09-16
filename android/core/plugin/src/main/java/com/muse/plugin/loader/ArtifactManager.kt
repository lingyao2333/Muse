// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ArtifactManager — atomic swap + 备份 + 回滚(Sprint 27.3)
//
// 目录布局:
//   <pluginsRoot>/
//     active.json                    # 当前激活版本
//     rollback/                       # 历史版本备份(最多 N 个)
//       v45.27-abc123.so
//     pending/                        # 下载中
//       incoming_<uuid>.so
//     active/                         # 当前可用(已验签 + sandbox pass)
//       grandsource-inference-v45.30.so
//     user_imports/                   # 用户主动导入(Sprint 27.9)
//       qwen_7b.mlmodelc
//     models/                         # ML 模型(CoreML/TFLite)
//       l1_v1.24.mlmodelc
//     rules/                          # WASM 规则
//       decide_v1.24.wasm

package com.muse.plugin.loader

import android.util.Log
import com.muse.plugin.PluginManifest
import java.io.File
import java.util.UUID

/**
 * ArtifactManager — 管理 plugin artifacts 的存储 + atomic swap + 备份
 */
class ArtifactManager(
    private val pluginsRoot: File,
    private val maxRollbackVersions: Int = 3
) {
    private val activeDir: File = File(pluginsRoot, "active").apply { mkdirs() }
    private val rollbackDir: File = File(pluginsRoot, "rollback").apply { mkdirs() }
    private val pendingDir: File = File(pluginsRoot, "pending").apply { mkdirs() }
    private val activeConfigFile: File = File(pluginsRoot, "active.json")

    init {
        pluginsRoot.mkdirs()
    }

    /**
     * atomic swap:把 artifact 移到 active 路径
     *
     * 流程:
     *   1) 同 version+hash 已存在 → 跳过(返回 existing path)
     *   2) 同 version 不同 hash → 备份老版本到 rollback/,清空 active
     *   3) 新 version → 直接 atomic rename 到 active/
     */
    fun swap(manifest: PluginManifest, artifactPath: String): String {
        val src = File(artifactPath)
        require(src.exists()) { "artifact not found: $artifactPath" }

        val targetName = "${manifest.name}-${manifest.version}.${getExtension(manifest)}"
        val targetPath = File(activeDir, targetName)

        // 1) 同 sha256 跳过
        if (targetPath.exists()) {
            val existingHash = sha256(targetPath)
            if (existingHash == manifest.artifact.sha256) {
                Log.i(TAG, "artifact already exists, skip: $targetName")
                return targetPath.absolutePath
            }
        }

        // 2) 同 version 不同 hash → 备份老版本
        if (targetPath.exists()) {
            backupExisting(targetPath, manifest)
        }

        // 3) atomic rename 到 active/
        // 先写到 .tmp,再 rename(部分写入保护)
        val tmpPath = File(activeDir, "$targetName.tmp")
        if (tmpPath.exists()) tmpPath.delete()
        if (!src.copyTo(tmpPath, overwrite = false).exists()) {
            throw LoaderException("failed to copy artifact to tmp")
        }
        // atomic rename(Windows 上需先删除 target)
        if (targetPath.exists()) {
            targetPath.delete()
        }
        if (!tmpPath.renameTo(targetPath)) {
            tmpPath.delete()
            throw LoaderException("failed to atomic rename $tmpPath -> $targetPath")
        }

        // 4) 写 active.json
        writeActiveConfig(manifest, targetPath)

        Log.i(TAG, "swapped artifact: ${targetPath.name}")
        return targetPath.absolutePath
    }

    /**
     * 备份当前版本到 rollback/
     */
    private fun backupExisting(existing: File, manifest: PluginManifest) {
        val backupName = "${manifest.name}-${manifest.version}-${existingSha8(existing)}.bak"
        val backupPath = File(rollbackDir, backupName)
        if (existing.renameTo(backupPath)) {
            Log.i(TAG, "backed up: ${existing.name} -> ${backupPath.name}")
        }

        // 限制 rollback 数量
        cleanupOldRollbacks(manifest.name)
    }

    /**
     * 清理超过 maxRollbackVersions 的老版本
     */
    private fun cleanupOldRollbacks(pluginName: String) {
        val backups = rollbackDir.listFiles { f ->
            f.name.startsWith("$pluginName-")
        } ?: return
        if (backups.size > maxRollbackVersions) {
            backups.sortedBy { it.lastModified() }
                .take(backups.size - maxRollbackVersions)
                .forEach { it.delete() }
        }
    }

    /**
     * 写 active.json
     */
    private fun writeActiveConfig(manifest: PluginManifest, finalPath: File) {
        val config = ActiveConfig(
            name = manifest.name,
            version = manifest.version,
            finalPath = finalPath.absolutePath,
            activatedAt = System.currentTimeMillis()
        )
        val tmp = File(activeConfigFile.absolutePath + ".tmp")
        tmp.writeText(toJson(config))
        // Windows 上 renameTo 不能覆盖现有文件,先删除 target
        if (activeConfigFile.exists()) {
            activeConfigFile.delete()
        }
        if (!tmp.renameTo(activeConfigFile)) {
            tmp.delete()
            throw LoaderException("failed to write active.json")
        }
    }

    /**
     * 读取当前 active config
     */
    fun readActiveConfig(): ActiveConfig? {
        if (!activeConfigFile.exists()) return null
        return try {
            fromJson(activeConfigFile.readText())
        } catch (e: Exception) {
            Log.w(TAG, "failed to read active.json: ${e.message}")
            null
        }
    }

    /**
     * 获取 pending 目录(用于下载中临时文件)
     */
    fun pendingDir(): File = pendingDir

    /**
     * 创建 pending 临时文件
     */
    fun newPendingFile(suffix: String = "so"): File {
        val name = "incoming-${UUID.randomUUID()}.$suffix"
        return File(pendingDir, name)
    }

    /**
     * 卸载指定 manifest(用于回滚)
     */
    fun uninstall(manifest: PluginManifest): Boolean {
        val targetName = "${manifest.name}-${manifest.version}.${getExtension(manifest)}"
        val targetPath = File(activeDir, targetName)
        val existed = targetPath.exists()
        if (existed) {
            targetPath.delete()
            Log.i(TAG, "uninstalled: ${targetPath.name}")
        }
        return existed
    }

    /**
     * 列出所有 active versions
     */
    fun listActive(): List<ActiveConfig> {
        return activeDir.listFiles()?.mapNotNull { file ->
            // 解析文件名获取 version
            val match = Regex("^(.+)-(\\d+\\.\\d+\\.\\d+(?:-[a-zA-Z0-9.-]+)?)\\.(.+)$")
                .matchEntire(file.name)
            if (match != null) {
                ActiveConfig(
                    name = match.groupValues[1],
                    version = match.groupValues[2],
                    finalPath = file.absolutePath,
                    activatedAt = file.lastModified()
                )
            } else null
        } ?: emptyList()
    }

    /**
     * 列出 rollback versions
     */
    fun listRollback(): List<File> {
        return rollbackDir.listFiles()?.toList() ?: emptyList()
    }

    private fun getExtension(manifest: PluginManifest): String {
        // artifact.platform 是 string,需要按字符串匹配
        val p = manifest.artifact.platform
        return when (p) {
            "android-arm64", "android-x86_64", "linux-amd64", "harmonyos-arm64" -> "so"
            "ios-arm64", "darwin-universal" -> "dylib"
            "windows-amd64" -> "dll"
            else -> "so"  // 默认
        }
    }

    private fun sha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(8192)
            var read = stream.read(buffer)
            while (read != -1) {
                digest.update(buffer, 0, read)
                read = stream.read(buffer)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun existingSha8(file: File): String = sha256(file).take(8)

    private fun toJson(config: ActiveConfig): String {
        // 简单 JSON 序列化(避免引入额外依赖)
        return """{"name":"${config.name}","version":"${config.version}","finalPath":"${config.finalPath}","activatedAt":${config.activatedAt}}"""
    }

    private fun fromJson(json: String): ActiveConfig {
        // 极简 JSON 解析
        val name = Regex(""""name":"([^"]+)"""").find(json)?.groupValues?.get(1) ?: ""
        val version = Regex(""""version":"([^"]+)"""").find(json)?.groupValues?.get(1) ?: ""
        val finalPath = Regex(""""finalPath":"([^"]+)"""").find(json)?.groupValues?.get(1) ?: ""
        val activatedAt = Regex(""""activatedAt":(\d+)""").find(json)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        return ActiveConfig(name, version, finalPath, activatedAt)
    }

    companion object {
        private const val TAG = "ArtifactManager"
    }
}

/**
 * 当前激活配置
 */
data class ActiveConfig(
    val name: String,
    val version: String,
    val finalPath: String,
    val activatedAt: Long
)

/**
 * Loader 异常
 */
class LoaderException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
