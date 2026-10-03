# 鸿元 SDK C-ABI 缺口清单(给鸿元团队)

> **背景**:Muse (灵犀) 启动 redesign v3,目标是把记忆 / 调度 / 推理 / 编排 / Agent 全部交给鸿元基座,Muse 只做 UI / Android 平台层 / 合规适配。
>
> 当前鸿元 `core/` 内部已经实现了所有能力(79 文件记忆、20 文件 dual_model、30 文件 agent、30 文件 orchestrator 等),但 `sdkshared/` 的 C-ABI 表面只是"毛坯房",Muse 接不进去。
>
> 本文档列出 **Muse 走完整闭环必需的 C-ABI 缺口**,鸿元团队按优先级补齐后,Muse 即可薄壳化。

---

## 更新日志

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-09-10 | 初版,11 项缺口 + 现状 / 需要 / workaround |
| **v1.1** | **2026-09-11** | **加 changelog / 状态列 / 验收标准 / JSON Schema / 时序契约;附录 3 个 interface 增补 Muse 提交顺序** |

---

## 缺口总览(11 项)

**状态图例**:`[ ]` 未开始 · `[~]` 进行中 · `[x]` 已完成 · `[!]` 阻塞 · `[?]` 待确认

| # | 缺口 C-ABI | 阻塞 Muse 能力 | 优先级 | 状态 | 验收标准 | 责任 | Muse 临时 workaround |
|---|----------|--------------|--------|------|---------|-----|-------------------|
| 1 | `RegisterHybridDispatcher` (C-ABI) | Muse 注入三 provider | **P0** | `[ ]` | 三 provider 注入可用,错误码 -1/-2/-3,单测覆盖 | 鸿元 | 让 `hybridComplete(mode=2)` 默认走 local;local 直调 `MuseLocalProvider` |
| 2 | `MemoryStoreEntry` (entry 级,非 KV) | Muse 记忆写入交给鸿元 | **P0** | `[ ]` | 25 字段全接受,namespace 校验,embedding null 走 BM25 | 鸿元 | `MemoryStore(key, JSON.stringify(entry))` 桥接 |
| 3 | `MemoryRetrieveByQuery` (entry 级) | Muse 记忆检索交给鸿元 | **P0** | `[ ]` | Top-K + 向量 / 图 / BM25 三路融合,反投毒检查 | 鸿元 | `MemoryDao.getTopBySalience`(FastPathBackend.kt:57-62) |
| 4 | `MemoryEvolve` (entry 级) | Muse 记忆演化交给鸿元 | P1 | `[ ]` | updates_json schema 校验,部分字段更新不丢历史 | 鸿元 | 不演化,`salience` 由 LLM 启发式 |
| 5 | `DualModelDecide` | Muse 路由决策交给鸿元 | **P0** | `[ ]` | 返回 5 字段 JSON,策略枚举完整 | 鸿元 | `InferenceRouter` 4 条硬编码规则 |
| 6 | `AgentRunWithTools` | Muse Agent 循环交给鸿元 | P1 | `[ ]` | steps + toolCalls + finalAnswer 完整 JSON,流式回调 | 鸿元 | `OrchestrationPathBackend` 32 行空实现,fallback echo |
| 7 | `MemoryEntry` schema 文档化 | Muse schema 与鸿元对齐 | **P0** | `[~]` | JSON Schema draft-7 公开,字段语义表 | 鸿元 + Muse | 临时 JSON 存 `value` 字段兜底 |
| 8 | `SubscribeEvent` 真实事件 | Muse 事件流 | P2 | `[ ]` | 事件类型枚举,异步回调线程模型明确 | 鸿元 | Muse 不用事件流 |
| 9 | `RegisterCallback` 真实回调 | Muse callback queue | P2 | `[ ]` | 回调签名固定 + 线程模型 | 鸿元 | Muse 不用 callback |
| 10 | `QuotaGet/QuotaCharge` C-ABI 文档化 | Muse 配额管理 | P2 | **退役** | 2026-10-04 owner 决策:基座 B2B 控制面能力,Muse C 端不启用不绑定;基座侧保留 | 鸿元 | — |
| 11 | `AuditQuery` schema 文档化 | Muse 审计日志 | P2 | **退役** | 2026-10-04 owner 决策:同上;且基座无 AuditEmit 写入方,InMemoryLog 恒空 | 鸿元 | — |

