// SPDX-License-Identifier: Hongyuan-Core-1.0
// Copyright (c) 2026 Hongyuan Team
//
// HongyuanV45Native — 鸿元 v45.3+ 新 C-ABI 的 JNA 绑定占位
//
// 背景:鸿元 v45.3+ PR-B 计划暴露 5 个新 C-ABI(GAP-1/2/3/5/7)。
// 本文件按 docs/Hongyuan-CABI-gaps.md v1.1 签名占位,等鸿元 PR-B 草稿后微调。
//
// 风险:签名变动 → 改本文件即可,不扩散到 Muse 业务代码(Muse 端只调 wrapper)。
//
// JNA 模式:沿用 HongyuanSDK.kt 的 readCString 内存契约(char* → Pointer → JVM String)。

package com.hongyuan.sdk.v45

import com.sun.jna.Library
import com.sun.jna.Pointer

/**
 * 鸿元 v45.3+ 新 C-ABI 函数(JNA 直连)
 *
 * GAP-1: RegisterHybridDispatcher(handle, cache, local, remote)
 *        注册 3 个 HybridProvider,dispatcher 自动降级 cache → local → remote
 *
 * GAP-2: MemoryStoreEntry(handle, entry_id, namespace, content,
 *                         embedding, embedding_dim, importance, decay,
 *                         provenance_json, valid_time_ms)
 *        写入一条 entry;25 字段全接受
 *
 * GAP-3: MemoryRetrieveByQuery(handle, query_text, namespace_filter,
 *                              top_k, min_score, use_vector_search)
 *        返回 JSON: [{entry_id, namespace, content, score, fromCache}, ...]
 *
 * GAP-5: DualModelDecide(handle, query_text, persona_json,
 *                        cloud_enabled, is_offline,
 *                        requires_memory, requires_tools)
 *        返回 JSON: {strategy, reason, privacyLevel, complexity}
 *
 * GAP-7: MemoryEntry schema(JSON Schema draft-7)— 见 docs/Hongyuan-CABI-gaps.md §缺口 7
 *        本文件不涉及 schema(契约层在 :core:protocol/hongyuan/MemoryEntry.kt)
 */
@Suppress("FunctionName", "unused")
internal interface HongyuanV45Native : Library {

    // GAP-1: Register HybridDispatcher(JSON config → 内部分发 cache/local/remote)
    // v45.29 Sprint 26:鸿元端实装为单 JSON 参,Muse 端跟随重构
    fun HongyuanSDK_RegisterHybridDispatcher(
        handle: Long,
        configJSON: String,
    ): Int

    // GAP-2: entry 级记忆存储(33 字段完整 JSON,GAP-7 schema validator 自动跑)
    // v45.29 Sprint 26:改单 JSON 参,包含完整 MemoryEntry(GAP-7 schema)
    //   - embedding 在 JSON 里以 [float,...] 数组表示,null/缺省 = 走 BM25
    // 返回:JSON 字符串 {entry_uuid, stored_at_ms, version} 或 "error: ..."
    fun HongyuanSDK_MemoryStoreEntry(
        handle: Long,
        entryJSON: String,
    ): Pointer?

    // GAP-3: entry 级记忆检索(单 JSON 参,内部 4 路 RRF 融合)
    // v45.29 Sprint 26:改单 JSON 参 {query, top_k, memory_type, options}
    // 返回:JSON 数组 [{entry_uuid, score, rank, match_type, content, trust_status}]
    fun HongyuanSDK_MemoryRetrieveByQuery(
        handle: Long,
        queryJSON: String,
    ): Pointer?

    // GAP-5: dual_model 决策(单 JSON 参,纯规则,< 10ms 延迟预算)
    // v45.29 Sprint 26:改单 JSON 参
    //   - 输入: { input, mode, privacy_level }  (mode = conservative|balanced|aggressive)
    //   - 输出: { should_delegate, strategy, confidence, reason, fallback_rule,
    //             fallback_chain, matched_rule, intent, mode }
    fun HongyuanSDK_DualModelDecide(
        handle: Long,
        inputJSON: String,
    ): Pointer?

    // GAP-4: MemoryEvolve(整数 threshold 触发,不是 JSON)
    // v45.29 Sprint 26.5:替代 fallback storeEntry 重写 — 直接调鸿端 Evolve
    //   - threshold > 0 走鸿元 EvolutionLoop.reviewThreshold
    //   - threshold <= 0 走 default 100
    // 返回:JSON 字符串(EvolveResult 全部字段)
    fun HongyuanSDK_MemoryEvolve(
        handle: Long,
        threshold: Int,
    ): Pointer?

    // GAP-12: MemoryReverseChainGet(单 JSON 参,反向引用链 BFS)
    // v45.29 Sprint 26.5:对齐鸿元 v45.24 Sprint 21 实装
    //   - 输入: { start_id, max_depth, link_types[] }
    //   - 输出: { start_id, max_depth, nodes[{entry_id, depth, link_type, via_link}], cycle, stats }
    fun HongyuanSDK_MemoryReverseChainGet(
        handle: Long,
        inputJSON: String,
    ): Pointer?

