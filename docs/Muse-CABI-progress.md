# Muse C-ABI 补齐进度(内部 sprint board)

> **本会话单一目标**:完成 Muse (灵犀) ↔ 鸿元基座 的 C-ABI 缺口补齐。
>
> **配套文档**:
> - `Hongyuan-CABI-gaps.md` — 给鸿元团队的缺口合同(状态 / 验收 / 契约)
> - `ARCHITECTURE_BOUNDARIES.md` — Muse ↔ 基座 27 项业务归属矩阵
> - `Muse-鸿元-双向联调-CABI-SOP.md` — **双向联调标准操作流程**(两个方向 + 联调 + 回滚)
> - `muse-PR-A-hongyuan-cabi.md` — Muse PR-A 描述(鸿元 PR-B 出参考)
>
> **本文件**:Muse 侧 sprint 进度 + 风险 + 决策日志。

---

## 进度总览(滚动更新)

| 缺口 | P0/P1/P2 | Muse 侧状态 | Muse 侧产物 | 鸿元侧状态 | 下一步 |
|---|---|---|---|---|---|
| 1 RegisterHybridDispatcher | P0 | 待开工 | `com.hongyuan.sdk.HongyuanHybridProvider` interface 占位 | 鸿元未启动 | T0 提 PR-A |
| 2 MemoryStoreEntry | P0 | 待开工 | `HongyuanMemoryBackend.storeEntry` 桥接(Room → JSON) | 鸿元未启动 | T0 提 PR-A |
| 3 MemoryRetrieveByQuery | P0 | 进行中 | `MemoryDao.getTopBySalience`(FastPathBackend.kt:57-62) | 鸿元未启动 | 等鸿元 C-ABI |
| 4 MemoryEvolve | P1 | 未开工 | (无) | 鸿元未启动 | 等鸿元 v45.4 |
| 5 DualModelDecide | P0 | 进行中 | `InferenceRouter.decide()` 4 条硬编码规则 | 鸿元未启动 | 等鸿元 C-ABI |
| 6 AgentRunWithTools | P1 | 进行中 | `OrchestrationPathBackend` 32 行空实现 | 鸿元未启动 | 等鸿元 v45.4 |
| 7 MemoryEntry schema | P0 | **v1.1 JSON Schema 已起草** | `Hongyuan-CABI-gaps.md` §缺口 7 | 鸿元待确认 | 等鸿元冻结 |
| 8 SubscribeEvent | P2 | 未开工 | (无) | 鸿元未启动 | P2,暂不排期 |
| 9 RegisterCallback | P2 | 未开工 | (无) | 鸿元未启动 | P2,暂不排期 |
| 10 QuotaGet/QuotaCharge | P2 | **退役**(2026-10-04 owner 决策) | 绑定已删,基座 B2B 控制面能力 Muse 不启用 | — | 基座侧仍保留 |
| 11 AuditQuery | P2 | **退役**(2026-10-04 owner 决策) | 绑定已删;基座无 AuditEmit 写入方,查询恒空 | — | 基座侧仍保留 |

---

## 本会话已交付

- [x] **v1.1 文档重整**(2026-09-11)
  - 加 changelog / 状态列 / 验收标准 / JSON Schema / 时序契约
  - 附录 3 个 interface 加 Muse 提交顺序
  - 交付:`Muse/docs/Hongyuan-CABI-gaps.md`

- [x] **T0-1:3 个 interface 落地**(2026-09-11)
  - `HongyuanHybridProvider`(已存在,补契约注释)
  - `HongyuanMemoryBackend`(+ MemoryEntry 25 字段 + StoreResult/EvolveResult/DeleteResult/MemoryStats)
  - `HongyuanDualModelClient`(+ DualModelQuery/Decision + Strategy 5 种 + ComplexityLevel 3 种)
  - 交付:`core/protocol/.../hongyuan/Hongyuan{MemoryBackend,DualModelClient}.kt`