**鸿元 v45.3 PR 目标**:本次重点推 **5 个 P0 缺口**(1 / 2 / 3 / 5 / 7),补齐后 Muse 可完全薄壳化。

---

## 时序契约(Muse ↔ 鸿元协同)

> **核心问题**:3 个 interface 谁先提交?谁先合入?Muse 侧 mock 什么时候能跑?

### 协同时序

```
T0  ── Muse 提 PR-A:HongyuanMemoryBackend / HongyuanHybridProvider / HongyuanDualModelClient
        三个 Kotlin interface + mock 实现
        (纯 Kotlin,不依赖鸿元 C-ABI)

T1  ── 鸿元团队确认 C-ABI 签名(mobile.go 草稿 PR-B)
        与 PR-A 的 Kotlin interface 一一对应

T2  ── Muse 提 PR-A 更新:把 mock 实现替换为 JNI 调用
        JNI 桩 = 香港 C-ABI 函数签名

T3  ── 鸿元团队合入 PR-B:C-ABI export 落地 + 单测

T4  ── Muse 提 PR-A 更新:替换 workaround 为真 HongyuanSDK_xxx 调用

T5  ── 鸿元 v45.3.0 release(包含 PR-B)

T6  ── Muse 0.x.y release:删 Room 写入 / InferenceRouter 规则 / echo mock
```

### 关键约束

- **T0 不依赖鸿元**,Muse 可立即开工
- **T1 → T2 必须冻结签名**,中途改签名需要 Muse 同步改 PR-A(成本可控)
- **T6 必须等 T5**,否则 Muse release 会带着未发布的 C-ABI 依赖

### 阻塞风险

- [!] 若 T1 鸿元签名延后 → PR-A 暂用 mock,Muse 主线可继续
- [!] 若 T3 单测不过 → Muse PR-A 回退到 mock,等鸿元修

---

## 详细缺口规格

### 缺口 1: `RegisterHybridDispatcher` (C-ABI 暴露)

**现状**(`GrandSource/sdkshared/hybrid.go:373`):
```go
// 当前仅 Go-side 内部 API
func RegisterHybridDispatcher(handleID uint64, d *HybridDispatcher)
```

**问题**:鸿元 SDK 启动时不创建 default dispatcher;`hybridComplete` 调用时若未注册 → 返回 `"error: hybrid dispatcher not configured"`(`mobile.go:321`)。

**需要**:
```c
// C-ABI export
int32_t HongyuanSDK_RegisterHybridDispatcher(
    uint64_t handle,
    HongyuanHybridProvider cache,    // 三 provider 注入
    HongyuanHybridProvider local,
    HongyuanHybridProvider remote
);
```

**Muse 用途**:
- Muse 启动时注入三个 provider:
  - `MuseCacheProvider` → 走鸿元 `core/memory/TieredStore` 查缓存
  - `MuseLocalProvider` → 走 Muse `core/llama` + Qwen3.8 GGUF
  - `MuseRemoteProvider` → 走 MuseCloud HTTP / 用户第三方 API

**验收标准**:
- [ ] C-ABI 签名与本文档一致
- [ ] handle = 0 / 重复注册 / provider 为 null 三种错误路径返回明确错误码(-1/-2/-3)
- [ ] 文档给出 Muse 端调用时序图(register → 配置 → 调用 → 反注册)
- [ ] 单测覆盖 3 种错误路径 + 1 种正常路径

**参考**:
- 鸿元侧:`GrandSource/sdkshared/hybrid.go:373`
- Muse 侧期望调用:`MuseApp.onCreate` 启动时

---

### 缺口 2: `MemoryStoreEntry` (entry 级)

**现状**:
```c
// 当前 KV 级(GrandSource/sdkshared/mobile.go)
int32_t HongyuanSDK_MemoryStore(
    uint64_t handle,
    const char* key,           // 只是字符串
    const char* value          // 只是字符串
);
```
实现是 `h.memory[key] = value`,**进程内 map,无持久化无检索**。

**问题**:Muse 的 `MemoryItemEntity` 有 9 字段(embedding, salience, validTime, transactionTime, provenance 等),鸿元 `MemoryEntry` 有 25+ 字段(importance, decay, trust, risk, links, entities 等)。

