// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// LoRARepository — LoRA adapter 管理(Sprint 27.11)
//
// 职责:
//   - 存储 LoRA adapter 文件(本地)
//   - 索引管理(已应用 / 可用)
//   - 持久化(Sprint 27.9+ 用 JSON index)
//   - 用户导入 / 端侧训练 / 云端推送 三种来源统一管理

package com.muse.plugin.rsi

import com.muse.plugin.LoRAInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * LoRA 索引条目
 */
@Serializable
data class LoRAIndexEntry(
    val id: String,
    val info: LoRAInfo,
    val active: Boolean = false
)

/**
 * LoRA 索引(本地持久化)
 */
@Serializable
data class LoRAIndex(
    val entries: List<LoRAIndexEntry> = emptyList(),
    val activeId: String? = null,
    val updatedAt: Long = System.nanoTime()
)

/**
 * LoRARepository — LoRA adapter 仓库
 *
 * 目录布局:
 *   <root>/lora_adapters/
 *     <uuid>.bin        # LoRA 文件
 *     index.json        # 索引
 *
 * 数据流向:
 *   - 端侧训练 → trainer.TrainLoRA → loraFile → 注册到 repository
 *   - 用户导入 → UserModelManager.importFile → 包装为 LoRA
 *   - 云端推送 → PushClient.ReceivePush → 保存为 LoRA 文件
 */
class LoRARepository(
    private val rootDir: File,
    private val maxAdapters: Int = 20
) {
    private val loraDir: File = File(rootDir, "lora_adapters").apply { mkdirs() }
    private val indexFile: File = File(loraDir, "index.json")
    private val lock = ReentrantLock()
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private var index: LoRAIndex = loadIndex()

    /**
     * 注册一个 LoRA adapter(训练产出 / 导入 / 推送)
     */
    fun register(loraFile: File, source: String, baseModelId: String, kappa: Double = 0.0): LoRAInfo {
        if (!loraFile.exists()) {
            throw IllegalArgumentException("LoRA file not found: $loraFile")
        }
        lock.withLock {
            val id = UUID.randomUUID().toString()
            val storedFile = File(loraDir, "$id.bin")
            loraFile.copyTo(storedFile, overwrite = true)

            val info = LoRAInfo(
                name = storedFile.nameWithoutExtension,
                file = storedFile.absolutePath,
                sizeBytes = storedFile.length(),
                createdAt = System.nanoTime(),
                source = source,
                baseModelId = baseModelId,
                kappa = kappa
            )

            val newEntry = LoRAIndexEntry(id = id, info = info)
            val newEntries = (index.entries + newEntry).takeLast(maxAdapters)
            index = index.copy(
                entries = newEntries,
                updatedAt = System.nanoTime()
            )
            saveIndex()
            return info
        }
    }

    /**
     * 列出所有 LoRA
     */
    fun listAll(): List<LoRAInfo> = lock.withLock {
        index.entries.map { it.info }
    }

    /**
     * 列出可用的 LoRA(非激活的)
     */
    fun listAvailable(): List<LoRAInfo> = lock.withLock {
        index.entries.filter { !it.active }.map { it.info }
    }

    /**
     * 获取当前激活的 LoRA
     */
    fun getActive(): LoRAInfo? = lock.withLock {
        index.entries.firstOrNull { it.active }?.info
    }

    /**
     * 设置激活的 LoRA(单一激活 — 一时刻一个 LoRA)
     */
    fun setActive(loraId: String): LoRAInfo = lock.withLock {
        val target = index.entries.firstOrNull { it.id == loraId }
            ?: throw IllegalArgumentException("LoRA not found: $loraId")

        val newEntries = index.entries.map { entry ->
            entry.copy(active = entry.id == loraId)
        }
        index = index.copy(
            entries = newEntries,
            activeId = loraId,
            updatedAt = System.nanoTime()
        )
        saveIndex()
        target.info
    }

    /**
     * 停用当前 LoRA(回退到 base model)
     */
    fun deactivate() = lock.withLock {
        val newEntries = index.entries.map { it.copy(active = false) }
        index = index.copy(
            entries = newEntries,
            activeId = null,
            updatedAt = System.nanoTime()
        )
        saveIndex()
    }

    /**
     * 删除一个 LoRA(磁盘 + 索引)
     */
    fun delete(loraId: String): Boolean = lock.withLock {
        val target = index.entries.firstOrNull { it.id == loraId }
        if (target == null) return@withLock false

        // 删除文件
        val file = File(target.info.file)
        if (file.exists()) file.delete()

        // 删除索引
        val newEntries = index.entries.filter { it.id != loraId }
        val newActiveId = if (index.activeId == loraId) null else index.activeId
        index = index.copy(
            entries = newEntries,
            activeId = newActiveId,
            updatedAt = System.nanoTime()
        )
        saveIndex()
        true
    }

    /**
     * 更新 κ(RSI 训练后)
     */
    fun updateKappa(loraId: String, kappa: Double): Boolean = lock.withLock {
        val newEntries = index.entries.map { entry ->
            if (entry.id == loraId) {
                entry.copy(info = entry.info.copy(kappa = kappa.coerceIn(0.0, 1.0)))
            } else entry
        }
        index = index.copy(entries = newEntries, updatedAt = System.nanoTime())
        saveIndex()
        true
    }

    /**
     * 加载现有索引
     */
    private fun loadIndex(): LoRAIndex {
        if (!indexFile.exists()) return LoRAIndex()
        return try {
            json.decodeFromString<LoRAIndex>(indexFile.readText())
        } catch (e: Exception) {
            LoRAIndex()
        }
    }

    /**
     * 持久化
     */
    private fun saveIndex() {
        indexFile.writeText(json.encodeToString(index))
    }
}