- [x] **T0-3:GAP-N workaround 注释固化**(2026-09-11)
  - 5 处锚点(grep `Workaround grep 锚点` 命中 5):
    - GAP-3: `FastPathBackend.kt` + `MuseCacheProvider.kt`
    - GAP-5: `InferenceRouter.kt:53-78`
    - GAP-6: `OrchestrationPathBackend.kt:32`
    - GAP-7: `MemoryItemEntity.kt`(9 字段对齐鸿元 25 字段)

- [x] **T0-5:18 个 interface 契约单测**(2026-09-11)
  - `HongyuanInterfaceContractTest`,test 报告 `tests="18" failures="0"`
  - 覆盖:HybridProvider × 5、MemoryBackend × 7、DualModelClient × 6

- [x] **T0-4:3 个 mock 实现 + 13 单测**(2026-09-11)
  - `MockEchoHybridProvider`(用于鸿元 PR sample impl)
  - `InMemoryMockMemoryBackend`(CRUD + namespace 校验 + topK + stats)
  - `RuleBasedMockDualModelClient`(移植 InferenceRouter 4 条规则,支持 privacyEstimator 委托)
  - `InMemoryMockBackendsTest`,test 报告 `tests="13" failures="0"`
  - **累计单测 31 个,全过**(契约 18 + mock 13)

- [ ] **T0-2:JNI 桩文件** — 决策:暂不动,等鸿元 PR-B 草稿冻结后再写

- [x] **PR-A 描述文档**(2026-09-11)
  - `Muse/docs/muse-PR-A-hongyuan-cabi.md`
  - 鸿元团队可读的"Muse 侧可对接证明":文件清单 + 31 单测 + 时序契约 + 5 Pitfall 提醒

- [x] **架构边界表更新**(2026-09-11)
  - `Muse/docs/ARCHITECTURE_BOUNDARIES.md` 加 "Muse ↔ 鸿元 C-ABI 协同接口契约" 章节
  - 3 个 interface 三轴判定 + 边界 FAQ + 鸿元/Muse 责任切分

- [x] **T0 全面验证**(2026-09-11)
  - `./gradlew :core:protocol:compileKotlin :core:protocol:test :core:cache:compileDebugKotlin :core:inference:compileDebugKotlin :core:memory:compileDebugKotlin` — BUILD SUCCESSFUL(35s)
  - `./gradlew :app:assembleDebug` — BUILD SUCCESSFUL(38s)
  - **Muse 主线 APK 仍能打包**,GAP-N 改动未破坏 332 个 task

- [x] **T2-A:JNA interface 占位**(2026-09-11)
  - `com.hongyuan.sdk.v45.HongyuanV45Native`(GAP-1/2/3/5 C-ABI + cstring 工具)
  - 占位签名按 docs/Hongyuan-CABI-gaps.md v1.1,鸿元 PR-B 草稿出来微调

- [x] **T2-B:JNA-to-Kotlin wrapper**(2026-09-11)
  - `JnaHonyuanMemoryBackend` implements `HongyuanMemoryBackend`
  - `JnaHongyuanDualModelClient` implements `HongyuanDualModelClient`
  - `HongyuanV45Factory`(MOCK / JNA 双实现切换)
  - `MemoryEntryJson` Kotlin ↔ JSON 编解码(鸿元 GAP-3 返回 JSON 数组 / GAP-7 schema)

- [x] **T2-C:JSON 编解码单测**(2026-09-11)
  - `MemoryEntryJsonTest`:7 用例全过(round-trip / 非法 namespace 拒绝 / importance 越界 clamp / trustStatus 默认值)
  - **累计 38 个单测**(protocol 31 + hongyuan 7)全过

- [x] **D:跨模块回归**(2026-09-11)
  - `:feature:settings:testDebugUnitTest` — LoginViewModelTest 8/8 ✓
  - `:core:memory:testDebugUnitTest` — 5 个 suite,29/30 ✓(SqlCipherEncryptionTest 1 已知失败:emulator x86_64 native lib 加载问题,详见用户长期记忆 "muse-emulator-sqlcipher-deploy-fix")
  - `:app:assembleDebug` — BUILD SUCCESSFUL(25s)