**需要**:
```c
// C-ABI export (entry 级,非 KV)
int32_t HongyuanSDK_MemoryStoreEntry(
    uint64_t handle,
    const char* entry_id,           // UUID
    const char* namespace,          // "persona:MASTER:user.name"
    const char* content,            // 主体内容
    const float* embedding,         // 向量(可选,null = 走 BM25 路径)
    int32_t embedding_dim,          // 向量维度
    float importance,               // 0-1
    float decay,                    // 0-1
    const char* provenance_json,    // 溯源链
    int64_t valid_time_ms
);
```

**Muse 用途**:
- 鸿元 `core/memory/write_pipeline.go` 内部接管记忆治理
- Muse 只需 `MemoryStoreEntry(namespace, content, embedding)` 一行,鸿元自己:
  - 计算 salience / importance / decay
  - 加密持久化(L7 TEE 集成)
  - 建立 graph 关系链
  - 触发 `evolution_loop`

**验收标准**:
- [ ] 25 字段全接受(详见缺口 7 JSON Schema)
- [ ] namespace 格式校验,不合规返回 -10
- [ ] embedding = null 时自动降级到 BM25 路径
- [ ] 持久化失败时返回 -20,不内存堆积
- [ ] 单测覆盖 embedding 有 / 无 + namespace 合法 / 非法 + 持久化失败

**短期 workaround**:
- Muse `MemoryRepository` 仍写 Room
- 同时调 `MemoryStore(key="entry_uuid", value=JSON.stringify(entry))` 桥接
- 鸿元 v45.3+ 后删除 Room 写入,只调 `MemoryStoreEntry`

---

### 缺口 3: `MemoryRetrieveByQuery` (entry 级)

**现状**:只有 `MemoryRetrieve(key)` 返回单条 KV,无 entry 级查询。

**需要**:
```c
// C-ABI export
// 返回 JSON: [{"entry_id":"...","namespace":"...","content":"...","score":0.87,"fromCache":false}, ...]
int32_t HongyuanSDK_MemoryRetrieveByQuery(
    uint64_t handle,
    const char* query_text,         // 自然语言查询
    const char* namespace_filter,   // null = 全部
    int32_t top_k,
    float min_score,
    int32_t use_vector_search       // 0/1
);
```

**Muse 用途**:
- `MemoryScreen` 调 `MemoryRetrieveByQuery` 拿 Top-K
- 鸿元内部走 `core/memory/multi_retriever.go`(向量+图+BM25+RRF 融合)
- 鸿元 `core/memory/guard.go` 自动反投毒检查

**验收标准**:
- [ ] Top-K 排序按 RRF 融合分数,不走单一信号
- [ ] use_vector_search = 1 但 embedding 缺失时降级 + 返回 warn 字段
- [ ] 反投毒检查自动跑,被污染条目 score = 0 但仍返回(便于审计)
- [ ] namespace_filter 支持通配符(如 `persona:MASTER:*`)
- [ ] 单测覆盖 BM25 only / Vector only / Hybrid 三种模式

**短期 workaround**:
- Muse `MemoryDao.getTopBySalience(personaId, minSalience=0.3f, limit=5)` (FastPathBackend.kt:57-62)

---

### 缺口 4: `MemoryEvolve` (entry 级)

**现状**:只有 `MemoryDelete(key)` / `MemoryEdit(key, value, provenance_json)`,无 entry 级字段更新。

**需要**:
```c
int32_t HongyuanSDK_MemoryEvolve(
    uint64_t handle,
    const char* entry_id,
    const char* updates_json,       // {"importance":0.9,"decay":0.5,...}
);
```

**Muse 用途**:记忆演化(用户标记"已记住"或"忘记"时触发)。

**验收标准**:
- [ ] updates_json schema 校验(必须符合缺口 7 字段集)
- [ ] 部分字段更新不丢历史(decay 重新计算,importance 累加而非覆盖)
- [ ] 返回 evolve 后的完整 entry JSON
- [ ] 单测覆盖字段子集更新 + 非法 updates 拒绝

**优先级**:P1(短期 Muse 暂不演化,只增不删)。

---

### 缺口 5: `DualModelDecide` (C-ABI 暴露)

**现状**:鸿元 `core/dual_model/rule_engine.go`(8 类规则 + 6 类意图 + 4 级隐私 + 5 种策略)完全没有 C-ABI 导出。

**Muse 临时 `InferenceRouter.decide()` 硬编码 4 条规则**(`InferenceRouter.kt:53-78`):
```kotlin
if (request.isOffline) → FAST_PATH
else if (personaType == PRIVATE) → FAST_PATH
else if (!cloudEnabled) ...
else (cloudEnabled) ...
```

