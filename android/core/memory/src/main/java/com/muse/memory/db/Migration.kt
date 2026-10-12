// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Migration.kt — Room schema migration 定义
//
// M2-B.5: Migration 1 → 2,仅升 version,无 schema 字段变化。
// M2-Phase-B.5+ GAP-7:Migration 2 → 3,加 8 个鸿元独有字段对齐 v1.1 JSON Schema。
// 详见 docs/Hongyuan-CABI-gaps.md §缺口 7。
//
// 使用方式:在 MemoryModule.kt 中追加 `.addMigrations(MIGRATION_2_3)`。

package com.muse.memory.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // M2-B.5: 仅升 version,无 schema 变更,空实现
        // Room 框架自身会处理 user_version 切换
    }
}

/**
 * Migration 2 → 3:GAP-7 schema 对齐
 *
 * 加 8 列:
 *   entry_uuid TEXT           — 鸿元 entry UUID(Muse Room PK 仍是 Long)
 *   decay REAL DEFAULT 0.0    — 鸿元独有衰减率(0=永不衰减,1=立即衰减)
 *   trust_status TEXT DEFAULT 'UNVERIFIED' — 反投毒状态
 *   risk_score REAL           — 鸿元 guard 评分(可空)
 *   links_json TEXT           — 关联 entry_id 列表(JSON 序列化)
 *   entities_json TEXT        — 命名实体列表(JSON 序列化)
 *   reviewed_by TEXT          — 审计人 / 模块
 *   review_notes TEXT         — 审计备注
 *
 * 加 2 索引:
 *   idx_memory_entry_uuid
 *   idx_memory_trust_status
 *
 * 注意:ALTER TABLE ADD COLUMN 在 SQLite 中支持默认值(简字面量:REAL/TEXT/INT),
 * 不支持 DEFAULT (expression) 或 DEFAULT (function)。
 * DEFAULT 'UNVERIFIED' 是字符串字面量,合法。
 * DEFAULT 0.0 是数字字面量,合法。
 *
 * SQLCipher 兼容性:本 migration 在 SQLCipher 加密的 muse.db 上执行,
 * ALTER TABLE ADD COLUMN 在 SQLCipher 4.6.x 中验证过。
 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // 1. 加 8 列
        db.execSQL("ALTER TABLE memory_items ADD COLUMN entry_uuid TEXT")
        db.execSQL("ALTER TABLE memory_items ADD COLUMN decay REAL NOT NULL DEFAULT 0.0")
        db.execSQL(
            "ALTER TABLE memory_items ADD COLUMN trust_status TEXT NOT NULL DEFAULT 'UNVERIFIED'",
        )
        db.execSQL("ALTER TABLE memory_items ADD COLUMN risk_score REAL")
        db.execSQL("ALTER TABLE memory_items ADD COLUMN links_json TEXT")
        db.execSQL("ALTER TABLE memory_items ADD COLUMN entities_json TEXT")
        db.execSQL("ALTER TABLE memory_items ADD COLUMN reviewed_by TEXT")
        db.execSQL("ALTER TABLE memory_items ADD COLUMN review_notes TEXT")

        // 2. 加 2 索引(GAP-7 鸿元 release 后查 1:1 + 反投毒条目)
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_memory_entry_uuid ON memory_items(entry_uuid)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_memory_trust_status ON memory_items(trust_status)")
    }
}

/**
 * Migration 3 → 4:Sprint 58 消息来源列
 *
 * messages 加 1 列:
 *   source TEXT — 实际命中的 provider 类别(local / cache / remote-hongyuan),
 *                 UI 气泡角标"谁答的"用;inferencePath 只记路由决策不记命中档
 *
 * 旧行 source 为 NULL(历史消息未知来源,UI 显示时不追加角标)。
 */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN source TEXT")
    }
}

/**
 * Migration 4 → 5:Sprint 61 采集层附件落盘路径
 *
 * messages 加 1 列:
 *   attachment_uri TEXT — 附件复制进 app 私有目录后的绝对路径(IMAGE/VOICE 才有)
 *
 * 为什么存路径而不是 content:// URI:Photo Picker / FileProvider 返回的都是
 * 一次性 URI,App 重启后可能已被回收 —— 聊天历史里的缩略图会变空白。
 * 纯文本历史行该列为 NULL,气泡按 contentType 决定是否渲染附件,不受影响。
 */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN attachment_uri TEXT")
    }
}