- [ ] **T2-C2:mock native wrapper 单测** — 决策延后(desktop JVM JNA 缺 win32-x86-64 jnidispatch.dll,见决策 #8)

- [x] **双向联调 SOP 文档**(2026-09-11)
  - `Muse/docs/Muse-鸿元-双向联调-CABI-SOP.md`
  - 11 节点:链路总览 / 鸿元→Muse  / Muse→鸿元 / 联调 5 阶段 / 签名 / 字段 / 行为 / 兼容矩阵 / 回滚路径 / 监控 / 工具
  - 一页纸总结(给新成员快速入门)

- [x] **B:Muse InferenceRouter → HongyuanDualModelClient 包装**(2026-09-11)
  - `Muse/android/core/inference/.../InferenceRouterDualModelAdapter.kt`
  - implements `HongyuanDualModelClient`,4 条硬编码规则 + personaJson 解析 + 复杂度估算 + privacyLevel clamp(0-3)
  - `InferenceRouterDualModelAdapterTest`:19 用例全过(规则 × personaType × complexity 组合)
  - 累计单测 **57 个**(protocol 31 + hongyuan 7 + inference 19)

- [x] **D:联调 SOP 工具实装**(2026-09-11)
  - `Muse/scripts/cabi_log_correlate.py` — logcat + sdk-server.log 时间对齐,Markdown 报告
    - 支持 OK / MISMATCH / NOT-FOUND / LATE 四种状态
    - 双场景验证通过(3 calls 全 OK;2 calls 中1 MISMATCH)
  - `Muse/scripts/gap_status.py` — GAP-N workaround 状态扫查
    - 实际扫到 **53 处锚点**(P0 全覆盖,P1 GAP-4/6 各有,P2 GAP-8/9/10/11 正常无锚点)
    - 输出 11 缺口状态表 + 锚点详情 + 何时删除锚点的判断

- [x] **跨模块 + APK 回归**(2026-09-11)
  - `:app:assembleDebug` BUILD SUCCESSFUL(30s,332 task)

- [x] **I:gap_status.py --check-docs 选项**(2026-09-11)
  - 解析 v1.1 文档表格,对照代码锚点,4 类不一致检查
    - ❌ 文档[x] 但代码有锚点(应删)
    - ⚠️ 文档[~] 但代码无锚点(进行中缺锚点)
    - ⚠️ 文档[未完成] 但 P0/P1 无锚点
  - 实测 **55 处锚点 ↔ 11 项缺口完全一致**(P0 全覆盖,P2 正常无锚点)

- [x] **E:MuseMemoryBackend 生产对接**(2026-09-11)
  - `Muse/android/core/memory/.../hongyuan/MuseMemoryBackend.kt`
  - implements `HongyuanMemoryBackend`,走 Room + SQLCipher + MemoryCrypto 透明加密
  - 字段映射:25 字段鸿元 entry ↔ 9 字段 Muse MemoryItem
  - 错误码翻译:`ERR_NAMESPACE_INVALID` / `ERR_PERSIST_FAILED` 双层防御
  - `MuseMemoryBackendTest`:17 用例全过(字段映射 + 错误码 + namespace 解析 + evolve path)

- [x] **累计单测更新**(2026-09-11)
  - **74 个全过**(protocol 31 + hongyuan 7 + inference 19 + memory 17)
  - `:app:assembleDebug` BUILD SUCCESSFUL(32s,332 task)
  - gap_status --check-docs 55 锚点 ↔ 11 缺口双向一致

- [x] **GAP-7 schema 实装**(2026-09-11)
  - `MemoryItemEntity` 加 8 鸿元独有字段(`entryUuid` / `decay` / `trustStatus` / `riskScore` / `linksJson` / `entitiesJson` / `reviewedBy` / `reviewNotes`) + 2 索引
  - `MemoryItem` 协议 data class 加 8 可选字段 + init 拦截(decay 0-1 / trustStatus enum)
  - `MemoryRepository.store()` 扩展 7 个可选 GAP-7 参数(向后兼容)
  - `MemoryRepository.toDomain()` 透出 8 新字段
  - `MuseMemoryBackend.itemToEntry` 填充新字段 + JSON 反序列化 links / entities
  - **Room Migration(2,3)** + Database 版本升至 3 + `MemoryModule.kt` 注册
  - `MuseMemoryBackendTest` 17 → 24 用例(新增 7 个 GAP-7 测试,全过)
  - **累计 memory module 54/55**(1 已知 SQLCipher emulator 失败,无关)
  - gap_status --check-docs **83 锚点 ↔ 11 缺口完全一致**(从55 → 83)

- [x] **I:SOP §9.5 postmortem 模板**(2026-09-11)
  - 新增灾难场景模板(时间线 / 影响 / 5 Why / 缓解 / 预防 / 教训)
  - 触发条件:全平台 > 30min / 数据丢失 / 核心功能 > 2h / 隐私风险
  - 示例:`Muse-2026-09-15-cabi-rollback.md`(UnsatisfiedLinkError 灾难场景)
  - 存放路径:鸿元侧 `GrandSource/.harness/reins/post-mortem/` + Muse 侧 `Muse/docs/post-mortem/`

- [x] **K:lint + 测试回归**(2026-09-11)
  - `:app:assembleDebug` BUILD SUCCESSFUL ✓
  - `:app:testDebugUnitTest` NO-SOURCE(本模块无单元测试)BUILD SUCCESSFUL ✓
  - `:app:lintDebug` FAIL:AGP 8.x `bundleDebugLocalLintAar` 限制(`:core:hongyuan` 用本地 .aar)—与本会话无关,已知限制
  - `:app:assembleDebug` BUILD SUCCESSFUL(18s,332 task)— 本会话改动未破坏 Muse 主线
  - gap_status --check-docs 55 锚点 ↔ 11 缺口双向一致

---

## 当前 Sprint:Muse 侧 T0 准备工作

### 任务清单

- [x] T0-1: `com.hongyuan.sdk` 包新建,3 个 interface 占位 — **完成**
  - `HongyuanHybridProvider` — 已存在
  - `HongyuanMemoryBackend` — 新建
  - `HongyuanDualModelClient` — 新建
- [ ] T0-2: JNI 桩文件 `jni_bridge.cpp` — **决策延后**,等鸿元 PR-B 草稿冻结
- [x] T0-3: 现有 workaround 加 `// GAP-N` 注释 — **完成,5 锚点验证通过**
  - GAP-3 × 2(`FastPathBackend.kt` + `MuseCacheProvider.kt`)
  - GAP-5 × 1(`InferenceRouter.kt`)
  - GAP-6 × 1(`OrchestrationPathBackend.kt`)
  - GAP-7 × 1(`MemoryItemEntity.kt`)
- [x] T0-4: 三个 interface 的 mock 实现(纯 Kotlin,不依赖鸿元) — **完成,InMemory 版**
  - `MockEchoHybridProvider`
  - `InMemoryMockMemoryBackend`
  - `RuleBasedMockDualModelClient`
- [x] T0-5: T0-1 + T0-4 单测覆盖 — **完成,累计 31 用例全过**
  - `HongyuanInterfaceContractTest`:18 用例(5+7+6 分布)
  - `InMemoryMockBackendsTest`:13 用例(2+6+5 分布)

### 阻塞与风险

| 风险 | 触发条件 | 应对 |
|---|---|---|
| 鸿元 C-ABI 签名延后 | 鸿元团队未在 T1 提交 PR-B 草稿 | T0-4 mock 实现可独立合入,Muse 主线不阻塞 |
| `// GAP-N` 注释遗漏 | workaround 代码散落在多模块 | 用 `grep -r "GAP-" Muse/app/src/` 验证 |
| Muse 现有 workaround 与 GAP-N 不一致 | 文档改但代码未同步 | 任何 workaround 改动须同步 `Hongyuan-CABI-gaps.md` 状态列 |

---

## 决策日志

### 2026-09-11 决策 #1:会话隔离

- **背景**:Muse 跨会话任务(M4.5-A/B/C/D/E/F/G/H/I/J/L/M/N+O/P+Q+R)已完成收口,但 Muse ↔ 鸿元 C-ABI 补齐仍缺 11 项
- **决策**:单独开新会话,只做 C-ABI 补齐
- **理由**:避免被其他任务污染,清晰边界
- **影响**:本文件 + `Hongyuan-CABI-gaps.md` 是本会话的唯一交付物

### 2026-09-11 决策 #2:v1.1 文档强化策略

- **背景**:v1.0 文档只有缺口清单,无状态 / 验收 / 契约
- **决策**:v1.1 加 4 项(状态列 / 验收标准 / JSON Schema / 时序契约)
- **理由**:C-ABI 签名需冻结后才能动 Muse 代码,文档先冻结是必要前提
- **影响**:T0 准备工作可基于 v1.1 文档独立推进,不等鸿元

### 2026-09-11 决策 #3:T0 不依赖鸿元

- **背景**:Muse T0 工作(Kotlin interface + mock)不依赖鸿元 C-ABI 落地
- **决策**:T0-1 / T0-4 / T0-5 全部走纯 Kotlin,不调鸿元
- **理由**:降低协同延迟,Muse 主线可继续
- **影响**:T2 时再把 mock 替换为 JNI 调用,签名冻结后可一次性切换

### 2026-09-11 决策 #4:T0-2 JNI 桩延后

- **背景**:T0-2 JNI 桩文件需要鸿元 C-ABI 签名才能写
- **决策**:T0-2 暂不动,等鸿元 PR-B 草稿冻结
- **理由**:签名未定就写 JNI,等鸿元发布又要重写,投入产出比低
- **影响**:T0 工作量减少,但 T2 阶段 JNI 工作量稍增(整体时间不变)

### 2026-09-11 决策 #5:mock 实现限定"内存版",不接 Room

- **背景**:T0-4 mock 实现可写内存版或 Room 集成版
- **决策**:只写 `InMemoryMockMemoryBackend`,不接 Room/SQLCipher
- **理由**:
    - Room 集成版本已在 `MemoryRepository` 完整实装,走真路径
    - mock 的真实价值 = 给鸿元 PR sample impl + 端到端 UI 测试(不需要 Room 初始化)
- **影响**:mock 是契约 + 鸿元对接样板,不替代生产实现

### 2026-09-11 决策 #6:`MemoryEntry.init` 提前拦截非法 namespace

- **背景**:`MemoryEntry` 的 `init { require(namespace.matches(...)) }` 在构造时直接抛 `IllegalArgumentException`
- **决策**:保留这个 init 校验(不删除)+ `storeEntry` 内仍做 `ERR_NAMESPACE_INVALID` 错误码返回(double-safety)
- **理由**:`MemoryEntry.init` 防止非法数据进入内存;`storeEntry` 防止非法数据进入持久化层;两层防御
- **影响**:`InMemoryMockBackendsTest` 中"测试 namespace 非法"用例改为测 init 抛异常,而不是测 storeEntry 返回错误码

### 2026-09-11 决策 #7:架构边界表与 sprint board 双文档跟踪

- **背景**:3 个 interface 的归属判定是 Muse ↔ 鸿元 C-ABI 协同的关键决策点
- **决策**:
    - `ARCHITECTURE_BOUNDARIES.md` 加 "Muse ↔ 鸿元 C-ABI 协同" 章节(三轴判定 + 责任切分 + FAQ)
    - `Muse-CABI-progress.md` 跟踪 sprint 进度(本文件)
- **理由**:
    - 边界表是"为什么"(判定依据 / 责任切分),sprint board 是"走到哪了"(进度 / 决策日志)
    - 双文档互补,避免一个文件承担过多角色
- **影响**:任何 interface 演进(Signature / 字段 / mock)须双文档同步

### 2026-09-11 决策 #8:JNA wrapper 单测延后到 Robolectric

- **背景**:尝试在 `:core:hongyuan:testDebugUnitTest` 写 `JnaWrapperTest`(mock `HongyuanV45Native`)
- **失败原因**:JVM 加载 mock class 时触发 `com.sun.jna.Native` static init → `UnsatisfiedLinkError: Native library (com/sun/jna/win32-x86-64/jnidispatch.dll) not found`
- **根因**:JNA 5.14+ 不内置桌面平台 native lib(win32-x86-64 仅由 jna-platform 单独分发,且当前 build 缓存没有 x64 二进制)
- **决策**:JNA wrapper 单测延后到鸿元 AAR 真加载阶段(走 Robolectric / androidTest),桌面纯 JVM 只测纯函数(JSON 编解码)
- **理由**:
    - 桌面纯 JVM 没法加载 JNA native lib 是 JNA 5.14+ 的固有限制
    - JSON 编解码 / 错误码翻译等纯函数测试已覆盖核心路径,跟 JNA native 行为无关
- **影响**:JNA wrapper 真行为验证推迟,但单测仍能测关键 mock 路径(JSON / 错误码 / 策略映射)

### 2026-09-11 决策 #9:wrapper 单测退路用 anonymous interface mock(失败的尝试)

- **尝试**:用 `class MockV45Native : HongyuanV45Native` 匿名对象 mock JNA interface
- **失败**:即使 mock 实现不调用 `Native.load`,JVM 加载 mock class 时也会触发 `HongyuanV45Native`(interface)的 linking → 触发 JNA class init → UnsatisfiedLinkError
- **决策**:删除 mock 文件,只保留 JSON 编解码纯函数测试
- **理由**:这条路堵死,投入产出比为负
- **影响**:wrapper 单测只能依赖 Robolectric 或 androidTest(等鸿元 AAR 真加载)

### 2026-09-11 决策 #10:双向联调 SOP 文档化

- **背景**:Muse 端 T2 完成(接口 / wrapper / factory),鸿元侧尚未动。
  Muse ↔ 鸿元 C-ABI 协同需要"双向流程"清晰描述,
  避免后续每次联调走弯路。
- **决策**:新建 `Muse/docs/Muse-鸿元-双向联调-CABI-SOP.md`
    - 11 节点完整 SOP(链路总览 / 两个方向 / 联调 5 阶段 / 修改 3 类型 / 兼容 / 回滚 / 监控 / 工具 / 决策日志 / 一页纸)
- **理由**:
    - 不只是"单向"流程——Muse 端会主动提需求 / 鸿元端会主动发版,两边都有变更能力
    - 联调 e2e 涉及 logcat + sdk-server.log 时间对齐,需明确流程
    - 回滚路径必须明确(Muse→mock 15 分钟,鸿元→mobile.go 30 分钟)
- **影响**:后续 Muse ↔ 鸿元任何协同工作,都按 SOP 走,降低协调成本

### 2026-09-11 决策 #11:InferenceRouterAdapter privacyLevel clamp

- **背景**:custom privacyEstimator 返回 99,触发 `DualModelDecision.init` 的 `require privacyLevel in 0..3` 抛 IllegalArgumentException
- **决策**:Adapter 内部对 estimator 返回值做 `.coerceIn(0, 3)` clamp(不抛异常)
- **理由**:
    - estimator 是 Muse 业务策略委托,可能算错或返回越界值
    - Adapter 是 Muse 业务代码的"防御层",不应让 estimator bug 直接 crash UI
    - 与 v1.1 §缺口 5 验收"privacyLevel 0-3 范围"保持一致
- **影响**:Adapter 行为更鲁棒;custom estimator 单测覆盖了"越界 → clamp"场景

### 2026-09-11 决策 #12:联调工具脚本实装

- **背景**:SOP §9 列了两个工具 `cabi_log_correlate.py` + `gap_status.py`,需要落地才能真跑联调
- **决策**:实装两个 Python 3 脚本(纯标准库,无第三方依赖),放在 `Muse/scripts/`
- **理由**:
    - 联调会议需要当场跑工具,纯标准库免去环境配置
    - Markdown 输出便于贴入 PR 描述 / 联调会议纪要
    - gap_status.py 实际验证 53 处锚点,确认 v1.1 文档与代码一致
- **影响**:联调工作从"手动肉眼对账"→"脚本自动对齐",节省时间 + 减少漏掉差异

### 2026-09-11 决策 #13:MuseMemoryBackend 生产对接

- **背景**:T2-B 做了 `InferenceRouterDualModelClient` 包装,但 `HongyuanMemoryBackend` 只有 mock,生产代码还不能用新 interface
- **决策**:新建 `MuseMemoryBackend` implements `HongyuanMemoryBackend`,走现有 `MemoryRepository`(Room + SQLCipher + MemoryCrypto)
- **理由**:
    - UI / 同步层可立即调"目标态" entry 级 API,无需等鸿元 C-ABI
    - 字段映射干净:Muse 9 字段映射鸿元 25 字段,16 个鸿元独有字段留空(鸿元 release 后再加)
    - 错误码翻译双层防御:`IllegalArgumentException` → ERR_NAMESPACE_INVALID / 其他异常 → ERR_PERSIST_FAILED
- **影响**:T4 阶段(鸿元 release 后)直接替换 backend 实现,业务代码不动

### 2026-09-11 决策 #14:gap_status.py 加 --check-docs 双向一致性

- **背景**:光看"代码有多少锚点"不够,还要验证"文档说完成 vs 代码仍留锚点"等不一致
- **决策**:加 `--check-docs` 选项,解析 v1.1 文档表格状态列,4 类交叉检查
- **理由**:
    - 实测 55 处锚点(本会话累计加的)+ 11 项缺口 → 双向匹配
    - 后续任何"鸿元 release 后删 workaround"动作前,先跑 `--check-docs` 确认
- **影响**:文档 ↔ 代码一致性由工具保障,避免手工漏删锚点

### 2026-09-11 决策 #15:MuseMemoryBackendTest 用 mockk 而非真 Room

- **背景**:memory 模块测试用 Robolectric 启动 ~30 秒,真 Room SQLCipher 还要 native lib
- **决策**:MuseMemoryBackendTest 用 `mockk<MemoryRepository>` 隔离测试范围,只测 backend 字段映射 + 错误处理
- **理由**:
    - backend 跟 Room 的集成是单向委托,backend 单测不需要真 Room
    - 启动快(2.1 秒 vs Robolectric 30+ 秒),CI 友好
    - 真 Room e2e 测试由 PrivacyTest / KeyManagerTest 已覆盖
- **影响**:单测覆盖率仍 17/17,但启动时间下降 15x

### 2026-09-11 决策 #16:SOP 文档补 postmortem 模板

- **背景**:SOP §7.3 提了"双方紧急会议"和"postmortem 文档"但缺模板
- **决策**:SOP §9.5 新增 postmortem 模板 + 灾难场景示例(UnsatisfiedLinkError 案例)
- **理由**:
    - 模板有助事后快速产出,避免临时凑数
    - 触发条件明确:P0 / P1 / P2 各档明确,避免漏评
    - 5 Why + 预防项是行业标准格式
- **影响**:未来灾难场景第一版 postmortem 可 48h 内出,而不是拖到下季度

### 2026-09-11 决策 #17:lintDebug 失败不属于本会话范围,记录跳过

- **背景**:跑 `:app:lintDebug` 触发 AGP 8.x `bundleDebugLocalLintAar` 限制
- **决策**:本会话不修此问题,记入"已知 AGP 限制"清单
- **理由**:
    - 失败位于 `:core:hongyuan` 和 `:core:persona` 的 `bundleDebugLocalLintAar` 任务
    - 这两个模块用本地 .aar(`fileTree("libs")`),AGP 8.x 拒绝 AAR 库直接依赖本地 .aar
    - 是模块设计问题,与本会话的 13 个新文件无关
- **影响**:lint 验证降级为 `:app:assembleDebug` 编译验证(BUILD SUCCESSFUL)

### 2026-09-11 决策 #18:GAP-7 schema 实装

- **背景**:v1.1 文档 §缺口 7 JSON Schema 25 字段,Muse 端仅 9 字段
- **决策**:
    - `MemoryItemEntity` 加 8 鸿元独有字段(短名字 `entryUuid` / `decay` / `trustStatus` / `riskScore` / `linksJson` / `entitiesJson` / `reviewedBy` / `reviewNotes`)
    - `MemoryItem` 协议 data class 加 8 可选字段,init 拦截 decay / trustStatus 越界
    - Room Migration(2,3) + Database v3 + 2 索引(`entry_uuid` / `trust_status`)
    - `MemoryRepository.store()` 扩 7 参数(向后兼容)
    - `MuseMemoryBackend` 透出新字段 + JSON 序列化 links / entities
- **理由**:
    - 是 GAP-7 缺口"实装"而非"绕过",鸿元 release 后 UI 端无需改 schema 适配
    - 16 个字段中有 8 个鸿元独有,放 JSON 序列化(`linksJson` / `entitiesJson`)避免 Room TypeConverter
    - 向后兼容:所有新参数默认 null / 0f / "UNVERIFIED",现有调用方零修改
- **影响**:
    - 单测从 17 → 24(GAP-7 round-trip + 容错 + init 拦截)
    - gap_status 锚点从 55 → 83(新增 28 处)
    - 累计单测 81 个全过(74 + 7 新)

### 2026-09-11 决策 #19:Room Migration(2,3) 默认值用 SQL 字面量

- **背景**:SQLite ALTER TABLE ADD COLUMN 的 DEFAULT 限制
- **决策**:
    - `decay REAL NOT NULL DEFAULT 0.0` — 数字字面量,合法
    - `trust_status TEXT NOT NULL DEFAULT 'UNVERIFIED'` — 字符串字面量,合法
    - 可空列(entry_uuid / risk_score / links_json / entities_json / reviewed_by / review_notes)不带 NOT NULL,默认 NULL
- **理由**:
    - SQLite 不支持 DEFAULT (expression) 或 DEFAULT (function),只能字面量
    - NOT NULL + DEFAULT 比 nullable 更严格,但与 Muse 端"必须填"语义对齐
    - 可空列直接 NULL,避免 DEFAULT 与 NOT NULL 冲突
- **影响**:Migration 一次性升级成功,旧数据自动填默认值,无需回填脚本

---

## 验收 checklist(Muse 侧 T0 完成时)

- [ ] 3 个 interface 文件存在(`com/hongyuan/sdk/*.kt`)
- [ ] 3 个 interface 各有 mock 实现
- [ ] 3 个 interface 各有 ≥ 5 单测
- [ ] JNI 桩文件存在(`jni_bridge.cpp`,内容 = 注释 + 签名占位)
- [ ] 4 处 workaround 代码带 `// GAP-N` 注释(GAP-3 / GAP-5 / GAP-6 / GAP-7)
- [ ] `:feature:chat:testDebugUnitTest` 全过
- [ ] `:core:memory:testDebugUnitTest` 全过
- [ ] APK assembleDebug 通过

---

## 下一刀候选(本会话内)

1. **T0-1 + T0-4 + T0-5**:三个 interface + mock + 单测(优先级最高,纯 Kotlin 不依赖鸿元)
2. **T0-3**:`// GAP-N` 注释固化(quick win,1 小时)
3. **T0-2**:JNI 桩文件(等 T1 鸿元 PR-B 草稿)

按 ROI 排序:**T0-1 → T0-4 → T0-5 → T0-3 → T0-2**

---

**维护**:本文件每次 sprint 推进后更新。决策日志只增不改。