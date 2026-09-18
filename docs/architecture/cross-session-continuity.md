# 跨会话连续性成熟度评估

> **状态**: `draft` — 评估完成,修复路径已识别,**未启动实施**
> **owner**: Muse 团队 + GrandSource 协同
> **创建**: 2026-09-10
> **关联**: [[ARCHITECTURE_BOUNDARIES]]、[[../SPEC.md §4 数据模型]]、[[../SPEC.md §9 同步策略]]、[[data-model]]、[[crypto-spec]]、[[inference-routing]]

---

## 0. 摘要 TL;DR

| 评估项 | 评分 | 说明 |
|---|---|---|
| **整体完备度** | ⭐⭐⭐ (3/5) | 基础架构扎实,情感/任务续接/演化三个维度有断崖 |
| **修复确定性** | 高 | 6 个断点全部有明确修复路径,无架构级别决策 |
| **修复成本** | 总计 8-12 周 | 按 ROI 顺序修,第 1 步 1-2 周就能解锁已有能力 |
| **关键断点** | `SyncWorker` 落库 caller 缺失 | 1 个 caller 缺失,导致 envelope 同步链路空转 |

**核心结论**: **架构层够了,应用层不够**。信封信封、Persona 引擎、Sync 仲裁器、双时态记忆 schema —— 这些都完整。缺的是**应用层的"数据流"和"schema 字段"**。

---

## 1. 评估范围

按用户提出的 4 个粒度 × 4 个跨维度,系统评估 Muse 当前在"跨会话连续性"上的能力成熟度。

### 1.1 评估粒度(共享什么)

1. **事实类记忆**:用户偏好 / 历史事件 / 已学知识
2. **情感/关系基调**:信任度 / 亲近度 / 未解决的情绪
3. **当前任务上下文**:用户在做什么 / 卡在哪里
4. **个性化表达风格**:语气 / 称呼 / 笑话 / 语言偏好

### 1.2 评估维度(跨什么)

- **同会话内**:当前对话上下文
- **跨会话**:同一用户多次会话(空会话创建)
- **跨设备**:同一用户多设备(手机/桌面/Web)
- **跨时间**:同一会话/同一用户长时间间隔
- **跨 agent**:不同 persona / 不同产品

### 1.3 评分标准

| 等级 | 含义 |
|---|---|
| ⭐⭐⭐⭐⭐ | 完整闭环,自演化 |
| ⭐⭐⭐⭐ | 有,但需人工触发 |
| ⭐⭐⭐ | 基础在,深度缺 |
| ⭐⭐ | 有,但破洞明显 |
| ⭐ | 仅占位,未实装 |
| ❌ | 完全缺失 |

---

## 2. 分项评估

### 2.1 事实类记忆(用户偏好/历史事件/已学知识)

| 维度 | 现状 | 评分 | 文件:行号 |
|---|---|---|---|
| **同会话内** | FastPathBackend 每轮自动写 `persona:MASTER:user.message.<ts>` (salience=0.5, provenance=fast_path) | ⭐⭐⭐⭐ | `core/inference/.../FastPathBackend.kt:106-126` |
| **跨会话** | MemoryItem 按 `persona_id + memory_key` 持久化,新会话默认继承 namespace | ⭐⭐⭐⭐ | `core/memory/.../MemoryItemEntity.kt:33-68` |
| **跨设备** | envelope 加密就位 + SyncArbiter push/pull,但 **Pull 落库断点 0 caller** | ⭐⭐ | `feature/sync/.../SyncWorker.kt:76-83` |
| **跨时间** | 双时态 (validTime + transactionTime) + salience 在 schema 上,但**无自动摘要/衰减/重写回路** | ⭐⭐ | `MemoryItemEntity.kt:33-68` |
| **跨 agent** | 不同 persona 命名空间隔离 (`persona:/system:` 硬前缀),MASTER 是 user-global | ⭐⭐⭐⭐ | `core/memory/.../MemoryRepository.kt:112-116` |

**小评: ⭐⭐⭐** —— 基础在,但跨设备落库和跨时间演化是断点。

### 2.2 情感/关系基调(信任度/亲近度/未解决的情绪)

