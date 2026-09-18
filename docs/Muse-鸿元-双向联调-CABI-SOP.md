# Muse ↔ 鸿元 C-ABI 双向联调 SOP (v2.1 — 对齐 v45.29)

> **版本**:v2.1(2026-09-15,Sprint 26 P0 修复后增量更新)
> **读者**:Muse 端工程师 + 鸿元 SDK 端工程师(可独立读者,所有术语有上下文)
> **v2.0 → v2.1 主要变更**(Sprint 26 全部 P0 修复):
> - **GAP-1/2/3/5 JNA 签名统一改单 JSON 参**(从 7-11 参拆分 → 1 JSON 参),对齐鸿元 v45.29 实装
> - **GAP-5 返回字段对齐鸿元端 9 字段**(`should_delegate/strategy/confidence/reason/fallback_rule/fallback_chain/matched_rule/intent/mode`);`privacyLevel`/`complexity` 由 Muse 端 estimator + mode 派生
> - **strategy snake_case 映射**:`local_first`/`local_only`/`cloud_first` → LOCAL_FIRST/OFFLINE_ONLY/REMOTE_FIRST(保留 PascalCase 灰度兼容)
> - **GAP-3 retrieve 返回字段对齐鸿元端**:`entry_uuid` 替换 Muse 旧的 `entry_id`,加 `score`/`rank`/`match_type`/`trust_status`
> - **`MemoryEntry` 字段扩**:`mimeType`(GAP-11 多模态)/ `matchType` / `score` / `rank`(GAP-3 retrieve)
> - **Namespace regex** `^[a-z]+:[A-Z]+:.+` → `^[a-z]+:[A-Za-z]+:.+` 对齐鸿元 v1.2 schema
> - **typo 修复**:`JnaHonyuanMemoryBackend.kt` → `JnaHongyuanMemoryBackend.kt`
> - **`PrivacyLevelEstimator` 接口迁移**:`com.muse.inference.*` → `com.hongyuan.sdk.v45.*`(JNA 内部消费);`:core:inference` 保留 typealias 向后兼容
>
> **v1 → v2 主要变更**(Sprint 25 收口):
> - 黄金契约面 **41 export → 70 export**(Sprint 1-21 累计增量;Sprint 22-24 零增量)
> - GAP-5 **Muse InferenceRouter 4 条硬编码规则** → 鸿元 v45.23+ 真实 48 决策组合(Sprint 25 G 项 handoff-tax Muse 端切换完成)
> - 8 vendor 全覆盖(OpenAI/Anthropic/Gemini/Qwen/GLM/DeepSeek/Moonshot/MiniMax)
> - 反投毒:核心算法 8 patterns 默认(sdkshared 透传);`core/memory/guard.go` 是基座默认 filter
> - Circuit Breaker × Retry 集成(v45.25 Sprint 22);`DualModelConfigure` JSON 配置 `circuit_breaker` + `retry` 嵌套对象
> - Anthropic/Gemini Stream tool_use 状态机完整(v45.27 Sprint 24 + v45.25 Sprint 22 Day 2)
>
> **配套文档**:
> - `Hongyuan-CABI-gaps.md` v1.1 — 11 GAP 状态(已 100% C-ABI 化,本文档作为 v2 主合同)
> - `muse-PR-A-hongyuan-cabi.md` — Muse PR-A 描述
> - `Muse-CABI-progress.md` — sprint 进度 + 决策日志
> - `Muse-鸿元-联调问题-2026-09-15.md` — **Sprint 26 联调问题盘点 + P0/P1/P2/P3 修复顺序**
> - `ARCHITECTURE_BOUNDARIES.md` — 27 项业务归属矩阵 + 三轴判定
> - 鸿元 `docs/grand-redesign-v3.md §12` v46+ 聚合路线图

---

## 文档约定

- **方向 1**(鸿元 → Muse):鸿元侧 C-ABI 实装、签名调整、字段新增、Sprint 收口
- **方向 2**(Muse → 鸿元):Muse 业务变更、字段需求、策略调整
- **双向节点**:每次 C-ABI 变更的"握手 / 联调 / 验收 / 发布"4 节点
- **版本兼容**:鸿元 v45.27 ↔ Muse 0.x.y,Major+Minor 强对齐,Patch 兼容

---

## 1. 链路总览(谁调谁)