**需要**:
```c
// C-ABI export
// 返回 JSON: {"strategy":"LocalFirst","reason":"complexity_low_privacy_high","privacyLevel":2,"complexity":"SIMPLE"}
int32_t HongyuanSDK_DualModelDecide(
    uint64_t handle,
    const char* query_text,
    const char* persona_json,       // 完整 persona 描述
    int32_t cloud_enabled,
    int32_t is_offline,
    int32_t requires_memory,
    int32_t requires_tools
);
```

**Muse 用途**:
- 调 `DualModelDecide` 拿 `strategy` / `reason` / `privacyLevel` / `complexity`
- 用 `strategy` 决定 `HybridMode`(Auto / Offline / Online / OfflineFirst / OnlineFirst)
- 用 `reason` + `privacyLevel` 决定 UI 显示

**验收标准**:
- [ ] 返回 JSON 5 字段齐全,字段类型稳定
- [ ] strategy 枚举:`LocalFirst / RemoteFirst / CacheOnly / HybridAuto / OfflineOnly`
- [ ] privacyLevel 取值 0-3,与 `InferenceRouter` 隐私等级表一一对应
- [ ] 决策延迟 < 10ms(纯规则,不能调用 LLM)
- [ ] 单测覆盖 8 类规则 × 6 类意图组合(48 条)

**短期 workaround**:
- `InferenceRouter` 保留,4 条规则
- 标记 `// GAP-5: 等鸿元 v45.3+ DualModelDecide C-ABI` 注释

---

### 缺口 6: `AgentRunWithTools` (C-ABI 暴露)

**现状**:`HongyuanSDK_AgentRun(input)` 是 echo mock(`mobile.go`)。

**Muse 临时**:`OrchestrationPathBackend.kt` 仅 32 行,`@Inject constructor()` 无依赖。

**需要**:
```c
// C-ABI export
// 返回 JSON: {"steps":[{"role":"assistant","content":"...","toolCalls":[]}, ...],"finalAnswer":"...","toolCalls":[{"name":"...","args":{...}}]
int32_t HongyuanSDK_AgentRunWithTools(
    uint64_t handle,
    const char* input,
    const char* tools_json,          // [{"name":"search","params":{...}}]
    int32_t max_steps
);
```

**Muse 用途**:
- 复杂对话 / 工具调用 / 多步推理
- Muse UI 显示每步 + tool calls

**验收标准**:
- [ ] steps + toolCalls + finalAnswer 完整 JSON
- [ ] 支持流式回调(若走 step-by-step,鸿元需 `SubscribeEvent` 缺口 8 配合)
- [ ] max_steps = 0 时不限步数,> 0 时硬截断
- [ ] tool 失败重试策略明确(默认 2 次)
- [ ] 单测覆盖 echo / 单 tool / 多 tool / 超 max_steps 四种场景

**短期 workaround**:
- 走 `FastPathBackend`(鸿元 `hybridComplete`)

---

### 缺口 7: `MemoryEntry` schema 文档化

**现状**:
- 鸿元 `core/memory/memory.go` 的 `MemoryEntry` 是 Go struct,无 C-ABI 文档
- Muse `MemoryItemEntity` 9 字段,鸿元 25+ 字段

**需要**:鸿元团队出 `MemoryEntry` 的 C-ABI schema 文档(JSON Schema / Protobuf)。下面给出**最小可工作版本**(v1.1 草稿,鸿元团队确认后冻结)。

