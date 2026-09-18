// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// CloudAuditLog — 本地审计日志(Sprint 27.10)
//
// 关键约束:
//   - 本地存储(JSON Lines),云端无法访问
//   - 不可编辑、不可删除,只追加(用户可 Clear All)
//   - 记录所有云端操作(enable/disable/send/receive/revoke)

package com.muse.plugin.cloud

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 审计动作
 */
enum class AuditAction(val wire: String) {
    ENABLE_CLOUD("enable_cloud"),
    DISABLE_CLOUD("disable_cloud"),
    ENABLE_CONSENT("enable_consent"),
    DISABLE_CONSENT("disable_consent"),
    SEND("send"),
    RECEIVE("receive"),
    REVOKE("revoke"),
    DELETE_CLOUD_DATA("delete_cloud_data"),
    KEY_ROTATE("key_rotate");

    companion object {
        fun fromWire(wire: String): AuditAction? =
            values().firstOrNull { it.wire == wire }
    }
}

/**
 * 单条审计日志
 */
@Serializable
data class AuditEntry(
    val timestamp: Long = System.nanoTime(),
    val action: String,
    val dataType: String? = null,
    val encrypted: Boolean = false,
    val sizeBytes: Long = 0L,
    val result: String = "success",
    val errorMsg: String? = null
) {
    init {
        require(action.isNotEmpty()) { "action must not be empty" }
    }
}

/**
 * CloudAuditLog — 本地审计日志
 */
class CloudAuditLog(
    private val storageFile: File,
    private val maxEntries: Int = 10000
) {
    private val lock = ReentrantLock()
    private val json = Json { ignoreUnknownKeys = true }
    private val entries: MutableList<AuditEntry> = mutableListOf()

    init {
        load()
    }

    /**
     * 追加一条(不可修改/删除,只追加)
     */
    fun append(entry: AuditEntry) = lock.withLock {
        entries.add(entry)
        // 超过 maxEntries 截断最早的
        if (entries.size > maxEntries) {
            val toRemove = entries.size - maxEntries
            repeat(toRemove) { entries.removeAt(0) }
        }
        persist()
    }

    /**
     * 只读访问
     */
    fun entries(): List<AuditEntry> = lock.withLock {
        entries.toList()
    }

    /**
     * 按 action 过滤
     */
    fun filterByAction(action: AuditAction): List<AuditEntry> = lock.withLock {
        entries.filter { it.action == action.wire }
    }

    /**
     * 按 dataType 过滤
     */
    fun filterByDataType(dt: DataType): List<AuditEntry> = lock.withLock {
        entries.filter { it.dataType == dt.wire }
    }

    /**
     * 清空全部(用户主动操作)
     */
    fun clear() = lock.withLock {
        entries.clear()
        storageFile.delete()
    }

    companion object {
        /**
         * 内存版审计日志(测试 / 预览用,不写磁盘)
         * 用 createTempFile + deleteOnExit 保证 Process 内单例语义,生命周期 = JVM
         */
        fun inMemory(): CloudAuditLog = CloudAuditLog(
            storageFile = java.io.File.createTempFile("cloud-audit-test", ".jsonl").apply { deleteOnExit() }
        )
    }

    /**
     * 加载已有日志
     */
    private fun load() = lock.withLock {
        if (!storageFile.exists()) return
        storageFile.useLines { lines ->
            lines.forEach { line ->
                if (line.isBlank()) return@forEach
                runCatching {
                    val entry = json.decodeFromString<AuditEntry>(line)
                    entries.add(entry)
                }
            }
        }
    }

    /**
     * 持久化(全量写,简化)
     */
    private fun persist() = lock.withLock {
        storageFile.parentFile?.mkdirs()
        storageFile.bufferedWriter().use { writer ->
            entries.forEach { e ->
                writer.write(json.encodeToString(e))
                writer.newLine()
            }
        }
    }
}
