# Muse PR-A:HongyuanHybridProvider / HongyuanMemoryBackend / HongyuanDualModelClient(Kotlin interface + mock)

> **本 PR 是 Muse ↔ 鸿元 v45.3+ C-ABI 协同路径的第一步(Muse 侧)。**
>
> 配套:鸿元 PR-B(待提交)需要暴露 5 个 C-ABI 函数 + MemoryEntry JSON Schema。
>
> 详细合同见 `Hongyuan-CABI-gaps.md` v1.1。

---

## PR 标题

```
[PR-A] Muse 侧鸿元 C-ABI 接口契约: 3 个 Kotlin interface + 内存 mock + 31 单测
```

## PR 描述

```
背景:
  Muse (灵犀) 走完整闭环必需 5 个鸿元 C-ABI 函数,但鸿元 sdkshared 当前只有
  Go-side 内部 API(GAP-1)+ KV 级记忆(GAP-2/3/4)+ echo AgentRun(GAP-6)。
  Muse 这边按"目标态"先实现接口契约,等鸿元 v45.3+ 暴露 C-ABI 后直接 swap 实现
  (MockEchoHybridProvider / InMemoryMockMemoryBackend / RuleBasedMockDualModelClient
   → JNI 绑定真 HongyuanSDK_xxx)。

本 PR 内容(纯 Kotlin,不依赖鸿元 AAR):
  1. 3 个 Kotlin interface + 完整 data class 体系
     - com.muse.protocol.hongyuan.HongyuanHybridProvider + HybridRequest
     - com.muse.protocol.hongyuan.HongyuanMemoryBackend + MemoryEntry (25 字段) + 4 个 result 类
     - com.muse.protocol.hongyuan.HongyuanDualModelClient + DualModelQuery/Decision + Strategy + ComplexityLevel
  2. 3 个内存 mock 实现(用于 PR sample impl + 端到端 UI 测试)
     - MockEchoHybridProvider(简单 echo)
     - InMemoryMockMemoryBackend(ConcurrentHashMap 版,完整 CRUD + topK + stats)
     - RuleBasedMockDualModelClient(移植 Muse InferenceRouter 4 条规则 + privacyEstimator 委托)
  3. 31 个 JVM 单测,全过
     - HongyuanInterfaceContractTest: 18 用例(契约层)
     - InMemoryMockBackendsTest: 13 用例(mock 实现层)
  4. 5 处 workaround 注释固化(// GAP-N)
     - GAP-3: FastPathBackend + MuseCacheProvider
     - GAP-5: InferenceRouter.decide() 4 条硬编码规则
     - GAP-6: OrchestrationPathBackend Phase C mock
     - GAP-7: MemoryItemEntity 9 字段对齐鸿元 25 字段

文件清单(实际存在,均经编译验证):
  新增:
    Muse/android/core/protocol/src/main/kotlin/com/muse/protocol/hongyuan/
      ├── HongyuanHybridProvider.kt         (已存在,本 PR 补契约注释)
      ├── HongyuanMemoryBackend.kt          (新增,~250 行)
      ├── HongyuanDualModelClient.kt        (新增,~150 行)
      └── mock/InMemoryMockBackends.kt      (新增,~200 行)

    Muse/android/core/protocol/src/test/kotlin/com/muse/protocol/hongyuan/
      ├── HongyuanInterfaceContractTest.kt  (新增,18 用例)
      └── mock/InMemoryMockBackendsTest.kt  (新增,13 用例)

  改动:
    Muse/android/core/inference/src/main/java/com/muse/inference/
      ├── FastPathBackend.kt                 (GAP-3 注释)
      ├── InferenceRouter.kt                 (GAP-5 注释)
      └── OrchestrationPathBackend.kt        (GAP-6 注释)
    Muse/android/core/cache/src/main/java/com/muse/cache/
      └── MuseCacheProvider.kt              (GAP-3 注释)
    Muse/android/core/memory/src/main/java/com/muse/memory/db/entity/
      └── MemoryItemEntity.kt               (GAP-7 注释)

  文档:
    Muse/docs/Hongyuan-CABI-gaps.md          (v1.0 → v1.1)
    Muse/docs/Muse-CABI-progress.md          (新建)
    Muse/docs/muse-PR-A-hongyuan-cabi.md     (本文件)

依赖鸿元 PR-B 提供(本 PR 不阻塞):
  - HongyuanSDK_RegisterHybridDispatcher(handle, cache, local, remote)
  - HongyuanSDK_MemoryStoreEntry(handle, entry_id, namespace, content,
                                 embedding, embedding_dim, importance,
                                 decay, provenance_json, valid_time_ms)
  - HongyuanSDK_MemoryRetrieveByQuery(handle, query_text, namespace_filter,
                                     top_k, min_score, use_vector_search)
  - HongyuanSDK_DualModelDecide(handle, query_text, persona_json,
                                cloud_enabled, is_offline,
                                requires_memory, requires_tools)
  - MemoryEntry JSON Schema(docs/Hongyuan-CABI-gaps.md §缺口 7)

Muse 端后续工作(T2-T4,等鸿元 PR-B 草稿冻结):
  - T2:把 3 个 mock 实现替换为 JNI 绑定(签名 1:1 对应 mock 的 suspend 方法)
  - T3:替换现有 workaround(FastPathBackend 等 5 处)为真 HongyuanSDK_xxx 调用
  - T4:Muse 0.x.y release,删 Room 写入 / InferenceRouter 规则 / echo mock

兼容性:
  - 本 PR 不修改鸿元 SDK 任何代码
  - Muse APK 可继续构建,不依赖鸿元 v45.3+
  - 31 单测在 :core:protocol 模块跑,纯 JVM,不需 Android emulator

验证(已跑):
  ./gradlew :core:protocol:compileKotlin    BUILD SUCCESSFUL
  ./gradlew :core:protocol:test             BUILD SUCCESSFUL
  HongyuanInterfaceContractTest    tests="18" failures="0"
  InMemoryMockBackendsTest         tests="13" failures="0"
  累计:31 用例,0 失败,0 错误,耗时 ~70 秒

相关:
  - docs/Hongyuan-CABI-gaps.md(给鸿元的合同)
  - docs/Muse-CABI-progress.md(sprint board + 决策日志)
```

