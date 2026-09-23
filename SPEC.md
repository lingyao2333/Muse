# 灵犀 (Muse) 技术规格 / SPEC

> **版本**: v0.1-draft(2026-08-26 起草)
> **状态**: 待 owner 签字后冻结为 v1.0
> **上游文档**: [README.md](README.md)(产品愿景)· [AGENTS.md](AGENTS.md)(协作规约)· `../GrandSource/`(鸿元基座)

---

## 0. 已拍板决策记录(2026-08-26 owner 确认)

| # | 决策 | 结论 |
|---|---|---|
| D1 | 云服务形态 | **功能型边缘云**,但范围收窄为四类边缘业务:**登录注册校验 / 部分数据加密存储与同步 / token 签发与校验 / 模型使用计量**。人格核心数据不出设备,云端零知识(只见密文) |
| D2 | 安卓端 × 鸿元基座 | **先落鸿元 Android JNI 真实绑定**(基座侧前置任务),灵犀安卓从第一天跑在基座上 |
| D3 | 三端 UI 栈 | Jetpack Compose / SwiftUI / ArkUI(README 既定) |

---

## 1. 设计原则

```
P1 本地优先      默认全功能离线可用;网络是增强,不是依赖路径
P2 隐私默认      private 人格数据禁止明文落盘;加密默认开启,不可全局关闭
P3 云端零知识    云只存密文与派生凭证,任何明文内容(对话/记忆/人格)不入云
P4 平台原生      禁跨平台 UI 框架;三端只共享协议与数据模型(protocol 层)
P5 基座复用      Agent 编排/记忆引擎/沙箱走鸿元 C-ABI,不重复造轮子
```

## 2. 总体架构

```
┌─────────────────────────────────────────────────┐
│                 端侧(三端原生)                  │
│                                                 │
│  ┌───────────┐  ┌───────────┐  ┌─────────────┐ │
│  │ Persona   │  │ Memory    │  │ Inference   │ │
│  │ Engine    │  │ Engine    │  │ Router      │ │
│  │ (人格)    │  │ (记忆)    │  │ (推理路由)  │ │
│  └─────┬─────┘  └─────┬─────┘  └──────┬──────┘ │
│        └───────────────┼───────────────┘        │
│                        ▼                        │
│              ┌───────────────────┐              │
│              │  鸿元基座 (JNI/AAR)│  ← D2        │
│              │  AgentRun/Memory/ │              │
│              │  Sandbox/Security │              │
│              └───────────────────┘              │
│   Keystore 密钥层 · Room 加密库 · 本地模型运行时 │
└───────────────┬─────────────────────────────────┘
                │ 仅 TLS + 应用层端到端加密载荷
                ▼
┌─────────────────────────────────────────────────┐
│           云侧(muse-cloud,边缘业务)            │
│  ① Auth      注册/登录/Argon2id 校验/JWT 签发   │
│  ② Sync      密文 blob 存储 + 版本向量同步       │
│  ③ Token     access/refresh 轮换、设备绑定      │
│  ④ Metering  模型调用量计量/配额(匿名化标识)   │
│  ❌ 不接触: 对话明文、人格明文、记忆明文         │
└─────────────────────────────────────────────────┘
```

## 3. 安卓端技术栈(D3 + android/README 固化)

| 层 | 选型 | 说明 |
|---|---|---|
| 语言 | Kotlin(Java 互操作保留) | minSdk 29(API 29+)/ target 最新稳定 |
| UI | Jetpack Compose + Material 3 | 单 Activity + Navigation Compose |
| 架构 | MVVM + Repository | module 化:`app` / `core` / `feature` |
| DI | Hilt | — |
| 异步 | Coroutines + Flow | 基座回调统一包成 Flow |
| 持久化 | Room(SQLCipher 加密)+ DataStore(非敏感偏好) | 禁止明文 SharedPreferences 存隐私 |
| 密钥 | Android Keystore(硬件背书)+ Tink | 密钥层次见 §6 |
| 基座接入 | `com.hongyuan:sdk` AAR(JNI) | 见 §8,P0 前置 |
| 本地推理 | llama.cpp Android(`llama-android`)首选 | 备选 LiteRT;见 §10 与未决项 |

### 模块划分

