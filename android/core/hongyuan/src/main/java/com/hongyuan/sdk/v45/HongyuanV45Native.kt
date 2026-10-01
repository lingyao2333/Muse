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

    // ============ Sprint 22 v45.13 (memory_links.go) ============

    // 单 JSON 参:{source_id, target_id, link_type, weight, metadata}
    // 返回 owned JSON cstring:{link_id, created_at_ms} 或 "error: ..."
    fun HongyuanSDK_MemoryAddLink(handle: Long, linkJSON: String): Pointer?

    // entryID string,无 JSON 包装(简单查)
    // 返回 owned JSON cstring:[{link_id, source_id, target_id, link_type, weight, ...}]
    fun HongyuanSDK_MemoryGetLinks(handle: Long, entryID: String): Pointer?

    // 反向链接查询
    fun HongyuanSDK_MemoryGetReverseLinks(handle: Long, entryID: String): Pointer?

    // 4 个 string 参数(罕见情况:JNA 跨语言 string 数组太重,直接传 4 个 char*)
    // 返回 owned JSON cstring:{ok: bool, removed_count}
    fun HongyuanSDK_MemoryRemoveLink(
        handle: Long,
        sourceID: String,
        targetID: String,
        linkType: String,
    ): Pointer?

    // ============ Sprint 22 v45.13 (memory_decay.go) ============

    // DecayConfigure:单 JSON 参 {policy, half_life_days, importance_floor, sweep_interval_sec}
    // 返回 owned JSON cstring:{applied: {...}}
    fun HongyuanSDK_DecayConfigure(handle: Long, configJSON: String): Pointer?

    // DecayApply:无 JSON 入参,对当前 handle 所有 entry 跑一次衰减
    // 返回 owned JSON cstring:{decayed_count, swept_count, metrics}
    fun HongyuanSDK_DecayApply(handle: Long): Pointer?

    // DecaySweep:单 JSON 参 {max_age_days, namespace_filter}
    // 返回 owned JSON cstring:{swept_count, swept_entry_ids[]}
    fun HongyuanSDK_DecaySweep(handle: Long, sweepJSON: String): Pointer?

    // DecayStats:无参,取当前衰减统计
    // 返回 owned JSON cstring:{total_decayed, last_apply_ms, policy}
    fun HongyuanSDK_DecayStats(handle: Long): Pointer?

    // ============ Sprint 22 v45.15 (quota.go) ============
    // 注:QuotaGet/QuotaCharge 不需要 handle(用 global tenant registry)

    // 单 string 入参 tenantID,返回 owned JSON cstring quota snapshot
    fun HongyuanSDK_QuotaGet(tenantID: String): Pointer?

    // 单 string 入参 tenantID,返回 int 错误码(0=ok, 1=exceeded, 2=suspended, -1=internal)
    // (注:JNA 调用返 int,但 Muse wrapper 改成返 Pair<Bool, Int> 表达语义)
    fun HongyuanSDK_QuotaCharge(tenantID: String): Int

    // ============ Sprint 22 v45.15 (tenant.go) ============

    // Provision:2 个 string 入参(tenantID, planJSON)
    // 返回 int 错误码(0=ok, 1=already_exists, -1=internal)
    fun HongyuanSDK_TenantProvision(tenantID: String, planJSON: String): Int

    // 单 string tenantID,返回 int(0=ok, 1=not_found, 2=already_suspended, -1=internal)
    fun HongyuanSDK_TenantSuspend(tenantID: String): Int

    // 单 string tenantID,返回 int(0=ok, 1=not_found, 2=already_active, -1=internal)
    fun HongyuanSDK_TenantResume(tenantID: String): Int

    // 单 string tenantID,返回 int(0=ok, 1=not_found, -1=internal)
    fun HongyuanSDK_TenantDelete(tenantID: String): Int

    // 单 string tenantID,返回 owned JSON cstring 或 "error: not_found"
    fun HongyuanSDK_TenantGet(tenantID: String): Pointer?

    // 无参,返回 owned JSON cstring 数组 [{tenant_id, plan, status, created_at_ms}]
    fun HongyuanSDK_TenantList(): Pointer?

    // ============ Sprint 22 v45.15 (audit.go) ============

    // 4 个 string 入参(tenantID, actor, sinceISO, untilISO) + 1 个 int(limit)
    // 返回 owned JSON cstring [{event_id, timestamp, actor, action, resource, metadata}]
    fun HongyuanSDK_AuditQuery(
        tenantID: String,
        actor: String,
        sinceISO: String,
        untilISO: String,
        limit: Int,
    ): Pointer?

    // ============ Sprint 21 v45.24 GAP-13 剩 2 (cognitive_orchestrator.go) ============

    // ChargeTask:单 JSON 参 {task_id, complexity, fatigue}
    // 返回 owned JSON cstring:{ok: bool, task_id, charged_amount, pfc_balance, reason}
    fun HongyuanSDK_CognitiveOrchestratorChargeTask(handle: Long, requestJSON: String): Pointer?

    // State:无参,取当前 PFC + mood + fatigue 全状态
    // 返回 owned JSON cstring:{pfc_balance, mood_valence, mood_intensity, fatigue, recent_decisions[]}
    fun HongyuanSDK_CognitiveOrchestratorState(handle: Long): Pointer?

    // ============ Sprint 23 v45.16 (agent_run_with_tools.go) ============

    // 单 JSON 参 {agent_id, query, tools[], max_steps}
    // 返回 owned JSON cstring {steps[{thought, action, observation}], final_response, tool_calls_count}
    fun HongyuanSDK_AgentRunWithTools(handle: Long, requestJSON: String): Pointer?

    // ============ Sprint 23 dual_model.go 补 5 个(之前只接了 Decide) ============

    // DualModelDelegateWithStrategy:单 JSON 参(同 Decide,但允许外部指定策略)
    fun HongyuanSDK_DualModelDelegateWithStrategy(handle: Long, inputJSON: String): Pointer?

    // DualModelGetHandoffStrategyMetrics:无参,返回 handoff metrics JSON
    fun HongyuanSDK_DualModelGetHandoffStrategyMetrics(handle: Long): Pointer?

    // DualModelResetHandoffStrategyMetrics:无参,清零 metrics
    fun HongyuanSDK_DualModelResetHandoffStrategyMetrics(handle: Long): Pointer?

    // DualModelConfigure:单 JSON 参 {policy, fallback_chain, mode}
    fun HongyuanSDK_DualModelConfigure(handle: Long, configJSON: String): Pointer?

    // DualModelStream:单 JSON 参(流式决策)
    fun HongyuanSDK_DualModelStream(handle: Long, inputJSON: String): Pointer?

    // ============ Sprint 23 hybrid.go 补 2 个 ============

    // GetHybridDispatcherStats:无参,返回 dispatcher 路由统计
    fun HongyuanSDK_GetHybridDispatcherStats(handle: Long): Pointer?

    // UnregisterHybridDispatcher:无参,反注册 dispatcher
    fun HongyuanSDK_UnregisterHybridDispatcher(handle: Long): Int

    // ============ GAP-1.5 remote BYO 直连(2026-09-29) ============

    // New:创建 SDK instance,返回 opaque uint64 handle(0=失败)
    // RegisterHybridDispatcher 需要有效 handle(handleToSDK 校验)
    fun HongyuanSDK_New(apiKey: String, baseURL: String): Long

    // HybridComplete:进程级 default dispatcher(首个已注册)执行一次 dispatch。
    // prefix="hybrid:online-only" + mode=1 强制走 remote 档(GAP-1.5 真 provider)。
    // 返回 owned JSON cstring:{output, source, latency_ms, from_cache, from_local, from_online}
    fun HongyuanSDK_HybridComplete(prefix: String, input: String, mode: Int): Pointer?

    // ── GAP-1.6 流式(Sprint 59,轮询式契约,不用回调)──
    // Start:起 remote 档流式,返回 stream id(>0);-1=无 dispatcher,-2=无流能力
    fun HongyuanSDK_HybridCompleteStreamStart(prefix: String, input: String, mode: Int): Int

    // Next:取下一个 chunk。JSON:{chunk, done, output?, latency_ms?, timeout?, error?}
    // done=true 时 output = 全文(权威),chunk 停止;timeout=true 时可继续轮询
    fun HongyuanSDK_HybridCompleteStreamNext(id: Int): Pointer?

    // End:主动清理流注册;-1=未知 id
    fun HongyuanSDK_HybridCompleteStreamEnd(id: Int): Int

    // ============ Sprint 22 memory.go 补 1 个 ============

    // MemoryGetByID:单 string entryID,返回单条 entry JSON
    fun HongyuanSDK_MemoryGetByID(handle: Long, entryID: String): Pointer?

    // ============ Sprint 23 v45.16 (memory_multimodal.go) ============

    // 单 JSON 参 {entry_id, mime_type, embedding_modality, content, ...}
    // 返回 owned JSON cstring:{entry_id, stored_at_ms, modalities[]}
    fun HongyuanSDK_MemoryStoreMultimodal(handle: Long, multimodalJSON: String): Pointer?

    // 单 string entryID
    // 返回 owned JSON cstring:{entry_id, modalities[{type, content, embedding_dim}]}
    fun HongyuanSDK_MemoryGetMultimodal(handle: Long, entryID: String): Pointer?

    // ============ Sprint 24 v45.17 (memory_edit.go) ============

    // 单 string key,返回 int(0=ok, 1=not_found, -1=internal)
    fun HongyuanSDK_MemoryDelete(key: String): Int

    // 3 个 string(key, value, provenanceJSON),返回 int(0=ok, 1=not_found, 2=conflict, -1=internal)
    fun HongyuanSDK_MemoryEdit(key: String, value: String, provenanceJSON: String): Int

    // ============ Sprint 25 v45.18 (memory_predicate.go) ============

    // 2 个 string(predicatesJSON, ruleJSON)
    // 返回 owned JSON cstring:{results[{predicate_id, matched: bool, confidence, explanation}]}
    fun HongyuanSDK_PredicateEvaluate(
        handle: Long,
        predicatesJSON: String,
        ruleJSON: String,
    ): Pointer?

    // cstring 内存契约(沿用 HongyuanSDK.kt:138 readCString 模式)
    // 这两个是基座已有函数,新 C-ABI 复用同一组,避免引入第二套内存契约
    fun HongyuanSDK_CStringIsOwned(p: Pointer): Int
    fun HongyuanSDK_FreeCString(p: Pointer)
}