| 维度 | 现状 | 评分 |
|---|---|---|
| **同会话内** | 无任何情感抽取,`MessageEntity` 无 emotion 字段,`MemoryItem` 无情感 schema(只能靠 provenance 字符串约定) | ⭐ |
| **跨会话** | 无"信任度累积"机制,每会话从零开始 | ⭐ |
| **跨设备** | PRIVATE persona 强制禁云 (`PersonaEngine.kt:98-102`),情感类数据天然不会上云 | N/A(设计如此) |
| **跨时间** | 无情感衰减/再巩固机制 | ❌ |
| **跨 agent** | 无 | ❌ |

**小评: ⭐** —— 完全没实装,连 schema 都没有。

**关键短板**:
- `PersonaEntity` 只有 `id / type / name / allowSilentDrift / publicKeyX25519`,**没有 trust / 情感 / 称呼 / 偏好字段**
  - 见 `core/persona/.../PersonaEngine.kt:52-58`、`core/protocol/.../Persona.kt:38-58`
- PersonaEngine 注释自承"切换 = 上下文切换,不是状态切换" —— 哲学上就拒绝累积情感状态
- `provenance` 字段是字符串,靠约定前缀 (`e.emotion.trust.delta`) 但**无 first-class 验证**

### 2.3 当前任务上下文(用户在做什么/卡在哪里)

| 维度 | 现状 | 评分 | 文件:行号 |
|---|---|---|---|
| **同会话内** | `InferenceRouter` + StateFlow 流式决策 (`ChatViewModel.kt`),消息流连续 | ⭐⭐⭐⭐⭐ | `feature/chat/.../ChatViewModel.kt:113-123` |
| **跨会话** | **完全缺失** —— 新会话是空白,无"上次我们在做 X"的续接 | ⭐ | `SessionRepository.kt:30-46` |
| **跨设备** | 取决于第一步;如果不修 SyncWorker 落库,跨设备也无 | ⭐ | (继承 `SyncWorker.kt:76-83` 断点) |
| **跨时间** | 同上 | ⭐ | (继承同上) |
| **跨 agent** | GrandSource 有 `AgentMessage` envelope (v1.85, sender/recipient/taskID/correlationID),但**Muse Android 不依赖它**(Muse 走自己的 SyncRecord) | ⭐⭐ | `GrandSource/core/llm/agent_message.go:48-62` |

**小评: ⭐⭐** —— 会话内一流,跨会话是断崖。

**关键短板**:
- `SessionEntity` 无 `summary` / `inheritsFromSessionId` 字段
  - 见 `core/memory/.../SessionEntity.kt:32-54`
- `createNewSession()` 直接空白创建,**不读**同 persona 的最近会话
  - 见 `feature/chat/.../ChatViewModel.kt:113-123`
- `MessageEntity.memoryKeys` 字段只在 append 时记录,**读侧从不消费**(`ChatViewModel.kt` 不读)

### 2.4 个性化表达风格(语气/称呼/笑话/语言偏好)

| 维度 | 现状 | 评分 |
|---|---|---|
| **同会话内** | 通过 Persona 切换实现 (MASTER/WORK/LIFE/PRIVATE 各自 system prompt 风格) | ⭐⭐⭐ |
| **跨会话** | Persona 持久化在 DataStore(**M2-Phase-D TODO 还没实装**,见 `CHANGELOG.md:563`) | ⭐⭐ |
| **跨设备** | Persona 同步走 envelope,但 sync 落库断点同上 | ⭐⭐ |
| **跨时间** | 无风格演化(用户从"啰嗦"变"简短"AI 学不到) | ⭐ |
| **跨 agent** | 不同 persona 各自独立 namespace,**无法跨 persona 共享风格学习** | ⭐⭐ |

**小评: ⭐⭐** —— 依赖 Persona 切换,但 Persona 本身的演化能力弱。

---

## 3. 综合诊断

### 3.1 已完整的能力(不需要再投入)

1. **跨设备密钥安全**:M4 envelope + per-device X25519 keypair
   - `feature/sync/.../crypto/EnvelopeEncryptor.kt:48-57`
2. **会话内流式推理**:InferenceRouter + StateFlow (`M2-Phase-D`)
   - `feature/chat/.../ChatViewModel.kt:113-123`
3. **Persona 隔离边界**:MASTER/WORK/LIFE/PRIVATE 四人格,PRIVATE 强制禁云
   - `core/persona/.../PersonaEngine.kt:98-102, 152`