```
┌────────────────────────────────────────────────────────────────────────┐
│  Muse Android 端(纯 Kotlin / Compose)                                   │
│  ── :core:hongyuan/v45/                                                  │
│      HongyuanV45Native.kt          (JNA 70 export 绑定)                │
│      HongyuanV45Factory.kt         (SDK 初始化 + handle 管理)           │
│      JnaHonyuanMemoryBackend.kt    (33 字段 MemoryEntry ↔ JSON)        │
│      JnaHongyuanDualModelClient.kt (GAP-5 决策 C-ABI 透传)            │
│                                                                            │
│  ── :core:protocol/hongyuan/                                              │
│      HongyuanHybridProvider.kt    (GAP-1 Hybrid 抽象接口)               │
│      HongyuanMemoryBackend.kt     (GAP-2/3/4 记忆抽象接口)              │
│      HongyuanDualModelClient.kt   (GAP-5 双模型抽象接口)                │
│      DualModelQuery / DualModelDecision / Strategy / ComplexityLevel    │
│                                                                            │
│  ── :core:inference/                                                      │
│      InferenceRouter              (Muse 端 3-path routing:                │
│                                     FAST / ORCHESTRATION / CLOUD)        │
│      InferenceRouterDualModelAdapter  (Sprint 25 G 项 thin forward)     │
└──────────────────────────┬─────────────────────────────────────────────┘
                           │ C-ABI (JNA 直连)
                           │ HongyuanSDK_{70 export} @ HongyuanSDK.kt
                           ▼
┌────────────────────────────────────────────────────────────────────────┐
│  鸿元基座 `sdkshared/` (Go + c-shared → libhongyuan-sdk.so / .dll)         │
│  ── 70 export 黄金契约面(详见 §2)                                        │
│  ── 4 文件分组(详见 §3)                                                  │
│  ── `contract_test.go` 三道防线守住黄金契约(详见 §6)                    │
└────────────────────────────────────────────────────────────────────────┘
```

---

## 2. 黄金契约面 — 70 export 完整列表(v45.27)

| # | 文件 | export 数 | export 列表 |
|---|---|---|---|
| 1 | `bulk.go` | 2 | `BulkMemoryStore`, `BulkMemoryRetrieve` |
| 2 | `bundle.go` | 2 | `GetBundleMetadata`, `GetBundleVersion` |
| 3 | `callback.go` | 4 | `RegisterCallback`, `UnregisterCallback`, `PumpCallbacks`, `GetCallbackInfo` |
| 4 | `dual_model.go` | 6 | `DualModelDecide`, `DualModelDelegateWithStrategy`, `DualModelGetHandoffStrategyMetrics`, `DualModelResetHandoffStrategyMetrics`, `DualModelConfigure`, `DualModelStream` |
| 5 | `hybrid.go` | 4 | `HybridComplete`, `RegisterHybridDispatcher`, `UnregisterHybridDispatcher`, `GetHybridDispatcherStats` |
| 6 | `init_runtime.go` | 7 | `Init`, `RunStream`, `StreamDone`, `StreamReset`, `SubscribeEvent`, `UnsubscribeEvent`, `PollEvent` |
| 7 | `mobile.go` | 14 | `Version`, `New`, `Close`, `AgentRun`, `MemoryStore`, `MemoryRetrieve`, `Complete`, `VerifyIntegrity`, `CStringIsOwned`, `FreeCString`, `GetStatus`, `GetLastError`, `ClearLastError`, `RunWithSandboxMode` |
| 8 | `memory.go` | 4 | `MemoryStoreEntry`, `MemoryGetByID`, `MemoryRetrieveByQuery`, `MemoryEvolve` |
| 9 | `memory_links.go` | 4 | `MemoryAddLink`, `MemoryGetLinks`, `MemoryGetReverseLinks`, `MemoryRemoveLink` |
| 10 | `memory_decay.go` | 4 | `DecayConfigure`, `DecayApply`, `DecaySweep`, `DecayStats` |
| 11 | `memory_predicate.go` | 1 | `PredicateEvaluate` |
| 12 | `memory_multimodal.go` | 2 | `MemoryStoreMultimodal`, `MemoryGetMultimodal` |
| 13 | `cognitive_orchestrator.go` | 4 | `CognitiveOrchestratorDecide`, `CognitiveOrchestratorChargeTask`, `CognitiveOrchestratorState`, `CognitiveOrchestratorDecideBatch` |
| 14 | `agent_run_with_tools.go` | 1 | `AgentRunWithTools` |
| 15 | `quota.go` | 2 | `QuotaGet`, `QuotaCharge` |
| 16 | `audit.go` | 1 | `AuditQuery` |
| 17 | `tenant.go` | 6 | `TenantProvision`, `TenantSuspend`, `TenantResume`, `TenantDelete`, `TenantGet`, `TenantList` |
| 18 | `memory_edit.go` | 2 | `MemoryDelete`, `MemoryEdit` |
| 19 | `memory_reverse_chain.go` | 1 | `MemoryReverseChainGet` |
| 20 | `memory_adaptive.go` | 1 | `MemoryAdaptiveRank` |
| 21 | `memory_predicate_cache.go` | 2 | `PredicateCacheConfigure`, `PredicateCacheStats` |
| **合计** | **21 文件** | **70 export** | |