```json
{
  "$schema": "http://json-schema.org/draft-07/schema#",
  "title": "HongyuanMemoryEntry",
  "type": "object",
  "required": ["id", "namespace", "content", "importance", "decay", "valid_time_ms"],
  "properties": {
    "id":                 { "type": "string", "format": "uuid", "description": "全局唯一 ID" },
    "namespace":          { "type": "string", "pattern": "^[a-z]+:[A-Z]+:.+", "description": "分层命名空间,格式 tier:type:scope" },
    "content":            { "type": "string", "minLength": 1, "maxLength": 65536, "description": "主体内容" },
    "embedding":          { "type": "array", "items": { "type": "number" }, "description": "向量表示,null 走 BM25" },
    "importance":         { "type": "number", "minimum": 0, "maximum": 1, "description": "0-1,自动衰减" },
    "decay":              { "type": "number", "minimum": 0, "maximum": 1, "description": "0=永不衰减,1=立即衰减" },
    "valid_time_ms":      { "type": "integer", "minimum": 0, "description": "生效时间(epoch ms)" },
    "transaction_time_ms":{ "type": "integer", "minimum": 0, "description": "事务时间(epoch ms)" },
    "provenance": {
      "type": "object",
      "description": "溯源链",
      "properties": {
        "source":    { "type": "string" },
        "actor":     { "type": "string" },
        "timestamp_ms": { "type": "integer" },
        "chain":     { "type": "array", "items": { "type": "string" } }
      }
    },
    "trust_status":       { "type": "string", "enum": ["trusted", "unverified", "tainted"], "description": "反投毒标记" },
    "risk_score":         { "type": "number", "minimum": 0, "maximum": 1, "description": "鸿元 guard 模块打分" },
    "links":              { "type": "array", "items": { "type": "string", "format": "uuid" }, "description": "关联 entry_id 列表" },
    "entities": {
      "type": "array",
      "items": {
        "type": "object",
        "properties": {
          "name":  { "type": "string" },
          "type":  { "type": "string" },
          "score": { "type": "number" }
        }
      }
    },
    "reviewed_by":        { "type": "string", "description": "审计人 / 模块" },
    "review_notes":       { "type": "string" }
  }
}
```

**字段语义表**(Muse 必读):

| 字段 | Muse 9 字段对应 | Muse 处理 |
|---|---|---|
| id | memoryItemId | 直传 UUID |
| namespace | personaId 派生 | 拼接 `persona:${personaId}:${scope}` |
| content | content | 直传 |
| embedding | embedding | 直传(FloatArray → float*) |
| importance | salience | 直传(语义同) |
| decay | (无) | 留鸿元默认 |
| valid_time_ms | validTime | 直传 epoch ms |
| transaction_time_ms | transactionTime | 直传 |
| provenance | provenanceJson | 直传 JSON |
| trust_status | (无) | 鸿元自动填,Muse 只读 |
| risk_score | (无) | 鸿元自动填,Muse 只读 |
| links | (无) | 鸿元自动建立,Muse 只读 |
| entities | (无) | 鸿元 NER,Muse 只读 |
| reviewed_by / review_notes | (无) | Muse UI 不显示 |

**验收标准**:
- [ ] JSON Schema 公开到鸿元 `core/memory/schema/memory_entry_v1.json`
- [ ] 字段语义表与 JSON Schema 一一对应
- [ ] Muse 端能根据 schema 自动生成 Kotlin data class(`@JsonClass(generateAdapter = true)`)
- [ ] 鸿元 v45.3+ 提供 schema 校验工具(`hongyuan-cli validate-entry`)

**Muse 短期兼容**:
- Muse `MemoryItemEntity` 加 16 个可空字段(与鸿元 25 字段对齐)
- `value` 字段(JSON 序列化)兜底存鸿元额外字段

---

### 缺口 8-11: 事件 / 回调 / 配额 / 审计(低优)

**缺口 8**: `SubscribeEvent` 真实事件流 — Muse 暂用不上
**验收**:事件类型枚举(`MEMORY_WRITTEN / MEMORY_EVOLVED / GUARD_TRIGGERED` 等)+ 异步回调线程模型明确(主线程 / 工作线程 / 自管线程池)

**缺口 9**: `RegisterCallback` 真实回调 — Muse 暂用不上
**验收**:回调签名固定 + 线程模型 + 错误恢复策略

**缺口 10**: `QuotaGet/QuotaCharge` 文档化 — **已退役**(2026-10-04 owner 决策)
基座 v45.15 SaaS 多租户控制面能力,面向 B2B 部署形态;Muse 为 C 端单机形态,不启用不绑定,基座侧保留。
(技术备注:基座实现为纯内存 QuotaTracker、QuotaCharge 只按次数不数 token,进程重启清零,即便启用也撑不起真实计费场景)

**缺口 11**: `AuditQuery` schema 文档化 — **已退役**(2026-10-04 owner 决策)
同缺口 10;另有基座侧硬伤:81 个 export 中无 AuditEmit 写入接口,globalAuditLog 固定 InMemoryLog 且无 SDKInit 注入,查询恒返回空数组。Muse 侧"可审计"若未来落地,数据源应为 Muse 自有行为日志(Room/DecisionLog),或等基座补 AuditEmit + 持久化注入后再评估。

---

## Muse 短期 + 长期策略