```
android/
├── app/                    # 壳工程:导航/主题/组装
├── core/
│   ├── protocol/           # 协议与数据模型(三端同构,Kotlin 权威实现)
│   ├── hongyuan/           # 鸿元 AAR 封装:回调→Flow、错误映射、生命周期
│   ├── crypto/             # Keystore+Tink 密钥层次、字段级加解密
│   ├── persona/            # 人格引擎(协议实现)
│   ├── memory/             # 记忆引擎(经鸿元 MemoryStore/Retrieve)
│   ├── inference/          # 推理路由(本地 llama.cpp ↔ 鸿元 AgentRun)
│   └── sync/               # 同步客户端(密文上传下载、版本向量)
└── feature/
    ├── chat/  ├── persona/  ├── settings/
```

## 4. 数据模型(core/protocol 权威定义,三端同构)

```kotlin
// 全部带 schema_version;时间一律 UTC epoch-millis
data class Persona(
    val id: UUID,                 // 稳定 ID
    val kind: PersonaKind,        // MASTER / WORK / LIFE / PRIVATE
    val traits: EncryptedBlob,    // 特征向量+权重,字段级加密
    val updatedAt: Long,
    val schemaVersion: Int,
)

data class Session(
    val id: UUID,
    val personaId: UUID,
    val messages: List<Message>,
    val createdAt: Long, val updatedAt: Long,
)

data class Message(
    val id: UUID, val role: Role,          // USER / ASSISTANT / TOOL
    val content: String,                    // 落盘前整段字段加密
    val attachments: List<AttachmentRef>,
    val createdAt: Long,
)

data class MemoryItem(
    val id: UUID, val personaId: UUID,
    val content: EncryptedBlob,             // 经鸿元 MemoryStore 存取
    val salience: Float,                    // 显著度(检索排序用,可明文)
    val validFrom: Long, val validTo: Long?,// 双时态:有效期
    val recordedAt: Long,                   // 双时态:入库时间
)

data class SyncRecord(                      // 同步最小单元(密文)
    val id: UUID, val collection: String,   // personas/sessions/memories
    val deviceId: UUID,
    val versionVector: Map<UUID, Long>,     // 设备→逻辑时钟
    val payload: EncryptedBlob,
    val deleted: Boolean = false,           // 删除墓碑
)
```

## 5. 人格协议(Persona Protocol)

- **主人格**唯一,持有核心性格/习惯/偏好;三个**子人格**(工作/生活/私密)是主人格的投影视图,共享底层记忆但各有访问边界
- **切换即上下文切换**:激活子人格时,Inference Router 注入对应 system prompt 片段 + Memory 检索按 `personaId` 过滤
- **隐私人格(PRIVATE)**额外约束:仅本机解密;同步时该人格 collection 整体跳过(除非用户显式开启并二次确认)
- 人格培育:对话结束后的后台任务抽取 trait 更新候选 → 用户确认后合入(不做静默人格漂移)

## 6. 加密方案

### 密钥层次

```
RootKey (Keystore 硬件密钥, 不可导出)
 ├── DEK_personas / DEK_sessions / DEK_memories   # 每 collection 一个数据密钥
 │     └── 字段级 AES-256-GCM(Tink AEAD)
 ├── SyncKeyPair (X25519)                          # 端↔端同步信封加密
 └── AuthSecret (随机 32B, Argon2id 派生后交云)    # 仅用于身份认证,不解数据
```

规则:

- 云端**永不**接触 DEK / RootKey;SyncKeyPair 公钥可交云做信封分发,私钥不出设备
- 跨设备恢复:Recovery Phrase(BIP39 助记词派生 DEK 包裹密钥),丢失设备靠助记词重建
- Room 整库 SQLCipher(passphrase 由 Keystore 包裹);DataStore 只放主题/语言等非敏感项
- **API key 永不落明文**(历史 Sprint 41 BYO 撤销):Muse 端**不再有** `ApiKeyStore` / BYO UI 入口。第三方服务密钥(BYO 云模型 / Plugin SPI)由 MuseCloud / GrandSource 各自持有;Muse 端用 access_token Bearer 调 MuseCloud,token 由 AuthSession 管理(EncryptedSharedPreferences 持久化,Ironclad Android Keystore 包裹)

## 7. 云服务规格(muse-cloud)

### 边界(对齐 D1)