**Sprint 历史(v45.0 → v45.27)**:
- v45.0:11 export(Sprint 1 GAP-1/2/3/5/7)
- v45.4:+7 export(GAP-1/2/3/5/7 PR-B)
- v45.5:+5 export(GAP-4/6)
- v45.6:+11 export(GAP-8/9/10/11)
- v45.12:+5 export(cognitive orchestrator + 跨 PoC)
- v45.13:+4 export(cognitive orchestrator C-ABI)
- v45.14:零增量(Sprint 11 算法)
- v45.15:+2 export(LocalFirstStrategy + ResetHandoffStrategyMetrics)
- v45.16:+1 export(ResetHandoffStrategyMetrics)
- v45.17:+1 export(DualModelConfigure)
- v45.18-23:零增量
- v45.24:**+4 export**(MemoryReverseChainGet / MemoryAdaptiveRank / PredicateCacheConfigure / PredicateCacheStats — GAP-12/13/14 C-ABI 化)
- v45.25-27:零增量 → **70 export 终态**

---

## 3. 4 个核心 binding 接口契约(Muse 端薄壳)

详细业务归属矩阵见 `ARCHITECTURE_BOUNDARIES.md` §3,本节聚焦 C-ABI 透传协议。

### 3.1 `HongyuanDualModelClient` (GAP-5,Sprint 25 G 项 thin forward 完成)

**C-ABI 入参**(`HongyuanSDK_DualModelDecide`)— **v45.29 Sprint 26 单 JSON 参**:
```c
int32_t HongyuanSDK_DualModelDecide(
    uint64_t handle,             // SDK opaque handle(由 New() 返)
    const char* input_json       // UTF-8 NUL 终止,JSON: { input, mode, privacy_level }
);
// 返 JSON: {"should_delegate":true,"strategy":"local_first","confidence":0.85,
//          "reason":"...","fallback_rule":"r1","fallback_chain":["local_only"],
//          "matched_rule":"r_local_first","intent":"chat","mode":"balanced"}
// 或 "error: ..." 字符串(binding 端 GetLastError 取详情)
```

**v45.29 输入 JSON 字段**:
- `input`(必填):自然语言查询
- `mode`(可选):`conservative` / `balanced`(默认) / `aggressive`
- `privacy_level`(可选):0=Public / 1=Internal(默认)/ 2=Sensitive / 3=Private

**v45.29 输出 JSON 字段**(9 个,binding 端需全部消费):
- `should_delegate`:bool,是否需要降级到云端
- `strategy`:string,**snake_case**(`local_first` / `local_only` / `cloud_first`)
- `confidence`:double,本地信心度
- `reason`:string,决策原因(UI 显示)
- `fallback_rule`:string,匹配到的规则名
- `fallback_chain`:string[],降级链
- `matched_rule`:string,8 rules 之一
- `intent`:string,classifier 分类结果(chat / search / analyze / ...)
- `mode`:string,echo 回 input mode

**决策空间**:鸿元 v45.23+ 真实 **48 决策组合**(8 规则 × 6 意图 × 4 隐私 × 5 策略),替代 Muse 原 4 条硬编码规则。

**Sprint 25 G 项改造**(`InferenceRouterDualModelAdapter`):
- **之前**(v1):内部 4 条硬编码规则(规则 1/2/3/4)+ `pathToDecision` 翻译 + `estimateComplexity` 启发式
- **现在**(v2):thin forward → `dualClient.decide(query)` 拿鸿元真实 48 决策
- **保留**:异常 fallback → `OFFLINE_ONLY` + reason 字段;`parsePersonaType` 走 Muse 端业务策略;`PrivacyLevelEstimator` 委托
- **删除**:`implements HongyuanDualModelClient`(避免 Hilt DI 循环依赖);`@Inject` + `@Singleton` (production code 无人 inject)

**Sprint 26 重构**(`JnaHongyuanDualModelClient`):
- **JNA 签名**:从 8 参 `(handle, queryText, personaJson, cloudEnabled, isOffline, requiresMemory, requiresTools)` → **单 JSON 参** `(handle, inputJSON)`
- **字段镜像**:`DualModelDecideResponseJson` 覆盖鸿元端 9 字段(原 4 字段 `privacyLevel/complexity` 鸿元端不存在,Muse 端 estimator 派生)
- **strategy 映射**:`local_first` → LOCAL_FIRST / `local_only` → OFFLINE_ONLY / `cloud_first` → REMOTE_FIRST(Sprint 26 前 PascalCase `LocalFirst` 永远 fallback `HYBRID_AUTO`)
- **complexity 派生**:`mode=conservative` → SIMPLE / `mode=aggressive` → COMPLEX / `mode=balanced` + `requiresTools=true` → COMPLEX,否则 MEDIUM
- **`PrivacyLevelEstimator`** 从 `:core:inference` 搬到 `:core:hongyuan`(JNA 内部消费);`:core:inference` 保留 typealias 向后兼容

