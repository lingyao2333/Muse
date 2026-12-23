// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// UserModel + UserModelManager — 用户主动导入的模型管理(Sprint 27.9)
//
// 用户导入路径(模式 2):
//   - iOS:UIDocumentPickerViewController / Share Sheet / AirDrop
//   - Android:Storage Access Framework / ACTION_OPEN_DOCUMENT
//   - Desktop:文件拖入 / URL 粘贴
//
// 导入后:
//   - 验证 sha256(可选签名)
//   - 复制到 user_imports/<name>-<timestamp>.<ext>
//   - 加入 UserModelManager 列表
//   - 用户可选激活

package com.muse.plugin.rsi

import kotlinx.serialization.Serializable
import java.io.File

/**
 * 用户导入的模型
 */
@Serializable
data class UserModel(
    /** 唯一 ID(基于 sha256[:16] + timestamp) */
    val id: String,

    /** 显示名(从文件名提取) */
    val displayName: String,

    /** 文件路径(user_imports/ 内) */
    val filePath: String,

    /** 文件大小 bytes */
    val sizeBytes: Long,

    /** SHA-256 hex */
    val sha256: String,

    /** 来源(import / airdrop / url / share) */
    val source: String,

    /** 平台(android-arm64 / ios-arm64 / ...) */
    val platform: String,

    /** 是否已激活 */
    val activated: Boolean = false,

    /** κ 度量(用户为该模型打分 0.0-1.0) */
    val kappa: Double = 0.0,

    /** 训练次数(本地 RSI 在该模型上的累积) */
    val trainingCount: Int = 0,

    /** 导入时间(unix nano) */
    val importedAt: Long = System.nanoTime(),

    /** 最后激活时间 */
    val lastActivatedAt: Long? = null,

    /** 备注(用户自定义) */
    val note: String? = null,

    /** 记忆 4.2:绑定的人格作用域(如 "persona-MASTER"),null = 未绑定 */
    val personaId: String? = null
) {
    val extension: String
        get() = filePath.substringAfterLast('.', missingDelimiterValue = "")

    val isCoreML: Boolean get() = extension == "mlmodelc" || extension == "mlmodel"
    val isTFLite: Boolean get() = extension == "tflite"
    val isONNX: Boolean get() = extension == "onnx"
}

/**
 * 模型来源
 */
enum class ImportSource(val wire: String) {
    FILE_PICKER("file_picker"),
    AIRDROP("airdrop"),
    URL("url"),
    SHARE_SHEET("share_sheet"),
    DRAG_DROP("drag_drop");

    companion object {
        fun fromWire(wire: String): ImportSource =
            values().firstOrNull { it.wire == wire } ?: FILE_PICKER
    }
}

/**
 * 模型列表 JSON 文件(user_imports/index.json)
 *
 * 用于持久化 UserModel 列表
 */
@Serializable
data class UserModelIndex(
    val models: List<UserModel> = emptyList(),
    val lastUpdated: Long = System.nanoTime()
)