---

## 时序约定(给鸿元团队的"什么时候该干什么")

```
T0  ── Muse 提 PR-A(本 PR,纯 Kotlin + mock)
        ✅ 已就绪,等 Muse 项目代码 push 后提 PR

T1  ── 鸿元提 PR-B(C-ABI 签名 + JSON Schema 草稿)
        需提供:mobile.go / hybrid.go 的 5 个 export 签名

T3  ── 鸿元合 PR-B(C-ABI 实装 + 单测)

T4  ── Muse 提 PR-A 后续:
        mock → JNI 调用;workaround → 真 HongyuanSDK_xxx

T5  ── 鸿元 v45.3.0 release

T6  ── Muse 0.x.y release:删 Room 写入 / 规则 / echo mock
```

---

## 鸿元 PR-B 期望产出

鸿元 PR-B 提的 5 个 C-ABI 函数签名,**强烈建议**与 Muse 这边的 mock 接口一一对应(便于 T4 一行 swap):

| 鸿元 C-ABI(待 PR-B) | Muse 端 mock 方法(本 PR 已实现) |
|---|---|
| `HongyuanSDK_RegisterHybridDispatcher(handle, cache, local, remote)` | `HongyuanHybridProvider.complete(HybridRequest)` |
| `HongyuanSDK_MemoryStoreEntry(handle, entry_id, namespace, content, embedding, embedding_dim, importance, decay, provenance_json, valid_time_ms)` | `HongyuanMemoryBackend.storeEntry(MemoryEntry)` |
| `HongyuanSDK_MemoryRetrieveByQuery(handle, query_text, namespace_filter, top_k, min_score, use_vector_search)` | `HongyuanMemoryBackend.retrieveByQuery(MemoryQuery)` |
| `HongyuanSDK_DualModelDecide(handle, query_text, persona_json, cloud_enabled, is_offline, requires_memory, requires_tools)` | `HongyuanDualModelClient.decide(DualModelQuery)` |
| MemoryEntry schema(JSON Schema draft-7) | `MemoryEntry` Kotlin data class(25 字段) |

如果鸿元签名与 Muse 端 mock 不一致,Muse 这边需要小幅调整 mock 签名,**不影响 31 单测**(契约测的是行为,不是具体签名)。

---

## 关键 Pitfall 提醒(给鸿元团队的"踩坑预警")

1. **char\* 返回值用 Pointer 不用 String**(JNA 直接拿,否则丢 cstring 内存契约)
   - 已有 JNA 模式在 `HongyuanSDK.kt:138 readCString`
2. **embedding 用 ByteArray 还是 FloatArray**:Muse 端用 `ByteArray`(与 `MemoryItemEntity.embedding: ByteArray?` 一致),鸿元内部按 `embedding_dim * 4` 解析
3. **namespace 校验时机**:Muse 端在 `MemoryEntry.init` 提前 reject;鸿元可在 `storeEntry` 入口或持久化前再校验(double-safety)
4. **decision 延迟预算 < 10ms**(纯规则,不能调 LLM)— 见 `Hongyuan-CABI-gaps.md` §缺口 5 验收标准
5. **反投毒检查自动跑,被污染条目 score=0 但仍返回**(便于审计)— 见 §缺口 3 验收标准

---

## 后续工作(本 PR 不做)

- T2:JNI 桩 `jni_bridge.cpp`(等鸿元 PR-B 草稿)
- T2:把 mock 替换为 JNI 绑定
- T3:删 5 处 workaround(Muse 主线精简)
- T4:删 Room 写入(走鸿元 core/memory)
- 鸿元 v45.3+ 后:删 `InferenceRouter` 4 条规则

---

**维护**:本 PR 描述随 Muse 端接口演进更新。任何 Muse 侧的"鸿元已经能做但 C-ABI 没暴露"的能力,补到 `Hongyuan-CABI-gaps.md` P0 列表。