| 服务 | 实现包名 | 职责 | 明确不做 |
|---|---|---|---|
| Auth | `MuseCloud/internal/auth` | 注册/登录(Argon2id)、JWT 签发、设备注册 | 不存任何内容密钥 |
| Sync | `MuseCloud/internal/cifr` | 密文 blob 的 CRUD + versionVector 合并仲裁 | 不解密、不索引、不分析 |
| Token | `MuseCloud/internal/token` | access(15min)/ refresh(30d)轮换、吊销 | — |
| Metering | `MuseCloud/internal/metering` | 模型调用次数/token 用量记账、配额拦截 | 不关联内容,仅计数 |

### API 面

**v0 草案(REST + JSON,已实现并对齐 MuseCloud v40.6.0)**:

> 权威定义见 [`../MuseCloud/docs/swagger.json`](../MuseCloud/docs/swagger.json) 或服务启动后访问 `GET /internal/swagger/index.html`。
> 完整协议 spec 见 [`../MuseCloud/docs/INTEGRATION_MUSE.md`](../MuseCloud/docs/INTEGRATION_MUSE.md)。

```
POST /api/v1/auth/register     { email, password, display_name }  → { user_id, device_id, access_token, refresh_token }
POST /api/v1/auth/login        { email, password }                → { user_id, device_id, access_token, refresh_token }
POST /api/v1/auth/refresh      { refresh_token }                  → { access_token, refresh_token }
POST /api/v1/auth/logout       —                                  → 200
GET  /api/v1/auth/devices      —                                  → { devices: [...] }
POST /api/v1/auth/devices      { device_name, public_key_x25519 } → { device_id, ... }
DELETE /api/v1/auth/devices/{id} —                                → 200
POST /api/v1/sync/push         { device_id, records: [...] }      → { accepted, rejected }
POST /api/v1/sync/pull         { device_id, since_version_vectors, limit } → { records, next_version_vectors }
POST /api/v1/metering/record   { kind, model, prompt_tokens, completion_tokens, device_id } → 200
GET  /api/v1/metering/me       —                                  → { today, this_week, quota }
```

> **字段命名差异**:草案用 `account`,实现用 `email`(草案待修订对齐)。
> **双路径说明**:`/api/v1/token/*` 是内部运维路径,客户端**禁止调用**(详见 INTEGRATION_MUSE §2.5)。
> **双设备路径说明**:`/api/v1/auth/devices` 与 `/api/v1/token/devices` 数据源不同,客户端只用 auth/devices。

- 传输 TLS 1.3 + 证书钉扎;应用层载荷本身已是密文(双层)
- 技术栈:**Go**(Gin + GORM + Casbin + JWT + Argon2id)+ Postgres;单二进制部署,先容器后 K8s;**muse-cloud 是独立 SaaS 服务,不依赖 GrandSource**(详见 [`docs/ARCHITECTURE_BOUNDARIES.md`](docs/ARCHITECTURE_BOUNDARIES.md))
- 同步冲突:versionVector 比较 → 并发写以 `(lamport, deviceId)` 确定性排序,删除墓碑优先生效;PRIVATE 人格不参与同步
- **M4 envelope 加密**(端↔端 X25519 信封)尚未落地,客户端当前直接传密文,文档先行于 INTEGRATION_MUSE §5.4,代码 PR 待排期

## 8. 鸿元基座集成(P0 前置:D2)

### 现状与差距

- 基座 C-ABI 共 41 个 export(v40.2.0 实测,`strings dist/hongyuan-sdk.dll | grep HongyuanSDK_ | wc -l` = 41 命中),
  契约由 `sdkshared/contract_test.go` 三道防线守卫;核心生命周期面:

```
HongyuanSDK_Version / New / Close / GetStatus
HongyuanSDK_AgentRun / Complete          # 对话与补全编排
HongyuanSDK_MemoryStore / MemoryRetrieve # 记忆引擎后端
HongyuanSDK_RunWithSandboxMode           # 工具沙箱执行
HongyuanSDK_GetLastError / ClearLastError / VerifyIntegrity
HongyuanSDK_CStringIsOwned / FreeCString # cstring 内存契约(注:当前 mock DLL 未导出 FreeCString)
```