4. **MemoryItem 双时态**:schema 设计本身是合理的
   - `core/memory/.../MemoryItemEntity.kt:33-68`

### 3.2 有但有断点的能力

1. **跨设备同步**:envelope + SyncArbiter + Pull 都齐了,**只差 SyncWorker 落库 1 个 caller**
2. **跨会话记忆**:MemoryItem 持久化在,新会话默认继承 namespace,**但无"主动注入"机制**

### 3.3 完全没有的能力

1. **情感记忆**:无 schema、无抽取、无衰减
2. **任务上下文续接**:无 summary 字段、无 inherit 指针
3. **表达风格演化**:用户偏好变化 AI 学不到
4. **跨时间衰减/再巩固**:salience 字段在但无自动管理

### 3.4 关键断点(按修复 ROI 排)

| 断点 | 文件:行号 | 修复工作量 | 解锁能力 |
|---|---|---|---|
| **#1** SyncWorker 落库 caller 缺失 | `feature/sync/.../SyncWorker.kt:76-83` | 1-2 周 | **解锁所有跨设备能力**(包括已存在的 Persona 同步) |
| **#2** SessionEntity 缺 `summary` / `inheritsFromSessionId` | `core/memory/.../SessionEntity.kt:32-54` | 2-3 周 | 解锁跨会话连续性 |
| **#3** MessageEntity.memoryKeys 读侧不消费 | `MessageEntity.kt:16-19` + `ChatViewModel.kt` | 1 周 | 解锁"AI 记住用户引用过的记忆" |
| **#4** 无情感 schema (trust/addressing/tone/unresolved) | `PersonaEngine.kt:52-58` + `Persona.kt:38-58` | 2-3 周 | 解锁情感连续性 |
| **#5** InferenceRouter 无"会话结束触发摘要"钩子 | `inference-routing.md`(spec) | 1 周 | 解锁跨时间衰减 |
| **#6** PersonaEngine 拒绝状态累积(哲学层面) | `core/persona/.../PersonaEngine.kt:9-13` | 设计决策 | 决定 #4 的归宿 |

---

## 4. 关键设计冲突与决策建议

### 4.1 设计冲突

**PersonaEngine 当前设计哲学拒绝状态累积**(注释明确"切换 = 上下文切换,不是状态切换")。但"跨会话情感/关系延续"**本质上就是把情感状态累积起来**。这两个设计原则**直接冲突**。

### 4.2 两种解法

**解法 A:把情感/信任累积放在 MemoryItem 层,不动 PersonaEngine 哲学**(推荐)
- 情感 = `persona:MASTER:rel.trust.<topic>` 等约定 key 的 MemoryItem
- PersonaEngine 仍然"切换不状态切换",但 persona 的 system prompt 从 memory 里抽 `rel.*` 注入
- **符合现有哲学,推荐**

**解法 B:改 PersonaEngine 哲学,允许状态累积**
- Persona 变成"有状态的长期身份"
- **违背 v1.85 注释,破坏向后兼容,不推荐**

### 4.3 推荐决策

**选 A,把情感连续性的设计层放在 MemoryItem,而不是 PersonaEngine。**

具体新增的命名空间约定:

| Memory Key 模板 | 含义 | 同步策略 |
|---|---|---|
| `persona:MASTER:rel.trust.<topic>` | 用户对 AI 在某 topic 上的信任度 | sync(PRIVATE 之外) |
| `persona:MASTER:rel.addressing.<user>` | 用户对 AI 的称呼("小 M"/"老师"/"哥") | sync(PRIVATE 之外) |
| `persona:MASTER:rel.tone.<user>` | 用户偏好的语气("简短"/"啰嗦点"/"不要 emoji") | sync(PRIVATE 之外) |
| `persona:MASTER:rel.unresolved.<topic>` | 上次没解决的情绪("上次我没说清楚,他好像有点失望") | **device-private** |
| `persona:MASTER:rel.formality.<user>` | 正式度偏好 | sync(PRIVATE 之外) |

**情感字段同步策略**:
- 信任度、称呼、语气、正式度 → 可跨设备同步(用 envelope)
- unresolved(未解决情绪) → **强制本地**,不上云(尊重用户情感隐私)

---

## 5. 推荐修复路径

按 ROI(修复成本 / 解锁能力)排序,共 6 步:

### Step 1(P0,最紧急,1-2 周):修 SyncWorker 落库断点

