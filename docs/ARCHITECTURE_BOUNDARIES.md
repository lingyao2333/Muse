# 架构边界：基座 vs 灵犀 vs muse-cloud

> **判定原则**：**"能做"的是基座，"该做"的是应用层**。基座提供无差别能力面，灵犀把它编排成有产品意图的体验。

| 轴 | 归基座 | 归应用层 |
|---|---|---|
| 通用性 | 多个下游产品都需要（Muse / Chorus / Sanctum / loom 等） | 只有 Muse 或一类人格应用需要 |
| 数据归属 | 与具体"用户/人格"无关，是工具/契约/算力 | 与 Muse 的"主人格/记忆库/人切换/加密"绑死 |
| 抽象层级 | 提供"能做 X"的能力面，不带产品意图 | 提供"应该做 X"的产品意图 |

---

## 三仓关系

```
┌────────────────────────────────────────────────────────────────────┐
│  GrandSource（基座：AI Agent Runtime SDK / 算力契约）                │
│  ─ Go + C-ABI;多厂商 LLM / RAG / 记忆 / 工具沙箱 / 安全层          │
│  ─ 输出:libhongyuan-sdk-{android,windows}.{so,dll} + hongyuan-sdk.aar│
│  ─ 受众:Chorus（企业 Agent）/ Sanctum（AI IDE）/ loom（多租户）...  │
└────────────────────────────┬───────────────────────────────────────┘
                             │ C-ABI 契约
                             │ HongyuanSDK_{Version,New,AgentRun,...}
                             ▼
┌────────────────────────────────────────────────────────────────────┐
│  Muse（灵犀：产品+三端客户端）                                       │
│  ─ 安卓 / iOS / 鸿蒙三端纯原生                                      │
│  ─ "个人智慧伴侣"产品意图:人格引擎 + 记忆驱动 + 隐私优先            │
│  ─ 消费 GrandSource 通用能力,通过 HongyuanSDK JNA 直连              │
│  ─ 默认零云依赖(PRIVATE 人格强禁),可选 muse-cloud 同步              │
└────────────────────────────┬───────────────────────────────────────┘
                             │ HTTP REST + JWT
                             │ /api/v1/{auth,sync,token,metering}
                             ▼
┌────────────────────────────────────────────────────────────────────┐
│  MuseCloud（灵犀个人 SaaS：边缘云）                                  │
│  ─ Go (Gin + GORM + Casbin + JWT + Argon2id)                        │
│  ─ 三平面架构:/api/v1 客户端 / /admin/v1 后管 / /internal 监控      │
│  ─ 业务规则:个人账号体系 / 密文 envelope / 双设备仲裁 / 计费维度    │
│  ─ 云端零知识:只见密文,不见明文(铁律)                               │
└────────────────────────────┬───────────────────────────────────────┘
                             │ /admin/v1 + Casbin RBAC
                             ▼
┌────────────────────────────────────────────────────────────────────┐
│  museCloud-admin-web（后管 UI,Vue 3 + TS）                          │
│  ─ 用户/角色/菜单/字典/模型配置/审计日志 CRUD                        │
│  ─ 内部运营使用,不参与灵犀终端用户体验                               │
└────────────────────────────────────────────────────────────────────┘
```

---

## 灵犀业务流程能力归属矩阵