- ✅ **2026-09-07 落地**:JNA 直连实现已完成,`dist/hongyuan-sdk.aar` (4.6MB) +
  `dist/libhongyuan-sdk-android.so` (arm64-v8a, 9.2MB) + `bindings/kotlin/HongyuanSDK.kt`
  三件套齐备;JVM 桌面冒烟全绿:
  Version → verifyIntegrity → New → init → MemoryStore/Retrieve → AgentRun(mock) → Close

### P0 任务(在 GrandSource 仓库执行)

| 任务 | 状态 | 产出 | 验收 |
|---|---|---|---|
| P0-1 | ✅ | `libhongyuan-sdk-android.so` (arm64-v8a) 已落 `dist/`(9.2MB,2026-09-04 重打) | so 可加载 |
| P0-2 | ✅ | `HongyuanSDK.kt` JNA 直连实现(`Native.load("hongyuan-sdk", ...)`) | 冒烟:New→AgentRun(mock)→Close 全通 |
| P0-3 | ✅ | `hongyuan-sdk.aar` 已落 `dist/`(4.6MB,内嵌 so + JNA AAR + consumer rules) | `implementation(fileTree("libs"))` 可被空工程依赖调用 |
| P0-4 | ⏳ | CI:`bindings.yml` 增加 android 冒烟(暂以 JVM 桌面冒烟 `sdkshared/smoke/` 替代) | 门禁绿 |

### Muse 侧消费(core/hongyuan)

- 回调→Flow 适配、`GetLastError` 映射为 Kotlin 异常体系、实例生命周期跟随 Application
- 安全基线继承:L13 LLM Guard(prompt injection 防御)随基座启用;沙箱内跑工具调用
- 降级路径:基座不可用时,Inference Router 直连本地 llama.cpp 完成基本对话(基座恢复自动切回)

## 9. 同步策略

- offline-first:所有写先落本地 Room,后台队列推云;拉取合并入本地
- 同步单元 = SyncRecord(§4),按 collection 分组;每次 push 带 versionVector 增量
- 端↔端信封:DEK 用各设备 SyncKeyPair 公钥分别包裹存于 Sync 元数据——云端只能帮转发钥匙信封,不能开
- 新设备加入:扫码/近场交换公钥 → 云下发历史密文 + 信封 → 本地解密落库

## 10. 推理路由(Inference Router)

```
输入 → 意图/复杂度粗判
 ├─ 快速路径: 本地 llama.cpp(Phi-3-mini 级,Qwen2.5-7B 视内存)
 ├─ 编排路径: 鸿元 AgentRun(工具调用/多步规划/记忆读写)
 └─ 云端路径: 用户显式配置的第三方 API(默认关,Metering 记账)
规则: 断网全本地可用;PRIVATE 人格禁用云端路径
```

## 11. 里程碑