### 短期(等 C-ABI 之前,Muse 改造可独立推进)

Muse 改造为**接口契约对齐鸿元**,但**实现仍用 Room + SQLite**:
- `MemoryRepository` 改实现 `HongyuanMemoryBackend` 接口,但 Room 仍在背后
- `MuseLocalProvider` 改实现 `HongyuanHybridProvider`,直接调 llama.cpp
- `MuseRemoteProvider` 改实现 `HongyuanHybridProvider`,直接调 MuseCloud HTTP
- `MuseCacheProvider` 新建,实现 `HongyuanHybridProvider`,查 Room Top-K
- `InferenceRouter` 硬编码规则保留,但**接口对齐鸿元 dual_model**

### 长期(等鸿元 C-ABI 扩容后,Muse 删冗余)

- `MemoryRepository` 删 Room 写入,只调 `MemoryStoreEntry`
- `InferenceRouter` 删规则,只调 `DualModelDecide`
- `OrchestrationPathBackend` 调 `AgentRunWithTools`

---

## 鸿元 v45.3 PR 目标

> **优先解决 P0:缺口 1 / 2 / 3 / 5 / 7**(5 个)
> 这 5 个补齐后,Muse 可完全薄壳化,所有记忆 / 调度 / 推理走鸿元。

提交给鸿元团队的 PR 描述:
```
Title: [C-ABI] v45.3 暴露 entry 级记忆 + 路由决策 + dispatcher 注册

P0 缺口(本次):
- [ ] 缺口 1: HongyuanSDK_RegisterHybridDispatcher(C-ABI)
- [ ] 缺口 2: HongyuanSDK_MemoryStoreEntry(C-ABI, entry 级)
- [ ] 缺口 3: HongyuanSDK_MemoryRetrieveByQuery(C-ABI, entry 级 + 向量检索)
- [ ] 缺口 5: HongyuanSDK_DualModelDecide(C-ABI)
- [ ] 缺口 7: MemoryEntry schema 文档化(JSON Schema)

依赖:Muse 侧 HongyuanMemoryBackend / HongyuanHybridProvider / HongyuanDualModelClient
       三个 interface 在 PR 中一并提供(Kotlin + JNI Go-side stub)

影响范围:
- sdkshared/mobile.go:新增 5 个 export
- sdkshared/hybrid.go:HybridDispatcher 暴露给 c-shared
- core/memory/memory.go:MemoryEntry 添加 c-abi 注释
- core/memory/schema/memory_entry_v1.json:新增 schema 文件
- core/dual_model/router.go:Decide() 添加 c-abi 包装
```

---

## 附录: Muse 侧适配的 3 个 Interface(待鸿元 C-ABI 落地后 import)

```kotlin
// Muse 端期望的鸿元接口(JNI / Go-side)
package com.hongyuan.sdk

interface HongyuanHybridProvider {
    fun name(): String
    fun available(): Boolean
    fun complete(ctx: Context, req: HybridRequest): HybridResponse?
    fun stream(ctx: Context, req: HybridRequest, callback: StreamCallback)
}

interface HongyuanMemoryBackend {
    fun storeEntry(entry: MemoryEntry): StoreResult
    fun retrieveByQuery(query: MemoryQuery): List<MemoryEntry>
    fun getById(entryId: String): MemoryEntry?
    fun evolve(entryId: String, updates: Map<String, Any>): EvolveResult
    fun delete(entryId: String): DeleteResult
    fun getStats(): MemoryStats
}

interface HongyuanDualModelClient {
    fun decide(query: DualModelQuery): DualModelDecision
}
```

**提交顺序**(参考"时序契约"):
1. **T0** Muse 提交 PR-A(纯 Kotlin interface + mock 实现,无鸿元依赖)
2. **T1** 鸿元 PR-B 草稿(C-ABI 签名),Muse 同步更新 PR-A mock 签名
3. **T2** Muse 替换 mock 为 JNI 调用
4. **T3** 鸿元合入 PR-B
5. **T4** Muse 替换 workaround 为真 HongyuanSDK_xxx 调用

鸿元 v45.3 PR 把这三个 interface 用 c-abi 实现并导出,Muse 即可把 Room / InferenceRouter / FastPathBackend 改为薄壳。

---

**维护**:本文档随 Muse redesign 进度更新。任何 Muse 侧实现的"鸿元已经能做但 C-ABI 没暴露"的能力,补到本文档 P0 列表。