> 来源:Muse/SPEC.md §3-§10 + config/muse.yaml + GrandSource adapters/llm + MuseCloud internal/*

| # | 能力 | 归属 | 归属依据 |
|---|---|---|---|
| 1 | 意图/复杂度粗判（决定 fast/orchestration/cloud） | 🟧 **Muse** | Muse 隐私+本地优先的路由策略；其他产品可不同 |
| 2 | 本地 llama.cpp fast_path | 🟧 **Muse** | Muse 本地优先承诺特有；其他产品可能全云 |
| 3 | `AgentRun` 编排（工具调用/多步规划） | 🟦 **基座** | 多产品通用（Chorus / Sanctum / loom） |
| 4 | `cloud_path` 第三方 API 调度 | 🟦 **基座** | Muse 默认关，但其他产品用 |
| 5 | `Complete` 单轮补全 | 🟦 **基座** | 通用 LLM 能力 |
| 6 | `RunStream/StreamDone/StreamReset` 流式 + 事件订阅 | 🟦 **基座** | 所有 LLM 调用方需要的传输层 |
| 7 | `RunWithSandboxMode` 工具沙箱 | 🟦 **基座** | 平台级安全约束，多产品复用 |
| 8 | `MemoryStore/Retrieve/Edit/Delete/Bulk` key-value 记忆 API | 🟦 **基座** | 通用记忆引擎后端 |
| 9 | 向量/语义记忆（双时态、显著度、检索） | 🟦 **基座** | 基座核心，Muse 只是消费方（SPEC §4） |
| 10 | MASTER/WORK/LIFE/PRIVATE 人格协议 | 🟧 **Muse** | 纯 Muse 概念，Chorus 无"人格切换" |
| 11 | 人格切换 = 上下文切换 + 用户确认 | 🟧 **Muse** | Muse 设计哲学，**禁止静默漂移** |
| 12 | 字段级加密（Keystore→DEK→AES-256-GCM） | 🟧 **Muse** | 隐私边界核心差异化；基座不强制 |
| 13 | SQLCipher 整库加密 | 🟧 **Muse** | Muse 隐私要求；基座是通用存储 |
| 14 | BIP39 助记词恢复 | 🟧 **Muse** | Muse 特有用户模型 |
| 15 | 端到端加密同步（offline-first、信封、versionVector） | 🟧 **Muse** | Muse 离线优先 + E2E 加密是产品特征 |
| 16 | 云端密文 blob 转发 | 🟨 **灰区** | 基座：传输/存储/CRUD/版本合并；Muse：SyncRecord envelope 加密 + deviceId 仲裁 |
| 17 | muse-cloud Auth（Argon2id+JWT） | 🟥 **MuseCloud** | Muse 个人账号体系；其他产品可能用企业 SSO |
| 18 | muse-cloud Sync 密文 CRUD + 仲裁 | 🟥 **MuseCloud** | Muse 双设备密文同步特有 |
| 19 | muse-cloud Token 15min/30d 轮换 | 🟥 **MuseCloud** | Muse 安全策略 |
| 20 | muse-cloud Metering（chat/embedding/image/tts 计数） | 🟥 **MuseCloud** | Muse 业务模型；存储和上报由 MuseCloud 承担 |
| 21 | L13 LLM Guard（prompt-injection 防御） | 🟦 **基座** | 安全层是横切关注点 |
| 22 | 12 层环境安全自检 `VerifyIntegrity` | 🟦 **基座** | 平台级信任根 |
| 23 | MuseCloud `modelconfig` 模型元数据 | 🟦 **基座** + 🟥 **MuseCloud** | 元数据存储归 MuseCloud；LLM 调度基础设施归基座 |
| 24 | `AuditQuery/QuotaCharge/Get` 审计/计量 | 🟦 **基座** | 平台级可观测性 |
| 25 | 多模态（image/audio/video）路由 + 厂商实现 | 🟦 **基座** | 通用算力 |
| 26 | 语音 tts/asr（一旦实现） | 🟨 **灰区** | 基座算子；Muse 启用策略（PRIVATE 禁云 tts） |
| 27 | PRIVATE 人格禁云（强制 cloud_path=false） | 🟧 **Muse** | 强制策略 |

> **图例**：🟦 基座 GrandSource  🟧 灵犀 Muse  🟥 muse-cloud SaaS  🟨 灰区（双层协作）

---

## 灰区能力拆分细则

### 记忆（基座 ↔ Muse）

| 层 | 责任方 | 内容 |
|---|---|---|
| 通用 KV / 向量 API | 基座 | `MemoryStore/Retrieve/Edit/Delete/Bulk` |
| 双时态排序 / 显著度 | 基座 | 基座实现，Muse 配置参数 |
| 人格作用域命名空间 | Muse | key 前缀 `persona:{MASTER,WORK,LIFE,PRIVATE}:...` |
| 跨人格隔离 | Muse | PRIVATE 永远不参与 export/sync |
| 显著度打分规则 | Muse | 业务策略，可由 Muse 调基座参数 |

### 同步（Muse ↔ muse-cloud）

| 层 | 责任方 | 内容 |
|---|---|---|
| 传输/存储/CRUD/版本合并 | muse-cloud | HTTP + DB + versionVector 单调校验 |
| SyncRecord envelope 加密 | Muse 客户端 | DEK 用各设备 X25519 公钥分别包裹 |
| deviceId 仲裁策略 | muse-cloud | Lamport + deviceId（Muse 客户端声明） |
| PRIVATE 不参与同步 | Muse 客户端 | collection 名隔离（`personas.private` 不上传） |

### muse-cloud 服务骨架 vs 业务规则

| 层 | 责任方 | 内容 |
|---|---|---|
| 服务骨架（HTTP + DB + 中间件） | muse-cloud 通用代码 | gin/gorm/casbin/jwt/argon2 |
| Auth 业务规则 | Muse 业务配置 | 个人账号体系、密码参数、token TTL |
| Sync 业务规则 | Muse 业务配置 | envelope 格式、冲突仲裁策略、collection 命名空间 |
| Metering 业务规则 | Muse 业务配置 | 计数维度（chat/embedding/image/tts） |

### 加密（分层）

| 层 | 责任方 | 内容 |
|---|---|---|
| 密码学原语 | 基座（如需要） | 通用 Tink / X25519 / Argon2id 工具 |
| 密钥派生层次 | Muse | Keystore → DEK → 字段级 AES-256-GCM |
| SQLCipher 整库 | Muse | 库级加密 + passphrase 派生 |
| BIP39 助记词 | Muse | 纯客户端，服务端不参与 |

> **原则**：**基座不做产品级密钥管理**——否则会侵入 Muse 的"100% 本地、PRIVATE 不外泄"承诺。

### 模型选型（双层职责）

| 决策 | 责任方 |
|---|---|
| 模型接入能力面（OpenAI/Qwen/GLM/DeepSeek/...） | 基座（已实现 14+ 厂商适配器） |
| Muse 选用哪些模型（`config/muse.yaml`） | Muse 业务配置 |
| 哪个模型适合端侧（Qwen3-1.7B / Phi-3 / Gemma-2-2B） | Muse owner 产品决策 |

---

## 关键边界判定（容易混淆的几条 FAQ）

**Q：向量记忆 / 双时态排序，是基座还是 Muse？**
> 基座。SPEC §4 写明"MemoryStore/MemoryRetrieve 经鸿元 MemoryStore"。但 Muse 在 key 命名空间加人格前缀、加显著度规则、加 PRIVATE 跨人格隔离。这是"通用记忆引擎 + Muse 命名/策略层"。

**Q：加密，是基座还是 Muse？**
> 两层分工：基座（如果有）提供密码学原语；Muse 负责密钥派生层次、SQLCipher、BIP39 助记词。**基座不做产品级密钥管理**。

**Q：muse-cloud 4 个服务，是基座还是 Muse？**
> **muse-cloud 是独立 SaaS，不是基座**。服务骨架（HTTP/DB/中间件）在 muse-cloud，业务规则（个人账号体系/密钥体系/计费维度）由 Muse 通过配置定义。MuseCloud README 自称"灵犀边缘云服务"印证这一点。

**Q：L13 LLM Guard、安全自检，基座还是 Muse？**
> 基座。`muse.yaml:38 hongyuan.llm_guard: true` 是开关，**实现和执行必须在基座**——这是平台级防御，Muse 不应该有自己的 prompt-injection 检测逻辑。

**Q：Muse 客户端会调用基座哪些 API？会调用 muse-cloud 哪些 API？**

| 调用方 → 被调方 | API | 何时 |
|---|---|---|
| Muse → 基座 | `HongyuanSDK_New / AgentRun / Complete / MemoryStore / MemoryRetrieve / RunStream / RunWithSandboxMode` | 每次对话/记忆读写（即使离线） |
| Muse → muse-cloud | `/api/v1/auth/{register,login,refresh,logout}` | 用户开启同步时 |
| Muse → muse-cloud | `/api/v1/sync/{push,pull}` | 用户开启同步 + 联网时 |
| Muse → muse-cloud | `/api/v1/metering/{record,me}` | 用户开启同步 + 联网时（仅计数） |
| Muse → muse-cloud | `/api/v1/token/{refresh,revoke,devices}` | Token 过期/主动撤销 |
| 基座 → muse-cloud | 无 | 基座是离线 SDK，不调用 SaaS |
| museCloud-admin-web → muse-cloud | `/admin/v1/*` | 内部运营 |

---

## 反向依赖（Muse 给基座提需求）

灵犀开发过程中如果发现基座缺能力，按以下流程反向提需求：

1. **业务意图明确** —— 灵犀产品决策已拍板（在 `Muse/SPEC.md §0/§5/§10`）
2. **基座能力缺口识别** —— 灵犀实现时调用 `HongyuanSDK_*` 遇到阻塞（如策略接口、批量语义、显著度参数）
3. **提需求单** —— 在 `GrandSource/.harness/reins/inference-expert/` 或 `core/llm/` 下挂 issue
4. **基座扩展** —— 基座 owner 评估通用性，若多产品需要则扩展 C-ABI；否则仅在 Muse 配置层实现
5. **闭环验证** —— Muse 重新调用新接口，跑回归冒烟

> 关键约束：**基座不做产品级决策**。即使 Muse 强烈要求基座实现"PRIVATE 禁云"策略，基座也不会做——这是 Muse 业务规则。

---

## 维护规约

- 任何新增能力必须先回答"它属于哪一层",再决定实现位置
- 边界争议默认走"通用性 > 数据归属 > 抽象层级"三轴判定
- 文档变更必须同步更新本文件 + `Muse/SPEC.md §3-§10` + `GrandSource/bindings/README.md`

---

## Muse ↔ 鸿元 C-ABI 协同接口契约(2026-09-11 v3 redesign)

> **背景**:Muse 启动 v3 redesign,把记忆 / 调度 / 推理 / 编排 / Agent 全部交给鸿元基座,Muse 只做 UI / Android 平台层 / 合规适配。
> 当前鸿元 `core/` 内部已实现所有能力,但 `sdkshared/` 的 C-ABI 表面只是"毛坯房"(11 项缺口,见 `Hongyuan-CABI-gaps.md` v1.1)。
> 本节记录 Muse 侧的 3 个 interface 契约,与鸿元 C-ABI 一一对齐。

### 3 个 Muse 侧 interface(本会话已落地)

| interface | 包路径 | 对应鸿元 C-ABI 缺口 | 当前 Muse 端实现 |
|---|---|---|---|
| `HongyuanHybridProvider` | `com.muse.protocol.hongyuan` | GAP-1 `RegisterHybridDispatcher` | `MuseCacheProvider` + `MuseLocalProvider` + `MuseRemoteProvider` + `MockEchoHybridProvider`(PR-A sample) |
| `HongyuanMemoryBackend` | `com.muse.protocol.hongyuan` | GAP-2/3/4 `MemoryStoreEntry/RetrieveByQuery/Evolve` + GAP-7 schema | `MemoryRepository`(走 Room + SQLCipher)+ `InMemoryMockMemoryBackend`(PR-A sample) |
| `HongyuanDualModelClient` | `com.muse.protocol.hongyuan` | GAP-5 `DualModelDecide` | `JnaHongyuanDualModelClient`(GAP-5 实装,调鸿元 v45.23+ `HongyuanSDK_DualModelDecide` C-ABI 48 决策组合)+ `InferenceRouterDualModelAdapter` thin forward(Sprint 25 G 项,删原本 4 条硬编码规则,仅异常 fallback 路径) |

### 三轴判定(为什么这 3 个 interface 归 Muse 不归基座)

按判定原则 "**能做**的是基座,**该做**的是应用层":

| interface | 通用性 | 数据归属 | 抽象层级 |
|---|---|---|---|
| `HongyuanHybridProvider` | 🟨 多产品可用(Chorus 等可能不同),但调度策略归应用层 | 🟧 Muse 三 provider 命名/优先级私有 | 🟧 Muse 端产品意图 |
| `HongyuanMemoryBackend` | 🟦 基座提供 C-ABI,interface 形状多产品共用 | 🟧 Muse 25 字段语义 + namespace 校验 | 🟦 Muse 端语义层 = 基座实现 |
| `HongyuanDualModelClient` | 🟧 **只有 Muse 有 5 种 Strategy + 隐私等级** | 🟧 Muse 私有决策表 | 🟧 Muse 端产品意图 |

**关键判断**:
- `HongyuanHybridProvider` / `HongyuanDualModelClient`:**契约归 Muse**(不同产品有不同决策)
- `HongyuanMemoryBackend`:**契约形态通用**,Muse 写接口给基座实现;但字段语义(25 字段 + namespace)Muse 私有

### Muse ↔ 鸿元 C-ABI 时序契约(2026-09-11)

```
T0  ── Muse 提 PR-A(本会话已就绪):
        3 个 Kotlin interface + 内存 mock + 31 单测 + 5 处 GAP-N 注释
T1  ── 鸿元提 PR-B:C-ABI 签名草稿(Mobile.go / hybrid.go 5 个 export)
T2  ── Muse 替换 mock → JNI 绑定(签名 1:1 对应)
T3  ── 鸿元合入 PR-B(C-ABI 实装 + 单测)
T4  ── Muse 删 workaround(FastPathBackend / InferenceRouter / OrchestrationPathBackend / MemoryItemEntity 9 字段)
T5  ── 鸿元 v45.3.0 release
T6  ── Muse 0.x.y release:删 Room 写入 / 规则 / echo mock
```

### 边界(哪些是 Muse 的,哪些是鸿元的)

**Muse 端独有**(绝不交给鸿元):
- 命名空间校验 (`namespace.matches("^[a-z]+:[A-Z]+:.+")`)
- 隐私等级 (privacyLevel 0-3) 的业务含义(PRIVATE 人格禁云)
- 5 种 Strategy 命名(Muse 业务语义,LOCAL_FIRST / REMOTE_FIRST / CACHE_ONLY / HYBRID_AUTO / OFFLINE_ONLY)
- 25 字段 MemoryEntry 的 Muse 9 字段映射(salience → importance / validTime → valid_time_ms 等)

**鸿元端负责**(但 C-ABI 未暴露,Muse 短期 mock):
- 向量相似度计算(`core/memory/multi_retriever.go` RRF 融合)
- 反投毒检查(`core/memory/guard.go`)
- 8 类规则 × 6 类意图 × 4 级隐私的真实决策表(`core/dual_model/rule_engine.go`)
- Agent 工具调用循环(`core/agent/` 多步推理)

### 关键边界判定(FAQ 续)

**Q:`HongyuanMemoryBackend` 是 Muse 的还是鸿元的?**
> 双层:Muse 写**契约 interface**(25 字段 + namespace + result 类),鸿元**实现 C-ABI**(storeEntry / retrieveByQuery / evolve)。
> 类似 `MemoryStore`/`MemoryRetrieve` KV API 的关系(参考边界矩阵 #8):通用记忆引擎 + Muse 命名/策略层。

**Q:这 3 个 interface 的 mock 是否会污染生产代码?**
> 不会。`com.muse.protocol.hongyuan.mock.*` 是纯 sample impl,放在 `mock/` 子包;Muse 生产代码用 `MuseCacheProvider` / `MemoryRepository` / `InferenceRouter`。
> 鸿元 v45.3+ 后,把这 3 个 mock 删掉,生产代码直接调 `HongyuanSDK_xxx`(签名 1:1 对应 mock)。

**Q:删 `InferenceRouter` 4 条硬编码规则后,Muse 路由决策怎么走?**
> 调 `HongyuanDualModelClient.decide()` → 鸿元 `DualModelDecide` 拿 `Strategy` → 转发对应 backend。
> Muse 端只剩 `HybridMode` 翻译层(Strategy.fromHybridMode 已实装在 `HongyuanDualModelClient.kt`)。
>
> **状态**:Sprint 25 G 项(2026-09-15)已完成。`InferenceRouterDualModelAdapter` 改为 thin forward + 异常 fallback;原 4 条硬编码规则(decide / pathToDecision / estimateComplexity)删除。17 单测全过(回归保证原 rule 1/2/3/4 + personaJson 解析 + privacyEstimator 委托 + complexity 不本地估算 + thin forward + 异常 fallback)。

---

**本节维护**:任何 3 个 interface 的演进(Signature / 字段 / mock 实现)须同步更新本文 + `Hongyuan-CABI-gaps.md` 状态列 + `Muse-CABI-progress.md` 决策日志。