### 3.2 `HongyuanMemoryBackend` (GAP-2/3/4)

**C-ABI 入参**(`HongyuanSDK_MemoryStoreEntry`)— **v45.29 Sprint 26 单 JSON 参**:
```c
Pointer HongyuanSDK_MemoryStoreEntry(uint64_t handle, const char* entry_json);
// 返 JSON: {"entry_uuid":"memory:Alice:a","stored_at_ms":1737000000000,"version":1}
// 或 "error: ..." 字符串(binding 端 GetLastError 取详情)
```

**JSON 形状** — GAP-7 schema 33 字段(`docs/sdkshared/schemas/memory_entry.v1.json`):
```json
{
  "id": "memory:Alice:a",
  "content": "...",
  "type": "correct_flow",
  "embedding": [0.1, 0.2, ...],
  "valid_from": "2026-01-01T00:00:00Z",
  "trust_status": "approved",
  "importance_score": 0.5,
  "decay_factor": 0.1,
  "metadata": {"source": "user"},
  "user_id": "...",
  "agent_id": "...",
  "app_id": "...",
  "run_id": "...",
  "mime_type": "text/plain",
  ...
}
```

**鸿元端 schema validator 自动跑**(Sprint 1 GAP-7):
- JSON 语法校验
- namespace regex `^[a-z]+:[A-Za-z]+:.+` (v1.2)
- importance clamp 0-1
- 反投毒(REJECTED trust_status 拒绝)
- embedding 自动 normalize

**C-ABI 入参**(`HongyuanSDK_MemoryRetrieveByQuery`)— **v45.29 Sprint 26 单 JSON 参**:
```c
Pointer HongyuanSDK_MemoryRetrieveByQuery(uint64_t handle, const char* query_json);
// query_json: { query, top_k, memory_type, options }
// 返 JSON 数组: [{"entry_uuid":"...","score":0.85,"rank":1,"match_type":"hybrid",
//                  "content":"...","trust_status":"approved"}, ...]
```

**v45.29 输出 JSON 字段**(对齐鸿元端,不是 Muse 旧版):
- `entry_uuid`(string,**不是** `entry_id`):全局唯一 ID
- `score`(double,0-1):RRF 融合综合分
- `rank`(int,1-indexed)
- `match_type`(string):`vector` / `bm25` / `hybrid` / `entity` / `temporal`
- `content`(string):主体内容
- `trust_status`(string):反投毒标记(`approved` / `rejected` / `tainted`)

**Sprint 21 GAP-12/13/14 新增 4 个 C-ABI**(Sprint 26.5 补 Muse 端对接):
- `HongyuanSDK_MemoryReverseChainGet` (GAP-12 反向引用链 BFS,单 JSON 参)
- `HongyuanSDK_MemoryAdaptiveRank` (GAP-13 自适应 ranker,单 JSON 参)
- `HongyuanSDK_PredicateCacheConfigure` / `Stats` (GAP-14 谓词缓存,单 JSON 参 + 无参)

### 3.2.1 GAP-4 `MemoryEvolve` (整数参,非 JSON)

**C-ABI 入参**(`HongyuanSDK_MemoryEvolve`)— **v45.29 Sprint 26.5 实装**:
```c
Pointer HongyuanSDK_MemoryEvolve(uint64_t handle, int threshold);
// threshold > 0 走鸿元 EvolutionLoop.reviewThreshold
// threshold <= 0 走 default 100
// 返回 JSON: {"errors_analyzed":N,"decayed":N,"promoted":N,"total_changed":N,...}
```

**Sprint 26.5 替换 fallback**:之前 Muse `JnaHongyuanMemoryBackend.evolve()` 走 fallback
`storeEntry` 重写逻辑(只覆盖 importance/decay,与鸿元 EvolutionLoop 语义不同)。
v45.29 Sprint 26.5 直接调 `HongyuanSDK_MemoryEvolve(handle, threshold)` — 鸿元端
`EvolutionLoop.reviewThreshold` 扫描所有 `access_count >= threshold` 的 entry,
自动 decay 调整。`updates` map 兼容:`threshold` 字段提取作为 C-ABI 第 2 参。

### 3.2.2 GAP-12 `MemoryReverseChainGet`

**C-ABI 入参**(`HongyuanSDK_MemoryReverseChainGet`)— **v45.29 Sprint 26.5 实装**:
```c
Pointer HongyuanSDK_MemoryReverseChainGet(uint64_t handle, const char* input_json);
// input_json: { "start_id": "memory:Alice:a", "max_depth": 3, "link_types": ["RELATED"] }
// 返回 JSON: {
//   "start_id":"memory:Alice:a",
//   "max_depth":3,
//   "nodes":[{"entry_id":"...","depth":1,"link_type":"RELATED","via_link":"src→dst"}],
//   "cycle":false,
//   "stats":{"scanned":N,"poisoned_skipped":N,"link_type_filtered":N}
// }
```

