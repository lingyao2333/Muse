// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ContactProfileEntity — 好友档案 Room 实体(纯本地)
//
// 法规依据(关键):
// - R15:用户上传真人照片生成"分身/档案"前,必须取得被拍摄人明确同意
// - R3:禁止生成未成年形象档案
// - R5:生成的档案内容必须显式带"由 AI 生成"水印
// - R11:必须在实名认证后才能使用本功能
//
// 隐私约束:
// - 档案只本地保存,不上 MuseCloud
// - 不上鸿元基座(用户明确"当前平台不进行管理,仅作记录")
// - 原图不保存,只存 SHA-256 hash + 200px 缩略图
// - 一键删除档案 + 缩略图 + imageHash

package com.muse.feature.contact

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * 好友档案
 *
 * @param id UUID 主键
 * @param name 用户填的名字(可选,AI 不自动猜名字,避免识别真人)
 * @param imageHash 原图 SHA-256 hash(原图不存,只存 hash 校验)
 * @param imageThumbnailBase64 200px 缩略图(可一键删除)
 * @param analyzedFieldsJson AI 分析结果 JSON 字符串(性别/年龄/风格/性格)
 *        Room 不擅长 Map<String,String> TypeConverter,改成 String 字段手动 JSON 序列化
 * @param analyzedConfidence AI 整体置信度
 * @param aiProvider 实际调用的 AI Provider("doubao"/"wenxin"/"openai"/"manual")
 * @param consentAck 法规 R15:用户必须勾选"已获此人明确同意"
 * @param consentTimestamp 勾选时间戳
 * @param uploadTimestamp 档案创建时间
 * @param userId 绑定上传人(Muse user_id,本地 UUID)
 */
@Entity(tableName = "contact_profiles")
data class ContactProfileEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String? = null,
    val imageHash: String,
    val imageThumbnailBase64: String? = null,
    val analyzedFieldsJson: String = "{}",
    val analyzedConfidence: Float = 0f,
    val aiProvider: String,
    val consentAck: Boolean,
    val consentTimestamp: Long,
    val uploadTimestamp: Long = System.currentTimeMillis(),
    val userId: String,
)

