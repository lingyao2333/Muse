// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// core/memory — 记忆引擎(Phase B 填实)
//
// 详细规划见:
//   - .harness/docs/persona-protocol.md §2.4 (MemoryItem data class)
//   - docs/MVP_PATH.md §Phase B
//   - docs/architecture/data-model.md (Room schema)
//
// M1 占位:模块结构就位,Phase B 接入:
//   - Room schema (SQLCipher 整库加密)
//   - MemoryRepository (store/retrieve/edit/delete + 向量检索)
//   - Persona-scoped key 命名空间
//   - 显著度打分策略
//   - 双时态 (valid_time + transaction_time)

package com.muse.memory;