**反投毒**:鸿元 `core/memory/reverse_chain.go` 0 行反投毒 — `sdkshared/memory_reverse_chain.go`
后置过滤 REJECTED(BFS 遍历 chain.Nodes 后,每个 EntryID 调 `entryStore.GetByID` 检查
`TrustStatus`,REJECTED 剔除,计入 `poisoned_skipped`)。

**`via_link` 复合字符串**:Sprint 3 GAP-8 改 schema 后 `MemoryLink` 无 ID 字段
(只有 `SourceID`/`TargetID`/`LinkType`/`Weight`/`CreatedAt`)。`via_link` 用
`<source_id>→<target_id>` 复合字符串表示。

### 3.2.3 GAP-13 `MemoryAdaptiveRank`

**C-ABI 入参**(`HongyuanSDK_MemoryAdaptiveRank`)— **v45.29 Sprint 26.5 实装**:
```c
Pointer HongyuanSDK_MemoryAdaptiveRank(uint64_t handle, const char* input_json);
// input_json: {
//   "entries":[{"id":"...","created_at_ms":N,"access_count":N,"importance_score":F,"trust_status":"approved"}],
//   "now_unix_ms":N,
//   "top_k":N,
//   "weights":{"recency":F,"frequency":F,"importance":F}
// }
// 返回 JSON: {
//   "results":[{"entry_id":"...","score":F,"rank":N}],
//   "stats":{"applied":N,"poisoned_skipped":N,"weights_normalized":bool}
// }
```

**反投毒**:鸿元 `core/memory/adaptive.go` 0 行反投毒 — `sdkshared/memory_adaptive.go`
前置过滤 REJECTED entries,计入 `poisoned_skipped`。

**权重校验**:负值拒绝(`"error: validation failed"`);0 走 default(0.4 / 0.3 / 0.3);
总和不必为 1(公式内部归一化)。

### 3.2.4 GAP-14 `PredicateCacheConfigure` + `Stats`

**C-ABI 入参**(`HongyuanSDK_PredicateCacheConfigure`)— **v45.29 Sprint 26.5 实装**:
```c
Pointer HongyuanSDK_PredicateCacheConfigure(uint64_t handle, const char* config_json);
// config_json: { "capacity": 256, "ttl_seconds": 600 }
//   - capacity:0 → default(128);负值 → "error: validation failed"
//   - ttl_seconds:0 → default(300);负值 → "error: validation failed"
// 返回 JSON: {"capacity":N,"ttl_seconds_applied":N,...stats 7 字段}
```

**C-ABI 入参**(`HongyuanSDK_PredicateCacheStats`)— **无参**:
```c
Pointer HongyuanSDK_PredicateCacheStats(uint64_t handle);
// 返回 JSON: {
//   "capacity":128,"size":N,"hits":N,"misses":N,
//   "evictions":N,"expirations":N,"hit_rate":F
// }
```

**懒初始化**:即使 binding 端从未 Configure,Stats 也返 zero stats(`capacity=128 size=0
hits=0`),不让 nil receiver panic(`ensurePredicateCache`)。

**Sprint 26 重构**(`JnaHongyuanMemoryBackend`):
- **JNA 签名**:从 11 参(handle + 10 字段)→ **单 JSON 参** `(handle, entryJSON)`
- **typo 修复**:`JnaHonyuanMemoryBackend.kt` → `JnaHongyuanMemoryBackend.kt`
- **错误码翻译**:鸿元 `error: ...` 前缀 → `StoreResult.ERR_*`(-10 namespace / -20 persist / -30 handle / -40 embedding_dim)

### 3.3 `HongyuanHybridProvider` (GAP-1)

**C-ABI 入参**(`HongyuanSDK_RegisterHybridDispatcher`)— **v45.29 Sprint 26 单 JSON 参**:
```c
int32_t HongyuanSDK_RegisterHybridDispatcher(
    uint64_t handle,
    const char* config_json  // {cache_provider, local_provider, remote_provider}
);
```

3-path routing(FAST / ORCHESTRATION / CLOUD)由 Muse `InferenceRouter` 保留(降级链管理),不在此 adapter。

**Sprint 26 已知保留问题**:`MuseHybridDispatcher.kt` 仍是 Muse 自实现(112 行),未切到鸿元端 GAP-1 C-ABI。Sprint 26.5 修复。

### 3.4 反投毒(8 patterns 默认 + Memory Guard)

**基座端**:`core/memory/guard.go` 默认启用 8 patterns 反投毒,sdkshared `MemoryRetrieveByQuery` 透传。