    // GAP-13: MemoryAdaptiveRank(单 JSON 参,自适应 ranker)
    // v45.29 Sprint 26.5:对齐鸿元 v45.24 Sprint 21 实装
    //   - 输入: { entries[{id, created_at_ms, access_count, importance_score, trust_status}],
    //            now_unix_ms, top_k, weights{recency, frequency, importance} }
    //   - 输出: { results[{entry_id, score, rank}], stats }
    fun HongyuanSDK_MemoryAdaptiveRank(
        handle: Long,
        inputJSON: String,
    ): Pointer?

    // GAP-14: PredicateCacheConfigure(单 JSON 参,谓词缓存配置)
    // v45.29 Sprint 26.5:对齐鸿元 v45.24 Sprint 21 实装
    //   - 输入: { capacity, ttl_seconds }  (0 → default;负值 → "error: validation failed")
    //   - 输出: { capacity, ttl_seconds_applied }
    fun HongyuanSDK_PredicateCacheConfigure(
        handle: Long,
        configJSON: String,
    ): Pointer?

    // GAP-14: PredicateCacheStats(无参,取当前 cache 统计)
    // v45.29 Sprint 26.5:对齐鸿元 v45.24 Sprint 21 实装
    //   - 输出: { capacity, size, hits, misses, evictions, expirations, hit_rate }
    fun HongyuanSDK_PredicateCacheStats(
        handle: Long,
    ): Pointer?

    // ============ Sprint 26.5 v45.30 (auto_tune.go) ============

    // HongyuanSDK_GetAutoTuneSuggestions:列出 L1 Data-RSI 算子提议的 suggestion
    // 单 JSON 参:{since_ms, until_ms, status_filter, min_confidence}
    // 返回 owned JSON cstring:{ suggestions[{id, kind, payload, confidence, status}],
    //                            count, auto_tune_stats } 或 "error: ..."
    fun HongyuanSDK_GetAutoTuneSuggestions(
        handle: Long,
        requestJSON: String,
    ): Pointer?

    // HongyuanSDK_AcceptSuggestion:原子提交一条 AutoTune suggestion 到 L1 pipeline
    // 单 JSON 参:{ suggestion_id, actor, scope, note }
    // 返回 owned JSON cstring:{ ok: bool, suggestion_id, applied_at_ms, status }
    fun HongyuanSDK_AcceptSuggestion(
        handle: Long,
        requestJSON: String,
    ): Pointer?

    // ============ Sprint 27 P0-1 v45.31 (scheduler.go) ============

    // HongyuanSDK_TriggerAutoTune:主动触发一次 auto-tune cycle
    // 单 JSON 参:{ mode: "on_demand" | "on_feedback" | "daily" }
    //   - on_demand:即立即跑,本地默认
    //   - on_feedback:feedback 到达阈值后跑
    //   - daily:24h 周期跑(cap 保护)
    // 返回 owned JSON cstring trigger envelope:
    //   { ok: bool, trigger_status: "ok" | "busy" | "cap_hit" | "cooldown" | "error",
    //     mode, started_at_ms, finished_at_ms?, scheduler_stats{...} }
    // 即使 handle 失效或入参 nil 也走 envelope,不抛 C 返回码
    fun HongyuanSDK_TriggerAutoTune(
        handle: Long,
        requestJSON: String,
    ): Pointer?

    // ============ Sprint 21 v45.24 GAP-13 (cognitive_orchestrator.go) ============

    // HongyuanSDK_CognitiveOrchestratorDecide:认知编排决策(PFC charge + fatigue + reward)
    // 单 JSON 参:{ query, complexity, fatigue, reward }
    // 返回 owned JSON cstring:{ mode, base_cost, adjusted_cost, estimated_latency_ms,
    //                            reason, mood_valence, mood_intensity, pfc_charge_count }
    fun HongyuanSDK_CognitiveOrchestratorDecide(
        handle: Long,
        requestJSON: String,
    ): Pointer?

    // HongyuanSDK_CognitiveOrchestratorDecideBatch:批量 Decide(避免 N 次 round-trip)
    // 单 JSON 参:{ samples: [{query, complexity, fatigue, reward}, ...] }
    // 返回 owned JSON cstring:{ decisions: [cognitiveDecisionJSON, ...], count }
    fun HongyuanSDK_CognitiveOrchestratorDecideBatch(
        handle: Long,
        requestJSON: String,
    ): Pointer?

    // ============ Sprint 27 Plugin SPI 占位 (plugin_entry.go) ============

    // HongyuanSDK_GetPluginEntry:获取 Plugin SPI 入口符号 JSON 描述
    // 当前鸿元端未实装,Sprint 27.7 排期;Muse 端先占 binding,调用时走
    // try/catch fallback 到 wrapper 模式(任务 5.1 实装后移除 fallback)
    // 计划签名(待确认):
    //   - 入参:无(handle 走 env)
    //   - 返回:owned JSON cstring:{ entry_symbol, plugin_version, capabilities[] }
    //           或 "error: not_implemented" 占位
    fun HongyuanSDK_GetPluginEntry(
        handle: Long,
    ): Pointer?

    // cstring 内存契约(沿用 HongyuanSDK.kt:138 readCString 模式)
    // 这两个是基座已有函数,新 C-ABI 复用同一组,避免引入第二套内存契约
    fun HongyuanSDK_CStringIsOwned(p: Pointer): Int
    fun HongyuanSDK_FreeCString(p: Pointer)
}