**现状**: `SyncWorker.doWork()` pull 出 `PulledRecord` 后只 output Data,**0 caller 落库**(`SyncWorker.kt:76-83` 自承注释"由 caller 落库")

**改法**: 在 Worker 末尾加 `MemoryRepository.upsertByEnvelope(envelope)`,按 `collection` 分发到 Layer 1/2/3 写入路径

**这一步解锁所有跨设备能力**,后面所有方案都建立在这之上。

### Step 2(P1,2-3 周):加 Session 摘要 + 继承指针

**Schema 改动**: `SessionEntity` 新增
- `summary: String?`(LLM 生成的本会话摘要)
- `inheritsFromSessionId: String?`(新会话继承的上一个会话)

**写入触发**: `InferenceRouter` 会话结束时(或消息数 > N 时)调一次本地小模型(Phase E 的 Qwen3.8)生成摘要

**读取触发**: `ChatViewModel.createNewSession()` 时查最新 `lastMessageAt < N小时` 的同 persona 会话 → 若有摘要 + 用户确认 → 继承

**这一步解锁跨会话延续**,但**不解决跨时间衰减**。

### Step 3(P1,并行 2-3 周):把情感/信任/称呼变成 first-class schema

**复用 MemoryItem,加约定 key 命名空间**(见 §4.3 表格)

**写入点**: `FastPathBackend.kt:106-117` 已经有现成的 memory store 路径,加一个轻量 LLM 抽取(让 Qwen3.8 从对话里抽情感标记)

**读取点**: `PersonaEngine.buildPersonaContext()` 在切换 persona 时自动把 `rel.*` 记忆注入 system prompt

### Step 4(P2,1 周):让 MessageEntity.memoryKeys 读侧可消费

**现状**: `MessageEntity.memoryKeys` 字段只在 append 时记录,**读侧从不消费**

**改法**: 在 `ChatViewModel` 加载历史消息时,把 `memoryKeys` 关联的 memory 内容以"引用块"形式注入 prompt context

### Step 5(P2,1 周):InferenceRouter 加"会话结束触发摘要"钩子

**钩子位置**: `ChatViewModel` 检测到 `sendMessage` 后 5 分钟无新消息 + `messageCount > 20` → 触发一次摘要生成

**底层调用**: 走 `FastPathBackend` 或 `OrchestrationPath`(Phase E Qwen3.8)

### Step 6(P3,设计决策):评估是否允许 PersonaEngine 累积情感状态

**前提**: 如果 Step 3 的 MemoryItem 命名空间方案落地后,发现"情感注入 system prompt"的延迟/不自然导致体验下降,再考虑解法 B

**当前不建议启动** —— 这是哲学层变更,需要在数据驱动下决策

---

## 6. 三层数据流设计(参考)

```
┌─────────────────────────────────────────────────────────┐
│ Layer 3: Session 上下文(session-private,不同步)         │
│   - SessionEntity.summary(新增)                         │
│   - SessionEntity.inheritsFromSessionId(新增)           │
│   - MessageEntity 全文(现有)                            │
└─────────────────────────────────────────────────────────┘
                         ↑ ChatViewModel 自动继承
┌─────────────────────────────────────────────────────────┐
│ Layer 2: Persona 记忆(user-global + sync)               │
│   - MemoryItem person:MASTER:* 事实(现有)               │
│   - MemoryItem person:MASTER:rel.trust.*(新增约定)      │
│   - MemoryItem person:MASTER:rel.addressing(新增约定)    │
│   - MemoryItem person:MASTER:pref.*(现有)               │
└─────────────────────────────────────────────────────────┘
                         ↑ FastPathBackend 写入钩子
┌─────────────────────────────────────────────────────────┐
│ Layer 1: 信封同步(envelope 加密,collection 命名)        │
│   - collection="memory.persona-MASTER" → 跨设备 Layer 2 │
│   - collection="session.<id>" → 跨设备 Layer 3 摘要    │
│   - PRIVATE persona 不进 collection(强制本地)           │
└─────────────────────────────────────────────────────────┘
```

---

## 7. 隐私与边界

### 7.1 数据隔离边界(对应现有 Persona 设计)