**反投毒 NOT IMPLEMENTED**:
- `core/memory/reverse_chain.go`(Sprint 21)— 0 行反投毒,Sprint 21 在 sdkshared `MemoryReverseChainGet` 后置过滤(按 EntryID → `entryStore.GetByID` → TrustStatus=REJECTED 剔除)
- `core/memory/adaptive.go`(Sprint 21)— 0 行反投毒,`MemoryAdaptiveRank` 前置过滤 REJECTED entry
- `core/memory/predicate_cache.go`(Sprint 21)— 不需要反投毒(cache key SHA256(p+"|"+r),不同 source 自动隔离)

---

## 4. 双向联调时序契约(T0-T7)

**T0-T6 是 Sprint 18 时序契约的延续,T7 是 Sprint 25 G 项新增**。

### T0 — Muse 提 PR-A:3 个 Kotlin interface + 内存 mock + 单测 + GAP 注释

**Muse 责任**:
- 在 `android/core/protocol/hongyuan/` 写 3 个 interface(`HongyuanHybridProvider` / `HongyuanMemoryBackend` / `HongyuanDualModelClient`)
- 在 `android/core/hongyuan/mock/` 提供 `*Mock` 实现(`MuseDualModelClient` / `InMemoryMockMemoryBackend` / `RuleBasedMockHybridProvider`)
- 单测覆盖:每个 interface ≥ 6 用例 + 跨 interface 协作测试

**鸿元责任**:
- 评审接口形状(PR 评论或 `ARCHITECTURE_BOUNDARIES.md` 讨论)
- 不写代码(Sprint 1-21 后接口稳定,**T0 现在只用于新 GAP**)

### T1 — 鸿元出 sdkshared PR:C-ABI 签名草稿

**鸿元责任**:
- 在 `sdkshared/` 新文件(如 `memory_reverse_chain.go`)实装 export
- `contract_test.go` goldenCSurface 加新 export
- 与 Muse interface 字段 1:1 对应(签名镜像)

**Muse 责任**:
- 评审签名(PR 评论或 `Hongyuan-CABI-gaps.md` 状态)
- 写 JNA wrapper(`HongyuanV45Native.kt` 加 `native.HongyuanSDK_Xxx` 接口方法)

### T2 — Muse 替换 mock → JNI 绑定

**Muse 责任**:
- `android/core/hongyuan/{HongyuanV45Native.kt, JnaHongyuanDualModelClient.kt, JnaHonyuanMemoryBackend.kt}` 用 T1 的 C-ABI 签名替换 mock
- `HongyuanV45Factory.kt` 注入 `native` interface(handle 管理)
- 跑 emulator 或 Robolectric 验证 JNA 调用

**鸿元责任**:
- 回答 Muse 端 JNA binding 编译错误(若有)
- 提供 `.so` / `.dll` build artifact

### T3 — 鸿元合入 PR:C-ABI 实装 + 单测 + bindings 5 语言同步