| 阶段 | 内容 | 出口标准 | 状态 |
|---|---|---|---|
| **M0** | 鸿元 JNI 绑定真实化(GS 仓 P0-1~4,实际改为 JNA 直连) | AAR 冒烟通过 | ✅ **2026-09-07 完成**:产物在 `../GrandSource/dist/hongyuan-sdk.aar`(4.6MB)+ JVM 桌面冒烟全绿;**Muse 端已 copy 到 `android/core/hongyuan/libs/`**(Sprint 25 升级到 30MB v45.32-sprint28.1) |
| **M1** | 安卓骨架:Gradle 多模块 + Compose 壳 + Hilt + Room(SQLCipher)+ core/hongyuan 接 AAR | 空应用装机,基座 Version() 可读 | ✅ **2026-09-07 完成**:9 模块 → Sprint 25-27 扩到 **20 module** + Kotlin 2.0.21 + AGP 8.7.3 + Hilt 2.52 + Compose BOM 2024.12.01,`assembleDebug` 产出 **193M debug APK**(含 libhongyuan-sdk.so + libjnidispatch.so)。详见 [`../android/README.md`](../android/README.md) 与 [`../CHANGELOG.md`](../CHANGELOG.md) M1 条目 |
| **M2** | 最小闭环:chat(feature/chat)+ Persona 切换 + Memory 经基座存取 + 本地 llama.cpp 对话 | 断网完成一轮带记忆对话 | ✅ **2026-09-08 完成**(M2-Phase-E 真模型推理 → Ollama,HybridComplete)。详见 [`../CHANGELOG.md`](../CHANGELOG.md) §[M2-Phase-E] + [`docs/PHASE_E_STATUS.md`](docs/PHASE_E_STATUS.md) |
| **M3** | 加密完善:密钥层次全量落地 + 隐私测试(明文泄漏/密钥派生/加密往返) | tester 隐私关卡通过 | ✅ **2026-09-09 完成**(M3.5 + M4.5-B/C):`PrivacyTest` 10 + `SqlCipherEncryptionTest` 2 + `Argon2idTest` 4 + `MnemonicTest` 6 + `SaaSKeyWrapperTest` 7。详见 [`../CHANGELOG.md`](../CHANGELOG.md) §[M3.5] + §[M4.5-B] + §[M4.5-C] + [`docs/architecture/crypto-spec.md`](docs/architecture/crypto-spec.md) |
| **M4** | muse-cloud MVP(Auth+Token+Sync)+ 安卓 sync 客户端 | 双设备密文同步成功 | ✅ **2026-09-09 完成**:**云侧 ✅**(MuseCloud v40.7.0,M4-G2 `PUT /auth/devices/{id}/public-key` 实装 + 9 个 Go 用例全过)+ **端侧 ✅**(Sprint 27.10+27.12+27.13 cloud push 实现 + `feature/sync` libsodium-jna + 严格 §5.4 ECIES envelope + 21+16+9 测试用例)。wire format v1.1/v1.2 修正(`encrypted_deks` Map + `ct_nonce` 双 nonce)。详见 [`../android/docs/M4.md`](../android/docs/M4.md) 与 [`../MuseCloud/docs/INTEGRATION_MUSE.md`](../MuseCloud/docs/INTEGRATION_MUSE.md) §5.4 |
| **M5** | iOS / HarmonyOS 按 protocol 复刻(iOS 先行) | 三端协议测试一致 | 🟡 **iOS 骨架入栈(2026-09-16)**:16 swift 文件 / 1862 行(MuseApp + MuseCore{LoRA,RSI,Plugin}),SwiftUI 拍板,CoreML LoRA + SelfReflection + PluginManager。`Package.swift` 占位,`xcodebuild` 未跑。HarmonyOS ⏳ 仅 README |
| **Sprint 27** | Plugin SPI + Local RSI Engine | MusePlugin + 9 Capability + HostAPI + LocalRSIEngine + Ed25519 | ✅ **2026-09-16 完成**:13 契约层文件 + 116 测试用例 + Ed25519 androidTest。详见 [`../CHANGELOG.md`](../CHANGELOG.md) §[Sprint 27] + [`docs/Plugin-SPI-Architecture.md`](docs/Plugin-SPI-Architecture.md) |
| **Sprint 27.10+27.12+27.13** | Cloud push + CloudSyncController + Self-reflection | GranularConsent 默认 off + UI 集成 + κ-driven 决策回顾 | ✅ **2026-09-16 完成**:CloudConfig/CloudSyncManager/CloudAuditLog + SelfReflection ViewModel + DecisionLog + AdjustmentPolicy。详见 [`../CHANGELOG.md`](../CHANGELOG.md) §[Sprint 27.10-27.13] |
| **Sprint 27.14+27.15** | iOS CoreML LoRA cgo + Compose CloudSync UI | iOS MuseApp 入口 + MuseCore{LoRA,RSI,Plugin} | 🟡 **2026-09-16 骨架**:`ios/MuseCore` 12 文件 1303 行 + `MuseApp.swift` 43 行 + 3 测试套 516 行。详见 [`../CHANGELOG.md`](../CHANGELOG.md) §[Sprint 27.14+27.15] |
| **Sprint 27 P0** | AutoTune Scheduler + LocalRSIEngine + emulator e2e | `RSISchedulerService` Hilt DI + 真 C-ABI 端到端 | ✅ **2026-09-17 完成**:`JnaHongyuanAutoTuneClient` + `JnaHongyuanCognitiveOrchestratorClient` + 黄金契约 77/77。详见 [`../CHANGELOG.md`](../CHANGELOG.md) §[Sprint 27 P0] |
| **Sprint 27.7** | PluginEntry 鸿元端真实现 + test13 envelope | envelope 返回 `grandsource-default` | ✅ **2026-09-18 完成**:`JnaHongyuanPluginEntryClient` + 4 emulator instrumented。详见 [`../CHANGELOG.md`](../CHANGELOG.md) §[Sprint 27.7] |
| **Sprint 28.1** | PluginManager 接入(PluginEntry C-ABI 单例化) | PluginManager 单例 + RegisterExternal API | ✅ **2026-09-18 完成**:aar v45.32-sprint28.1(sha256 `59b7636d…91fa`,78 C-ABI)+ 9 unit test。详见 [`../CHANGELOG.md`](../CHANGELOG.md) §[Sprint 28.1] |
| **Sprint 28.2+** | 6 项遗留(Android dlopen / Linux plugin.Open / Darwin+Windows / iOS framework / example_plugin / 删 Deprecated) | Plugin SPI 全平台 Loader | ✅ 已落 4/6(Sprint 36+ Android dlopen / example_plugin;Desktop/iOS ⏸️ 待 M5) |
| **Sprint 36-38+** | Plugin SPI 10 callback + Capability interface + Plugin aar integrity | host_log/secure_store/secure_load/secure_delete/host_now/host_uuid/host_metrics/host_persona_info/host_schedule + CapabilityDispatcher 抽象层 + 9 dispatcher + 双层 integrity 防御 | ✅ **2026-09-21 完成**(Sprint 36+38+ 累计 6 commit):emulator 10/10 PASS + JVM 243/243 + C-ABI 黄金契约 77/77。详见 [`../CHANGELOG.md`](../CHANGELOG.md) §[Sprint 36-38+] + §[v45.32 Sprint 36+5 项] |
| **Sprint 39** | 生产 MuseHostApi + Release 打包链路 | host_net 最后一公里 + R8 release 验证 | ✅ **2026-09-22 完成**:16 unit + R8 release 签名。详见 [`../CHANGELOG.md`](../CHANGELOG.md) §[Sprint 39] |
| **Sprint 40** | PluginManager → PluginTaskDispatcher 委派接线 + 生产 keystore 流水线 | PluginDelegateSink + 5 用例 + `muse-release-production.jks` | ✅ **2026-09-22 完成**:5 unit + signingConfig + verify-release-store.ps1。详见 [`../CHANGELOG.md`](../CHANGELOG.md) §[Sprint 40] |
| **Sprint 41** | ~~AI 模型设置页(本地 GGUF + BYO 云模型)+ 接缝修复~~ | ⚠️ **Sprint 42 撤销**(owner "用户使用时无感知"反馈) | 7 instrumented 真机 PASS + 真后端 `https://115.191.42.13/` 全链路截图 `screenshots/sprint41-25..29.png` |
| **Sprint 42** | **BYO 撤销 + Muse 透明代理 MuseCloud + 删全部 mock test**(2026-09-23 重做) | LocalModelManager(本地保留) + 删 ApiKeyStore/PrivacySettingsStore/MuseRemoteProviderTest(10 mockk case)/MuseHybridDispatcherTest(13 mockk case) + MuseRemoteProvider 重写为调 MuseCloud `/api/v1/chat/completions` 用 Bearer access_token(`MuseCloudTokenSource` 接口隔离 `:core:remote` ↔ `:feature:sync`)+ ModelSettingsScreen 删除 CloudSection(BYO 三个字段) + 5 条隐私要点 | ✅ **2026-09-23 完成**(2 commit `c9b99a9` + `ea31cf5`):-786 行 BYO 业务 + +219 行新架构;emulator 真机截图 `screenshots/sprint42b-{01..03}.png`。详见 [`../CHANGELOG.md`](../CHANGELOG.md) §[Sprint 42] + [`../AGENTS.md`](../AGENTS.md) §Sprint 42 |

## 12. 剩余未决项(不阻塞 M0-M2)

1. iOS/HarmonyOS 推理运行时(Swift llama.cpp / MindSpore Lite)— M5 前定
2. 桌面端形态(Tauri/原生)— 独立规划
3. Web 配置端是否做 — 默认否
4. Auth 凭证形式:账号密码 vs 手机号/邮箱 OTP — M4 前定(owner 输入)
5. 云服务部署目标(国内云厂商合规要求)- M4 前定(owner 输入)

---

*本文档由 2026-08-26 会话起草;变更需同步更新 AGENTS.md Open decisions 与三端 protocol 测试。*