| 类别 | user-global | session-private | device-private |
|---|---|---|---|
| MASTER 人格 + 偏好 | ✓ | | |
| WORK / LIFE 记忆 | ✓(syncEnabled) | | |
| Session 元数据 + 消息全文 | | ✓(per session) | |
| PRIVATE 全部(情感/私密) | | | ✓(永不上云,见 `PersonaEngine.kt:98-102`) |
| 设备 X25519 keypair | | | ✓(`SyncKeyPairStore`) |
| 各 PRIVATE persona X25519 keypair | | | ✓(`PersonaKeyStore.kt:33`) |

### 7.2 设计原则

- **MASTER/WORK/LIFE 的人格** → 可以跨设备同步(envelope 已加密)
- **PRIVATE 人格的情感记忆** → **设备本地,永不上云**(这是 Muse 的"零知识"承诺的一部分)
- **信任度、亲密称呼** → **建议放进 PRIVATE**(这是用户对 AI 的私密情感,不该让云端可见)

**含义**: 跨设备情感同步**只在 PRIVATE 之外的人格层面**有意义。用户在 Muse 主对话里积累的信任感,**不应该**默认同步到其他设备——这恰恰是 Muse 用户信任模型的基石。

---

## 8. 跟 Handoff Tax 论文的关系

**没有直接关系**。Handoff Tax 论文(`arxiv:2608.24358`)管的是**单次会话内模型间接力**,本文档管的是**多次会话间连续性**。

但有个**间接联系**:

如果 Muse 跨会话同步了情感记忆,那么从 A 设备同步过来的 emotion/trust 数据,可能被 Muse 用来决定**下一次会话**是否要 escalate 到云端("用户信任度低,要不要多走本地?")。这就把 Handoff Tax 论文的"何时升级"和 Muse 的情感模型打通了。

但这是**远期**的耦合,**不应该**现在设计进去。

参见: [[handoff-tax-paper-insight]] (在 `flash/` 目录)

---

## 9. 学术参考(2024-2026 关键论文方向)

如需在 spec/文档中论证这个设计,可引用:

1. **MemoryBank** (Zhong et al. 2024) - 长期记忆 + 情感衰减模型
2. **LoCoMo** (Maharana et al. 2024) - 长对话记忆 benchmark
3. **MSC** (Multi-Session Chat, Facebook AI 2024) - 多会话连续性评测
4. **Affective Memory in LLMs** (2025-2026 系列) - LLM 情感记忆综述

---

## 10. 待办与决策

### 10.1 待办

- [ ] Step 1: 修 SyncWorker 落库断点 (P0, 1-2 周)
- [ ] Step 2: 加 SessionEntity.summary + inheritsFromSessionId + Room Migration (P1, 2-3 周)
- [ ] Step 3: 情感/信任/称呼 first-class 命名空间 (`persona:MASTER:rel.*`) (P1, 2-3 周)
- [ ] Step 4: MessageEntity.memoryKeys 读侧消费 (P2, 1 周)
- [ ] Step 5: InferenceRouter 会话结束触发摘要 (P2, 1 周)
- [ ] Step 6: 评估 PersonaEngine 是否允许状态累积 (P3, 设计决策, 待数据驱动)

### 10.2 决策状态

| 决策点 | 当前状态 | 决策日期 |
|---|---|---|
| 解法 A vs 解法 B (PersonaEngine 哲学) | **倾向 A**(把情感放在 MemoryItem) | 2026-09-10 |
| 情感字段是否进 PRIVATE | **是**(信任度/称呼/未解决情绪) | 2026-09-10 |
| 跨会话摘要的触发模型 | **待评估**(本地 Qwen3.8 vs MuseCloud) | 待 |
| 情感数据是否允许跨设备同步 | **分字段**(trust/addressing 同步,unresolved 本地) | 2026-09-10 |

### 10.3 元决策

**够不够完善**: **架构层够了,应用层不够**。

信封信封、Persona 引擎、Sync 仲裁器、双时态记忆 schema —— 这些都完整。缺的是**应用层的"数据流"和"schema 字段"**。

按 §5 路径修复,**6 个断点全部可解,无架构级别决策**,总工作量 8-12 周。

---

## 11. 修订历史

| 日期 | 修订 | 作者 |
|---|---|---|
| 2026-09-10 | 初版,基于对话评估 + 代码扫描 | Muse 团队 |

---

*本文档为 `draft` 状态,所有修复路径待 Muse 团队评审 + 排期后启动。修复时按 §5 顺序,每步单独 PR,逐步验证。*