**鸿元责任**:
- sdkshared 实装 + `contract_test.go` 三道防线守住
- `bindings/c/hongyuan_callback.h` 同步声明 + 5 语言 (C# / Python / Rust / TS / Kotlin) wrapper 同步
- CHANGELOG.md 加版本条目 + AGENTS.md Current Release 更新

**Muse 责任**:
- 升级本地 `libhongyuan-sdk.so` / `hongyuan-sdk.aar` 到新版本
- 跑回归单测 + emulator e2e

### T4 — Muse 删 workaround(本 SOP v1 时代,Sprint 18 后完成)

**完成项**:
- 删 `FastPathBackend` / `OrchestrationPathBackend` 模拟代码
- 删 `MemoryItemEntity` 9 字段 Room 字段
- 删 `InferenceRouter` 4 条硬编码规则(Sprint 25 G 项完成)

### T5 — 鸿元 release tag

**鸿元责任**:
- 打 v45.x.y tag → push(CD/CD 全手动,本地 commit + push)
- `docs/grand-redesign-v3.md` §11.x 加 sprint 完成清单
- `grand-redesign-sprint-N-complete.md` 写 memory file

### T6 — Muse release tag

**Muse 责任**:
- 打 0.x.y tag → push(用户偏好 emulator 测试,真机不用)
- `CHANGELOG.md` (Unreleased) 加条目
- `grand-redesign-sprint-N-complete.md` 加 Muse 部分(如 Sprint 25 G 项)

### T7 — Sprint 25 G 项 handoff-tax Muse 端切换(2026-09-15 完成)

**背景**:Muse 端 InferenceRouter 4 条硬编码规则从 Sprint 0 调研时定,长期 workaround。鸿元 v45.15 Sprint 12 + v45.20 Sprint 17 已实装 LocalFirstStrategy + DualModelDecide C-ABI,Sprint 25 触发切换。

**Muse 责任**(`InferenceRouterDualModelAdapter.kt` thin forward):
- 删原本 4 条硬编码规则
- `decide()` 直接转发到 inject 的 `HongyuanDualModelClient`(默认 `JnaHongyuanDualModelClient`,调 `HongyuanSDK_DualModelDecide` C-ABI 48 决策组合)
- 保留异常 fallback:`OFFLINE_ONLY` + reason 字段带"inference 异常降级"
- **Pitfall**:构造参数名 `decide` 与 override 方法名 `decide` 冲突 → StackOverflow。修复:重命名为 `decideFn`
- **Pitfall**:`implements HongyuanDualModelClient` + `@Inject HongyuanDualModelClient` Hilt DI 循环。修复:删除 `implements` + `@Inject`/`@Singleton`

**测试**:`./gradlew :core:inference:testDebugUnitTest` 全过,**17 tests / 0 failures** (原 12 + 新 5:thin forward / 异常 fallback / 复杂度不本地估算)

**鸿元责任**:无(纯 Muse 端切换,基座 C-ABI v45.23 已就绪)

---

## 5. 反投毒 + Circuit Breaker 配置指南

### 5.1 反投毒(`MemoryRetrieveByQuery`)

**基座端默认**(`core/memory/guard.go`):8 patterns 反投毒。
**sdkshared 透传**:`pureGoRetrieveByQuery` 后置 filter `if r.Entry.TrustStatus == MemoryTrustRejected { continue }`。

**GAP-12/13 额外 filter**(`memory_reverse_chain.go` + `memory_adaptive.go`):
- `MemoryReverseChainGet`:遍历 chain.Nodes 后,每个 EntryID 调 `entryStore.GetByID` 检查 TrustStatus,REJECTED 剔除
- `MemoryAdaptiveRank`:前置 filter entries slice,REJECTED 跳过

**Muse 端**:无需操作(基座端默认透传)。Muse 反投毒由 `core/memory/guard.go` + Muse 端 Room SQLCipher `MemoryEntryEntity` 校验共同负责。

### 5.2 Circuit Breaker × Retry(v45.25 Sprint 22)

**C-ABI 配置**(`HongyuanSDK_DualModelConfigure` JSON):
```json
{
  "provider": "openai",
  "local_endpoint": "https://api.openai.com/v1",
  "local_api_key": "sk-...",
  "cloud_endpoint": "https://api.deepseek.com",
  "cloud_api_key": "sk-...",
  "circuit_breaker": {
    "enabled": true,
    "failure_threshold": 5,
    "cooldown_ms": 30000,
    "success_threshold": 2
  },
  "retry": {
    "enabled": true,
    "max_attempts": 3,
    "initial_backoff_ms": 500,
    "max_backoff_ms": 5000,
    "backoff_multiplier": 2.0
  }
}
```

**嵌套顺序**:`Adapter → RetryAdapter → CircuitBreakerLLMAdapter → DualModelManager` (CB 放最外层:失败 1 次立即计数;Retry 内部消耗时间不再触发 CB Open 之前的请求)。

**校验**:`validateCircuitBreakerConfig` / `validateRetryConfig` 对齐 `memory_decay.go toCoreConfig` pattern(负值拒绝,0 走 default,范围上限)。

### 5.3 Retry-After header(v45.23 Sprint 20)

3 adapter (`HTTPAdapter` / `AnthropicAdapter` / `GeminiAdapter`) Chat/Stream 错误路径返 `*HTTPError{StatusCode, Body, RetryAfter}`,RetryAdapter 优先消费 `delay = max(backoff, serverRetryAfter)`。

---

## 6. 联调脚本(`sdkshared/smoke/`)

`sdkshared/smoke/` 提供 desktop JVM 冒烟测试,**Muse 端集成**:
```bash
# 鸿元端 desktop smoke test
cd GrandSource/sdkshared/smoke
go run main.go  # 启动 mock HTTP server + 跑 70 export 冒烟

# Muse 端 emulator 跑完整 e2e
cd Muse/android
./gradlew :app:connectedDebugAndroidTest  # 用户偏好 emulator(不用真机)
```

**三道防线守住黄金契约面**(`sdkshared/contract_test.go`):
1. Go 导出面 == 黄金清单(双向 diff,多一个少一个都 fail)
2. `hongyuan_types.h` 的 opaque 类型必须保持 uint64 契约
3. `bindings/c 头文件`声明的每个 `HongyuanSDK_*` 符号必须在 Go 导出中存在

---

## 7. 边界与责任划分

| 责任 | 鸿元基座 | Muse 端 |
|---|---|---|
| C-ABI 签名 + 单测 | ✅ | 评审 |
| 5 语言 bindings (C/C#/Python/Rust/TS/Kotlin) | ✅ 实装 | 集成到 Muse Kotlin |
| 决策算法(48 组合空间) | ✅ 真实 8 规则 × 6 意图 × 4 隐私 | ❌ 不要做 |
| 反投毒默认 filter | ✅ 8 patterns 默认启用 | 业务层二次校验 |
| Circuit Breaker + Retry | ✅ `DualModelConfigure` JSON 配置 | 配置决策 |
| 3-path routing(FAST/ORCHESTRATION/CLOUD) | ❌ | ✅ `InferenceRouter` |
| fallback chain 管理 | ❌ | ✅ Muse `InferenceRouter.fallback()` |
| Persona 业务策略(MASTER/WORK/LIFE/PRIVATE) | ❌ | ✅ `PersonaType` + `PrivacyLevelEstimator` |
| 记忆持久化(Room + SQLCipher) | ❌ | ✅ Muse `MemoryEntryEntity` |
| envelope 加密(X25519) | ❌ | ✅ Muse `MnemonicBackupService` |
| Persona Transfer Protocol(loom) | ❌ | ❌ |loom `Muse-鸿元-双向联调-CABI-SOP.md` v46+ 短期目标(§12.3)

---

## 附录 A:版本对齐矩阵

| 鸿元版本 | 黄金契约 export | Muse 端 Sprint 切换 | 备注 |
|---|---|---|---|
| v45.0 | 11 | Sprint 1 PR-A | 初始 C-ABI |
| v45.3 | 50 | Sprint 0/1 | 5 P0 bug + DelegateToCloud handoff-tax 重构 |
| v45.4 | 57 | Sprint 1 | GAP-1/2/3/5/7 PR-B + 4 语言 bindings 同步 |
| v45.5 | 61 | Sprint 2 | GAP-4/6 + 5 dynamic mechanisms |
| v45.6 | 72→72 (含未公开的 +11) | Sprint 3 | P2 GAP-8/9/10/11 |
| v45.12 | +5 | Sprint 9 | 跨 PoC orchestrator + S3/OSS |
| v45.13 | +4 | Sprint 10 | cognitive orchestrator C-ABI |
| v45.15 | +2 | Sprint 12 | LocalFirstStrategy C-ABI |
| v45.16 | +1 | Sprint 13 | ResetHandoffStrategyMetrics |
| v45.17 | +1 | Sprint 14 | DualModelConfigure |
| v45.24 | +4 | Sprint 21 | GAP-12/13/14 C-ABI |
| **v45.27** | **70** | **Sprint 25 G 项** | **Anthropic Stream tool_use / Muse handoff-tax** |
| **v45.29** | **70** | **Sprint 26** | **JNA 签名重构(单 JSON 参)+ 字段对齐 + snake_case strategy + typo 修复;GAP-1/4/12/13/14 留 Sprint 26.5** |
| **v45.29** | **70** | **Sprint 26.5** | **GAP-4 MemoryEvolve + GAP-12/13/14 (ReverseChain/AdaptiveRank/PredicateCache) 4 JNA + 4 protocol method 实装;GAP-1 注释澄清(3-path routing 有意独立实装)。emulator 真 JNA 验证留 v45.30+** |

---

## 附录 B:变更日志

| 版本 | 日期 | 主要变更 |
|---|---|---|
| v1.0 | 2026-08 | 初始版本(Sprint 1 时代,黄金契约 41 export,4 条硬编码规则 + 11 GAP 待实装) |
| **v2.0** | 2026-09-15 | 文档重写,黄金契约对齐 v45.27(70 export);GAP-12/13/14 + Circuit Breaker × Retry + Anthropic/Gemini Stream tool_use + Sprint 25 G 项 handoff-tax Muse 端切换;**v3 redesign Sprint 1-25 全部完成,v45.27 黄金契约面 70 export** |
| **v2.1** | 2026-09-15 | **Sprint 26 P0 修复**:GAP-1/2/3/5 JNA 签名统一改单 JSON 参;GAP-5 输出 9 字段镜像 + snake_case strategy 映射;GAP-3 retrieve 字段对齐鸿元端 `entry_uuid`;`MemoryEntry` 加 `mimeType`/`matchType`/`score`/`rank`;namespace regex 升 v1.2;typo 修复 `JnaHonyuanMemoryBackend.kt` → `JnaHongyuanMemoryBackend.kt`;`PrivacyLevelEstimator` 接口迁移 `:core:hongyuan`。GAP-1/4/12/13/14 留 Sprint 26.5 |
| **v2.2** | 2026-09-15 | **Sprint 26.5 收口**:GAP-1 注释澄清(SOP §3.3 有意设计);GAP-4 MemoryEvolve 整数 threshold 绑定;GAP-12/13/14 JNA 实装 + protocol method 扩 4 方法 + 8 data class + 11+8 = 19 新单测;emulator 真 JNA 留 v45.30+ |
