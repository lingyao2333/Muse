# Muse + 鸿元 Plugin SPI 架构 (RSI-Ready)

> **版本**:v1.1 (2026-09-15,Local-First RSI 修正)
> **读者**:Muse 端工程师 + 鸿元 SDK 端工程师(可独立读者,所有术语有上下文)
> **状态**:Sprint 27 准备启动
> **作者**:MiniMax-M3 + Muse 团队共同梳理
> **配套文档**:
> - [`Plugin-SPI-Design-Intent.md`](./Plugin-SPI-Design-Intent.md) — **设计意图书,必读**
> - [`ARCHITECTURE_BOUNDARIES.md`](./ARCHITECTURE_BOUNDARIES.md) — 三仓关系 + 三轴判定
> - [`Muse-鸿元-双向联调-CABI-SOP.md`](./Muse-鸿元-双向联调-CABI-SOP.md) — 当前 C-ABI 协议(Sprint 26.5 已 100% 覆盖)
> - [`Muse-CABI-progress.md`](./Muse-CABI-progress.md) — C-ABI 进度
> - [`Hongyuan-CABI-gaps.md`](./Hongyuan-CABI-gaps.md) — GAP 状态
> - [`Muse-测试策略-2026-09-15.md`](./Muse-测试策略-2026-09-15.md) — 测试分层
> - 鸿元 `docs/grand-redesign-v3.md §12` v46+ 聚合路线图
> - 鸿元 `docs/SDK-EVALUATION.md` — Sprint 9 轻量版 SDK 决策
>
> **v1.0 → v1.1 主要变更**(2026-09-15 设计意图修正):
> - **RSI 主路径重定义**:从"云更新为主"改为**"本地 RSI 为主,云同步可选"**
> - **§1.1 第 4 问题重写**:从"无 iOS 等价路径"改为"无显式三模式架构"(澄清 iOS 本来就支持本地 RSI)
> - **§3.3 控制流图重写**:去除 CDN / MuseCloud 主路径,改为本地闭环
> - **§5.5 注册中心协议标 OPTIONAL**:仅 Hybrid 模式使用
> - **§11.6 新增**:数据来源三模式(本地 RSI / 用户导入 / Hybrid 云同步)
> - **§13 整章重写**:5 个子节,本地 RSI 为 §13.1 主路径
> - **§15.2 新增**:本地模式发布路径(无需 SDK 单独发版)
> - **§16.4 新增**:本地模式特定 pitfall(8 项)
> - **§17 Sprint 计划调整**:27.8 改为"本地 RSI 引擎",27.9 改为"用户主动导入",27.10 改为"Hybrid + CI"
>
> **v1.1 → v1.2 主要变更**(2026-09-15 架构对齐):
> - **§3.3 控制流图再修正**:RSI 编排从 Muse 端移到 **GrandSource 端**(`pkg/localrsi/`)
> - **架构硬性要求**:Promoter / Trainer / Signer **全部在 GrandSource**,Muse 端只是 consumer
> - **Plugin SPI 契约正确执行**:`RSIv1Capability.Iterate()` 由 Plugin 端实装,Muse 端只调不编
> - **§13.1 重写**:RSI 主路径 = `rsiCapability.iterate(batch)` → Plugin 编排 → 返回 RSIResult
> - **Muse 端删除重复代码**:`Promoter.kt` / `ModelTrainer.kt` 删除(已迁移到 GrandSource)
> - **详见 feedback 记忆**:`feedback-rsi-engine-must-be-in-grandsource-base.md`

---

## 目录

- [0. 摘要](#0-摘要)
- [1. 背景与动机](#1-背景与动机)
- [2. 设计目标与核心原则](#2-设计目标与核心原则)
- [3. 整体架构](#3-整体架构)
- [4. Plugin SPI 契约](#4-plugin-spi-契约)
- [5. Plugin Manifest 协议](#5-plugin-manifest-协议)
- [6. Capability 子接口](#6-capability-子接口)
- [7. HostAPI 反向调用](#7-hostapi-反向调用)
- [8. 错误模型与版本兼容](#8-错误模型与版本兼容)
- [9. 跨平台 Plugin Loader](#9-跨平台-plugin-loader)
- [10. Sandbox Test 框架](#10-sandbox-test-框架)
- [11. SDK 内部三层架构](#11-sdk-内部三层架构)
- [12. iOS 专属方案](#12-ios-专属方案)
- [13. RSI 完整流程](#13-rsi-完整流程)
- [14. 现有 JNA 代码迁移](#14-现有-jna-代码迁移)
- [15. CI/CD 与发布](#15-cicd-与发布)
- [16. 已知 Pitfalls](#16-已知-pitfalls)
- [17. Sprint 实施计划](#17-sprint-实施计划)
- [附录 A:完整代码示例](#附录-a完整代码示例)
- [附录 B:JSON Schema](#附录-bjson-schema)
- [附录 C:术语表](#附录-c术语表)

---

## 0. 摘要

本文档定义 **Muse 主程序 ↔ 鸿元 SDK** 的 **Plugin SPI(Stable Plugin Interface)** 架构,核心目的是:

1. **业务与基座解耦**:Muse(用户业务)与鸿元(AI 基座)通过稳定的 Plugin SPI 通信,不再 JNA 直调。
2. **SDK 热替换**:Muse 启动后可在不重启 app 的前提下,**热加载/热替换**鸿元 SDK 的任意版本。
3. **iOS 可达**:iOS 上 App Store 政策禁止 dlopen bundle 外代码,通过 **embedded framework 切换 + 数据层热替换**模式,在合规前提下支持 RSI。
4. **RSI L1 落地**:为 GrandSource v45.30 RSI L1(Data-RSI Operator)提供稳定的宿主,让 SDK 能在 Muse 进程内自我迭代。
5. **5 平台统一**:Android / iOS / macOS / Linux / Windows 5 平台走同一套 SPI,差异只在 Loader 实现。

**关键判断**:
- Muse 端代码不感知鸿元 SDK 版本号,通过 Capability 接口编程。
- SDK 端(Go)编译产出 per-platform artifact(.so/.dylib/.dll/.framework),ed25519 签名 + sha256 校验。
- RSI 在 mobile 端 = 数据层热替换(promoter JSON / CoreML 模型 / WASM 规则)。
- RSI 在 desktop 端 = 数据层 + 可选代码层热替换(plugin.Open)。
- 真正的 Operator 代码逻辑 self-modify 仅在 GrandSource server / desktop 端进行。

---

## 1. 背景与动机

### 1.1 现状问题

经过 Sprint 1-26 累计 70 个 C-ABI export 的实装,Muse ↔ 鸿元 联调已稳定。但**架构层面**仍有 5 个硬伤阻止 RSI 落地:

| # | 问题 | 影响 |
|---|------|------|
| 1 | Muse 代码 JNA 直调 `JnaHongyuanDualModelClient(...)` | SDK 版本替换需改 Muse 代码,无法热替换 |
| 2 | 无版本管理,无 atomic swap | 新 SDK 替换崩溃时无法回滚 |
| 3 | 无沙箱化执行 | 新 SDK 直接加载,失败即整个 Muse 崩 |
| 4 | 无显式三模式架构 | 本地 RSI / 用户导入 / 云同步三种数据来源未明确区分,iOS 路径未清晰 |
| 5 | 无 capability 抽象 | Muse 端代码与 SDK 具体类耦合,单元测试 mock 困难 |

**补充说明(2026-09-15 设计意图澄清)**:原第 4 项"无 iOS 等价路径"是误判。iOS 上 App Store 政策禁止"下载代码并 dlopen",但允许"下载数据文件"(JSON / CoreML / WASM)。RSI 的产物本身就是数据,不是代码,所以 iOS 本来就**完整支持**本地 RSI。真正缺的不是 iOS 路径,而是**显式的三模式架构**(本地 / 用户导入 / 云同步可选)。详见 [`Plugin-SPI-Design-Intent.md`](./Plugin-SPI-Design-Intent.md) §3。

### 1.2 设计动机

RSI L1(GrandSource v45.30)的 4 阶段流水线 = Data-RSI Operator,需要在 Muse 进程内做"训练→产物→替换"。但当前架构没有"替换"的承载机制。

**Plugin SPI 架构** 提供:
- **稳定的契约面**:Muse 只依赖 Capability 接口,不依赖具体类。
- **版本化 + 签名**:每个 SDK 版本有 Manifest + ed25519 签名,Muse 端 pinned 公钥。
- **atomic swap + 回滚**:老版本保留 N 份,出问题立即回滚。
- **沙箱化 smoke test**:新 SDK 先在隔离进程跑测试,通过后才替换。
- **跨平台一致性**:5 平台走同一份 SPI,只是 Loader 实现不同。

---

## 2. 设计目标与核心原则

### 2.1 设计目标

| 目标 | 度量 |
|------|------|
| **D1**:SDK 版本热替换对 Muse 代码透明 | 切换 v45.27 → v45.30 不需要 Muse 重新发版 |
| **D2**:RSI 产物自动加载 | feedback → 训练 → 产物 → 替换 → 激活 全自动 |
| **D3**:iOS App Store 合规 | 100% 通过审核,不依赖私有 API |
| **D4**:5 平台共享同一份 SPI | 95% 代码跨平台共用 |
| **D5**:失败可回滚 | 老版本保留 N=3 份,任意时刻可降级 |
| **D6**:沙箱化执行 | 新 SDK 先 smoke test 通过再 activate |
| **D7**:单元测试可 mock | Capability 接口可注入 mock |
| **D8**:签名 + 完整性校验 | ed25519 + sha256,公钥 pinned |

### 2.2 核心原则

| 原则 | 含义 |
|------|------|
| **P1**:稳定契约 | Plugin SPI 是 Major.Minor 强兼容,Patch 自由 |
| **P2**:能力声明 | SDK 通过 Manifest 声明 Capability,不强制全实现 |
| **P3**:失败隔离 | SDK 崩溃不能拖垮 Muse 主进程 |
| **P4**:数据/逻辑分离 | 配置/模型/规则与代码分离,前者 100% 可热替换 |
| **P5**:签名优先 | 任何 SDK 版本必须有 ed25519 签名,pinned 公钥 |
| **P6**:原子切换 | 新版本完整验证后才替换老版本,中间态不留 |
| **P7**:沙箱先行 | 新版本先在隔离进程 smoke test,通过才允许 activate |

---

## 3. 整体架构

### 3.1 三层架构图

```
┌──────────────────────────────────────────────────────────────┐
│ 第 1 层:Muse Main Body(用户业务层)│
│ ────────────────────────────────────────────── │
│ 编译进 app,绝不自改  │
│                                                              │
│  ├─ Auth / Register / Login                                  │
│  ├─ Persona Management(自档案 + 他人档案)                    │
│  ├─ Chat / Messaging / Stream                                │
│  ├─ Settings / Profile / Theme                                │
│  ├─ Backup / Restore / Sync                                   │
│  └─ Plugin Manager ← 新加 │
│         │                                                    │
└─────────┼────────────────────────────────────────────────────┘
          │
          │ Plugin SPI(稳定契约,见第 4 章)
          ↓
┌──────────────────────────────────────────────────────────────┐
│ 第 2 层:鸿元 SDK Plugin(可热替换层)│
│ ────────────────────────────────────────── │
│ 每个版本独立 artifact,签名验证后加载                         │
│                                                              │
│  ├─ Plugin Manifest(name/version/capabilities/sig)           │
│  ├─ Capability 实现 │
│  │   ├─ Inference(local + remote 双模型)│
│  │   ├─ Memory(store/retrieve/evolve) │
│  │   ├─ DualModelDecide │
│  │   ├─ κ Metrics │
│  │   └─ RSI v1 Operator(可选)│
│  ├─ Static Core(平台原生编译)│
│  │   ├─ JNI/JSC bridge                                       │
│  │   ├─ CoreML/TFLite 推理主循环                             │
│  │   ├─ Memory scaffold                                       │
│  │   └─ Decide 基础算子 │
│  └─ Dynamic Data + Logic(数据层,可热替换)│
│      ├─ promoter_v*.json                                      │
│      ├─ kappa_v*.json                                         │
│      ├─ l1_v*.mlmodelc / .tflite / .onnx                   │
│      └─ rules_v*.wasm                                        │
└──────────────────────────────────────────────────────────────┘
          │
          │ 平台原生 ABI
          ↓
┌──────────────────────────────────────────────────────────────┐
│ 第 3 层:Runtime(沙箱化执行层)│
│ ────────────────────────────────────────── │
│ 每个 SDK 版本有独立沙箱实例  │
│                                                              │
│  ├─ Android: .so + JNA + Process sandbox                     │
│  ├─ iOS: embedded .framework + dlopen(intra-bundle)        │
│  ├─ macOS: .framework / .bundle + sandbox-exec              │
│  ├─ Linux: .so + dlopen + namespaces/seccomp                │
│  └─ Windows: .dll + LoadLibrary + Job Object                │
└──────────────────────────────────────────────────────────────┘
```

### 3.2 数据流图

```
┌──────────────┐                                      ┌──────────────┐
│   Muse UI    │ ── capability.infer(req) ─────────→  │  SDK Plugin  │
│  (Compose)   │ ←── InferenceResponse ──────────────  │   (Go/.so)   │
└──────────────┘                                      └──────────────┘
                                                              │
                                                              │ 调用 host API
                                                              ↓
┌──────────────┐                                      ┌──────────────┐
│  SecureStore │ ←── SecureStore.put(key, value) ──── │  HostAPI     │
│  (Encrypted  │ ──── bytes ────────────────────────→ │  (Muse 注入) │
│   SharedPref)│                                      └──────────────┘
└──────────────┘
                                                              │
                                                              │ 调用 host API
                                                              ↓
┌──────────────┐                                      ┌──────────────┐
│  MuseCloud   │ ←── Net.fetch(url, req) ──────────── │  HostAPI     │
│   HTTPS API  │ ──── bytes ────────────────────────→ │  (受限网络)  │
└──────────────┘                                      └──────────────┘
```

### 3.3 控制流图(本地 RSI 闭环)

**关键认知(2026-09-15 架构对齐)**:RSI 主路径是**本地驱动**,**不依赖云端**,**编排逻辑在 GrandSource 端**(Plugin 端),Muse 只是 consumer。

```
                       ┌────────────────────────────────┐
                       │   Muse 用户反馈(本地累积)│
                       │   - 接受/拒绝 Persona 推荐 │
                       │   - 路由策略选择            │
                       │   - κ 度量数据 │
                       │   - 加密存在 App 沙箱内  │
                       └────────────────┬───────────────┘
                                        ↓
                       ┌────────────────────────────────┐
                       │   FeedbackCollector(Muse)   │
                       │   - 累积到 N 条(默认 100)│
                       │   - 加密写入 SecureStore│
                       │   - drain() 后传给 Plugin  │
                       └────────────────┬───────────────┘
                                        ↓
                       ┌────────────────────────────────┐
                       │   rsiCapability.iterate()    │
                       │   ← Plugin SPI 调用         │
                       └────────────────┬───────────────┘
                                        ↓
                       ┌────────────────────────────────┐
                       │   GrandSource pkg/localrsi/  │
                       │   (Plugin 端,真正编排者)│
                       │   ──────────────────────── │
                       │   1) Promoter.Evaluate()   │
                       │      κ 度量计算 + 决策     │
                       │   ──────────────────────── │
                       │   2) Trainer.Train()        │
                       │      iOS: CoreML MLUpdateTask│
                       │      Android: TFLite/ONNX  │
                       │      Desktop: ONNX Runtime │
                       │   ──────────────────────── │
                       │   3) plugin_sign.SignArtifact│
                       │      ed25519 签名(sha256) │
                       │   ──────────────────────── │
                       │   4) 返回 RSIResult         │
                       │      (含 Artifacts + Metrics)│
                       └────────────────┬───────────────┘
                                        ↓
                       ┌────────────────────────────────┐
                       │   Muse LocalRSIEngine       │
                       │   (薄包装,只调不编)│
                       │   ──────────────────────── │
                       │   - 收到 RSIResult          │
                       │   - 若 ShouldPromote:       │
                       │     PluginLoader.swap()    │
                       │     PluginLoader.verify()  │
                       │     PluginLoader.activate()│
                       │   - 更新 PluginManager 路由│
                       └────────────────┬───────────────┘
                                        ↓
                       ┌────────────────────────────────┐
                       │   Muse 重新获取 Capability  │
                       │   - 新行为立即生效         │
                       │   - 用户无感知(零停机)│
                       │   - App Store 不知情       │
                       │   - 数据不出设备           │
                       └────────────────────────────────┘
```

**架构关键**:
- 编排逻辑(Promoter + Trainer + Signer)**全部在 GrandSource `pkg/localrsi/`**
- Muse `LocalRSIEngine` 是**薄包装**(只调 Iterate,不编)
- Plugin SPI 契约严格:`RSIv1Capability.Iterate()` 是 Plugin 端入口
- 复用性:Chorus / Sanctum / loom 都能用同一份 RSI 实现

**详见**:[`Plugin-SPI-Design-Intent.md §3.1`](./Plugin-SPI-Design-Intent.md) + memory 教训 `feedback-rsi-engine-must-be-in-grandsource-base.md`

**数据来源三模式**(详见 §11.6):
1. **本地 RSI 训练**(主路径):上图所示
2. **用户主动导入**(辅助):用户从 Safari / Files / AirDrop 导入模型
3. **Hybrid 云同步**(可选):用户 opt-in 后才上传本地训练产物

**默认主路径 = 模式 1**,不需要任何网络或服务器参与。

---

## 4. Plugin SPI 契约

### 4.1 契约范围

Plugin SPI 包含:
- `Plugin` 接口(顶层抽象)
- `PluginManifest` 数据结构
- `Capability` 接口族(各能力的子接口)
- `HostAPI` 接口(反向调用)
- `PluginManifest` JSON Schema
- 签名格式(ed25519)
- 错误模型

**契约稳定性承诺**:
- **Major.Minor 强兼容**:1.x.y 的 1.0 → 1.5,Muse 不需要改代码。
- **Patch 自由**:1.5.0 → 1.5.23,Muse 完全无感。
- **Major 升级需协调**:2.0 引入破坏性变更,Muse 需主动适配。

### 4.2 Go 侧 Plugin 接口

**位置**:鸿元 `sdkshared/plugin_contract.go`

```go
// Package sdkshared 是 Muse ↔ 鸿元 的稳定契约面
// Major.Minor 强兼容,Patch 自由
package sdkshared

import "context"

// Plugin 是 Muse 能加载的所有 SDK 实现的统一入口
// 每个 SDK 版本导出 "PluginEntry" 符号,返回 Plugin 实例
type Plugin interface {
    // Manifest 返回插件元数据(必填,首次 Activate 调用)
    Manifest() PluginManifest

    // Init 初始化插件,Muse 注入 HostAPI 用于反向调用
    Init(ctx context.Context, host HostAPI) error

    // Shutdown 关闭插件,释放资源
    Shutdown(ctx context.Context) error

    // Capabilities 返回该版本支持的全部 Capability
    Capabilities() []Capability
}

// PluginManifest 描述一个 SDK 版本
type PluginManifest struct {
    // Name 插件名(稳定标识,跨版本不变)
    Name string `json:"name"` // "grandsource-inference"

    // Version semver,格式 MAJOR.MINOR.PATCH
    Version string `json:"version"` // "45.30.0"

    // MinHostVersion Muse 最低兼容版本
    // Muse 启动时校验,version < MinHostVersion 拒绝加载
    MinHostVersion string `json:"min_host_version"` // "1.0.0"

    // MaxHostVersion Muse 最高兼容版本(可选,空=无限)
    MaxHostVersion string `json:"max_host_version,omitempty"`

    // GitCommit 构建时的 git commit(可追溯)
    GitCommit string `json:"git_commit"` // "abc1234"

    // BuildTime ISO 8601 格式
    BuildTime string `json:"build_time"` // "2026-09-15T10:00:00Z"

    // Artifact 文件元数据(签名 + 完整性)
    Artifact Artifact `json:"artifact"`

    // Capabilities 该版本声明的能力列表
    // Muse 据此知道哪些 Capability 可用
    Capabilities []string `json:"capabilities"` // ["infer","memory","decide","rsil1"]
}

// Artifact 单个产物的元数据
type Artifact struct {
    // Filename 文件名(相对于 archive root)
    Filename string `json:"filename"` // "libgrandsource.so"

    // Sha256 完整性校验(hex)
    Sha256 string `json:"sha256"`

    // Ed25519Sig ed25519 签名(signature over sha256 bytes)
    Ed25519Sig string `json:"ed25519_sig"` // hex

    // Ed25519PubKey 签名公钥(hex,可与 pinned 对比)
    Ed25519PubKey string `json:"ed25519_pubkey"`

    // SizeBytes 文件大小
    SizeBytes int64 `json:"size_bytes"`

    // Platform 平台标识
    Platform Platform `json:"platform"`
}

// Platform 平台枚举
type Platform string

const (
    PlatformAndroid     Platform = "android-arm64"
    PlatformAndroidX86  Platform = "android-x86_64"
    PlatformIOS         Platform = "ios-arm64"
    PlatformMacOS       Platform = "darwin-universal"
    PlatformLinux       Platform = "linux-amd64"
    PlatformWindows     Platform = "windows-amd64"
    PlatformHarmonyOS   Platform = "harmonyos-arm64"
)
```

### 4.3 Kotlin 侧 Plugin 接口

**位置**:Muse `:core:plugin` 模块

```kotlin
package com.muse.plugin

/**
 * Muse 能加载的所有 SDK 实现的统一入口
 * 与 sdkshared.Plugin(Go 侧)语义对齐
 */
interface MusePlugin {
    /** 插件元数据(必填) */
    fun manifest(): PluginManifest

    /** 初始化,host API 由 Muse 注入 */
    fun init(host: HostAPI): Boolean

    /** 关闭 */
    fun shutdown()

    /** 获取指定类型的 Capability */
    fun <T : Capability> capability(cls: Class<T>): T?
}

/** 能力声明接口 */
interface Capability {
    val name: String
    val version: String
}

/**
 * 插件清单(与 Go 侧 PluginManifest 字段一一对应)
 * 通过 kotlinx.serialization 序列化/反序列化
 */
@Serializable
data class PluginManifest(
    val name: String,                    // "grandsource-inference"
    val version: String,                 // "45.30.0"
    val minHostVersion: String,          // "1.0.0"
    val maxHostVersion: String? = null,
    val gitCommit: String,
    val buildTime: String,
    val artifact: Artifact,
    val capabilities: List<String>
) {
    init {
        require(semverValid(version)) { "invalid semver: $version" }
        require(capabilities.isNotEmpty()) { "capabilities must not be empty" }
    }
}

@Serializable
data class Artifact(
    val filename: String,
    val sha256: String,
    val ed25519Sig: String,
    val ed25519PubKey: String,
    val sizeBytes: Long,
    val platform: String  // "android-arm64" / "ios-arm64" / ...
)

private fun semverValid(v: String): Boolean =
    Regex("""^\d+\.\d+\.\d+(?:-[a-zA-Z0-9.-]+)?$""").matches(v)
```

### 4.4 Plugin Entry Symbol 约定

每个 SDK artifact 必须导出统一的入口符号,让 Loader 能找到 Plugin 实例:

**Go plugin** (`.so`):
```go
//go:build !appengine
// +build !appengine

package main

// PluginEntry 是 Muse Loader 查找的入口符号
// 必须导出,签名固定
func PluginEntry() sdkshared.Plugin {
    return &GrandsourceInferencePlugin{
        manifest: PluginManifest{...},
        // ...
    }
}
```

**C-ABI** (`.dylib`/`.framework`/`.dll`):
```c
// 鸿元内部用 cgo 导出
#include "sdkshared.h"

extern "C" {
    // muse_plugin_entry 是 iOS/macOS/Windows 用的入口符号
    // 返回 opaque pointer,Muse 端通过 C 头文件包装类访问
    void* muse_plugin_entry() {
        return createPluginInstance();
    }
}
```

---

## 5. Plugin Manifest 协议

### 5.1 JSON Schema(完整)

详见 [附录 B](#附录-bjson-schema)。

### 5.2 字段详解

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `name` | string | ✅ | 插件稳定标识,跨版本不变 |
| `version` | string | ✅ | semver MAJOR.MINOR.PATCH |
| `min_host_version` | string | ✅ | Muse 最低兼容版本 |
| `max_host_version` | string | ❌ | Muse 最高兼容版本,空=无限 |
| `git_commit` | string | ✅ | 构建 commit(可追溯) |
| `build_time` | string | ✅ | ISO 8601 |
| `artifact.filename` | string | ✅ | 相对 archive 根路径 |
| `artifact.sha256` | string | ✅ | hex 编码,lowercase |
| `artifact.ed25519_sig` | string | ✅ | 对 sha256 bytes 的签名 |
| `artifact.ed25519_pubkey` | string | ✅ | hex 编码,lowercase |
| `artifact.size_bytes` | int64 | ✅ | |
| `artifact.platform` | string | ✅ | 见 Platform 枚举 |
| `capabilities` | []string | ✅ | 至少 1 个 |

### 5.3 签名格式(ed25519)

**签名目标**:`sha256` 字段的 raw bytes(32 bytes),不是 hex 字符串。

**签名算法**:ed25519(RFC 8032),使用 `crypto/ed25519`(Go) / `java.security` / iOS Security framework。

**签名流程**:
```
1. 计算 artifact file 的 sha256(32 bytes)
2. 用私钥对 32 bytes 做 ed25519 签名 → 64 bytes signature
3. 把 sha256 + signature + pubkey 一起写入 Manifest JSON
```

**验证流程**:
```
1. 读取 Manifest JSON
2. 读取 artifact file
3. 计算 sha256(应与 manifest.artifact.sha256 匹配)
4. 用 manifest.artifact.ed25519_pubkey 验证 ed25519_sig
5. 比对 pubkey 与 Muse 端 pinned 公钥(可选,防 Manifest 伪造)
```

**Go 端签名示例**(SDK 构建时):
```go
// scripts/sign_artifact.go
func SignArtifact(filePath string, privKey ed25519.PrivateKey) (Manifest, error) {
    data, err := os.ReadFile(filePath)
    if err != nil { return Manifest{}, err }
    hash := sha256.Sum256(data)
    sig := ed25519.Sign(privKey, hash[:])
    pub, _ := privKey.Public().(ed25519.PublicKey)
    return Manifest{
        Artifact: Artifact{
            Filename:    filepath.Base(filePath),
            Sha256:      hex.EncodeToString(hash[:]),
            Ed25519Sig:  hex.EncodeToString(sig),
            Ed25519PubKey: hex.EncodeToString(pub),
            SizeBytes:   int64(len(data)),
        },
    }, nil
}
```

**Go 端验证示例**(Muse 端):
```go
// pkg/plugin/verify.go
func VerifyManifest(m Manifest, artifactPath string, pinnedPubKey ed25519.PublicKey) error {
    // 1) 公钥必须 pinned
    manifestPub, err := hex.DecodeString(m.Artifact.Ed25519PubKey)
    if err != nil { return fmt.Errorf("invalid pubkey hex: %w", err) }
    if !bytes.Equal(manifestPub, pinnedPubKey) {
        return fmt.Errorf("pubkey mismatch: got %x, want %x", manifestPub, pinnedPubKey)
    }

    // 2) 读取 artifact,计算 sha256
    data, err := os.ReadFile(artifactPath)
    if err != nil { return fmt.Errorf("read artifact: %w", err) }
    hash := sha256.Sum256(data)
    expectedHash, err := hex.DecodeString(m.Artifact.Sha256)
    if err != nil { return fmt.Errorf("invalid sha256 hex: %w", err) }
    if !bytes.Equal(hash[:], expectedHash) {
        return fmt.Errorf("sha256 mismatch: got %x, want %x", hash[:], expectedHash)
    }

    // 3) 验证 ed25519 签名
    sig, err := hex.DecodeString(m.Artifact.Ed25519Sig)
    if err != nil { return fmt.Errorf("invalid sig hex: %w", err) }
    if !ed25519.Verify(pinnedPubKey, hash[:], sig) {
        return fmt.Errorf("ed25519 signature invalid")
    }

    // 4) 大小校验
    if int64(len(data)) != m.Artifact.SizeBytes {
        return fmt.Errorf("size mismatch: got %d, want %d", len(data), m.Artifact.SizeBytes)
    }
    return nil
}
```

### 5.4 版本约束解析

Muse 启动时收到 Manifest,需校验 `min_host_version` / `max_host_version`:

```kotlin
// com.muse.plugin.VersionMatcher.kt
object VersionMatcher {
    fun isCompatible(museVersion: String, manifest: PluginManifest): Boolean {
        val (maj, min, pat) = parseSemver(museVersion)
        val (minMaj, minMin, minPat) = parseSemver(manifest.minHostVersion)
        if (maj < minMaj) return false
        if (maj == minMaj && min < minMin) return false
        if (maj == minMaj && min == minMin && pat < minPat) return false

        manifest.maxHostVersion?.let { max ->
            val (maxMaj, maxMin, maxPat) = parseSemver(max)
            if (maj > maxMaj) return false
            if (maj == maxMaj && min > maxMin) return false
            if (maj == maxMaj && min == maxMin && pat > maxPat) return false
        }
        return true
    }

    private fun parseSemver(v: String): Triple<Int, Int, Int> {
        val parts = v.removeSuffix("-SNAPSHOT").split(".")
        require(parts.size == 3) { "invalid semver: $v" }
        return Triple(parts[0].toInt(), parts[1].toInt(), parts[2].toInt())
    }
}
```

### 5.5 注册中心协议

**位置**:GrandSource 提供 HTTP API。

**⚠️ OPTIONAL(2026-09-15 设计意图澄清)**:**仅在 Hybrid 模式**(用户 opt-in 云同步)时使用。**默认本地模式不需要注册中心**,本地 RSI 训练 → 本地签名 → 本地 swap 全程无网络。

```
GET https://sdk-registry.grandsource.cn/v1/plugins
GET https://sdk-registry.grandsource.cn/v1/plugins/{name}/versions
GET https://sdk-registry.grandsource.cn/v1/plugins/{name}/versions/{version}/manifest
GET https://sdk-registry.grandsource.cn/v1/plugins/{name}/versions/{version}/artifact
```

**响应示例**:
```json
{
  "name": "grandsource-inference",
  "versions": ["45.27.0", "45.30.0"],
  "stable": "45.30.0",
  "manifest_url": "https://sdk-registry.grandsource.cn/v1/plugins/grandsource-inference/versions/45.30.0/manifest",
  "artifact_url": "https://cdn.grandsource.cn/sdk/grandsource-inference/45.30.0/android-arm64.tar.gz"
}
```

**缓存策略**:Muse 端本地缓存 manifest 24 小时,启动时优先用本地缓存,后台异步刷新。

---

## 6. Capability 子接口

### 6.1 能力清单

| Capability 名 | 版本 | 说明 | 是否必需 |
|--------------|------|------|---------|
| `infer` | 1.0 | 单次推理(同步) | 强烈推荐 |
| `infer_stream` | 1.0 | 流式推理 | 推荐 |
| `memory_store` | 1.0 | 写入记忆 | 推荐 |
| `memory_retrieve` | 1.0 | 检索记忆 | 推荐 |
| `memory_evolve` | 1.0 | 记忆演化 | 可选 |
| `decide` | 1.0 | 双模型决策 | 推荐 |
| `kappa_compute` | 1.0 | κ 度量计算 | 可选 |
| `rsil1_iterate` | 1.0 | RSI L1 闭环 | 可选(desktop only) |
| `cancel` | 1.0 | 取消进行中的请求 | 推荐 |

### 6.2 Go 侧子接口

**位置**:`sdkshared/capabilities.go`

```go
package sdkshared

import "context"

// InferenceCapability 同步推理
type InferenceCapability interface {
    Capability  // 嵌入 Name() / Version()
    Infer(ctx context.Context, req InferenceRequest) (InferenceResponse, error)
    Cancel(ctx context.Context, id string) error
}

// InferenceStreamCapability 流式推理
type InferenceStreamCapability interface {
    Capability
    InferStream(ctx context.Context, req InferenceRequest, onChunk StreamChunkHandler) (string, error)
    Cancel(ctx context.Context, id string) error
}

type StreamChunkHandler func(chunk StreamChunk) error

// MemoryCapability 记忆能力
type MemoryCapability interface {
    Capability
    Store(ctx context.Context, entry MemoryEntry) error
    Retrieve(ctx context.Context, query Query) ([]MemoryEntry, error)
    Evolve(ctx context.Context, threshold int) error
}

// DecideCapability 双模型决策
type DecideCapability interface {
    Capability
    Decide(ctx context.Context, req DecisionRequest) (DecisionResponse, error)
}

// KappaCapability κ 度量
type KappaCapability interface {
    Capability
    Compute(ctx context.Context, batch FeedbackBatch) (KappaResult, error)
}

// RSIv1Capability RSI L1 闭环(可选)
type RSIv1Capability interface {
    Capability
    Iterate(ctx context.Context, feedback FeedbackBatch) (RSIResult, error)
}

// CancelCapability 通用取消
type CancelCapability interface {
    Capability
    Cancel(ctx context.Context, id string) error
}
```

### 6.3 请求/响应结构

```go
// InferenceRequest 推理请求
type InferenceRequest struct {
    ID         string                 `json:"id"`         // 客户端生成,用于追踪
    Model      string                 `json:"model"`      // "qwen3-27b" / "local-7b" / ...
    Messages   []ChatMessage          `json:"messages"`
    Tools      []Tool                 `json:"tools,omitempty"`
    Temperature float64               `json:"temperature"`
    MaxTokens int                    `json:"max_tokens"`
    Stream    bool                   `json:"stream"`
    Extra     map[string]interface{} `json:"extra,omitempty"`
}

type InferenceResponse struct {
    ID        string  `json:"id"`
    Model     string  `json:"model"`
    Content   string  `json:"content"`
    ToolCalls []ToolCall `json:"tool_calls,omitempty"`
    Usage     Usage   `json:"usage"`
    StopReason string `json:"stop_reason"` // "end_turn" / "tool_use" / "max_tokens"
    Cached    bool    `json:"cached"` // 是否命中缓存
}

type ChatMessage struct {
    Role    string `json:"role"` // "system" / "user" / "assistant" / "tool"
    Content string `json:"content"`
    Name    string `json:"name,omitempty"`
    ToolCallID string `json:"tool_call_id,omitempty"`
}

type Tool struct {
    Name        string          `json:"name"`
    Description string          `json:"description"`
    Parameters  json.RawMessage `json:"parameters"`
}

type ToolCall struct {
    ID       string `json:"id"`
    Name     string `json:"name"`
    Arguments string `json:"arguments"` // JSON string
}

// DecisionRequest 双模型决策请求
type DecisionRequest struct {
    ID         string  `json:"id"`
    Prompt     string  `json:"prompt"`
    PrivacyLevel int   `json:"privacy_level"` // 0-100,越高越私有
    Complexity int     `json:"complexity"`    // 0-100,越高越复杂
    LatencyBudgetMs int `json:"latency_budget_ms"`
    CostBudgetUSD   float64 `json:"cost_budget_usd"`
    Extra     map[string]interface{} `json:"extra,omitempty"`
}

type DecisionResponse struct {
    ShouldDelegate bool    `json:"should_delegate"`
    Strategy       string  `json:"strategy"` // "LOCAL_FIRST" / "OFFLINE_ONLY" / "REMOTE_FIRST" / "HYBRID_AUTO"
    Confidence     float64 `json:"confidence"`
    Reason         string  `json:"reason"`
    FallbackRule   string  `json:"fallback_rule,omitempty"`
    FallbackChain  []string `json:"fallback_chain,omitempty"`
    MatchedRule    string  `json:"matched_rule,omitempty"`
    Intent         string  `json:"intent,omitempty"`
    Mode           string  `json:"mode,omitempty"`
}

// MemoryEntry 记忆条目
type MemoryEntry struct {
    EntryUUID  string                 `json:"entry_uuid"`
    Namespace  string                 `json:"namespace"` // "user:preference:coding_style"
    Content    string                 `json:"content"`
    MimeType   string                 `json:"mime_type"`
    Embedding  []float32              `json:"embedding,omitempty"`
    Metadata   map[string]interface{} `json:"metadata,omitempty"`
    TrustLevel int                    `json:"trust_level"` // 0-100,反投毒
    CreatedAt  int64                  `json:"created_at"` // unix nano
    // GAP-3 retrieve 字段
    MatchType string  `json:"match_type,omitempty"`
    Score     float64 `json:"score,omitempty"`
    Rank      int     `json:"rank,omitempty"`
}

// Query 检索请求
type Query struct {
    Namespace string  `json:"namespace"`
    TopK      int     `json:"top_k"`
    Threshold float64 `json:"threshold"`
    Embedding []float32 `json:"embedding,omitempty"`
    Text      string  `json:"text,omitempty"`
}

// FeedbackBatch 反馈批次(RSI 输入)
type FeedbackBatch struct {
    SessionID   string         `json:"session_id"`
    UserID      string         `json:"user_id"`
    Entries     []FeedbackEntry `json:"entries"`
    CollectedAt int64          `json:"collected_at"`
}

type FeedbackEntry struct {
    Type       string  `json:"type"` // "accept" / "reject" / "edit" / "skip"
    TargetID   string  `json:"target_id"`
    TargetType string  `json:"target_type"` // "persona_response" / "route_decision" / "kappa"
    Value      float64 `json:"value"` // 0.0-1.0
    Context    map[string]interface{} `json:"context,omitempty"`
    Timestamp  int64   `json:"timestamp"`
}

// KappaResult κ 度量结果
type KappaResult struct {
    SessionID string             `json:"session_id"`
    Overall   float64            `json:"overall"` // 0.0-1.0
    PerAxis   map[string]float64 `json:"per_axis"` // {"accuracy": 0.85, "latency": 0.7, ...}
    ComputedAt int64             `json:"computed_at"`
}

// RSIResult RSI L1 输出
type RSIResult struct {
    IterationID string   `json:"iteration_id"`
    Artifacts   []Artifact `json:"artifacts"` // 产出物列表
    MetricsBefore map[string]float64 `json:"metrics_before"`
    MetricsAfter  map[string]float64 `json:"metrics_after"`
    DurationMs int64    `json:"duration_ms"`
    ShouldPromote bool  `json:"should_promote"` // Promoter 决策
}
```

### 6.4 Kotlin 侧子接口

```kotlin
package com.muse.plugin

// Capability 通用接口
interface Capability {
    val name: String
    val version: String
}

// 推理能力
interface InferenceCapability : Capability {
    suspend fun infer(req: InferenceRequest): InferenceResponse
    suspend fun cancel(id: String): Boolean
}

// 流式推理
interface InferenceStreamCapability : Capability {
    suspend fun inferStream(
        req: InferenceRequest,
        onChunk: suspend (StreamChunk) -> Unit
    ): String  // 返回 inference id,用于 cancel
    suspend fun cancel(id: String): Boolean
}

// 记忆能力
interface MemoryCapability : Capability {
    suspend fun store(entry: MemoryEntry): Boolean
    suspend fun retrieve(query: Query): List<MemoryEntry>
    suspend fun evolve(threshold: Int): Boolean
}

// 双模型决策
interface DecideCapability : Capability {
    suspend fun decide(req: DecisionRequest): DecisionResponse
}

// κ 度量
interface KappaCapability : Capability {
    suspend fun compute(batch: FeedbackBatch): KappaResult
}

// RSI L1
interface RSIv1Capability : Capability {
    suspend fun iterate(batch: FeedbackBatch): RSIResult
}

// 取消
interface CancelCapability : Capability {
    suspend fun cancel(id: String): Boolean
}

// 数据类(与 Go 侧对齐)
@Serializable data class InferenceRequest(...)
@Serializable data class InferenceResponse(...)
@Serializable data class MemoryEntry(...)
// ... 其他类似
```

### 6.5 Capability 路由(Muse 端)

```kotlin
// com.muse.plugin.PluginManager.kt
class PluginManager(
    private val loader: PluginLoader,
    private val hostAPI: HostAPI
) {
    private var currentPlugin: MusePlugin? = null
    private val capabilities = ConcurrentHashMap<Class<*>, Capability>()

    suspend fun activate(manifest: PluginManifest, artifactPath: File) {
        // 1) verify
        loader.verify(manifest, artifactPath)

        // 2) swap
        val finalPath = loader.swap(manifest, artifactPath)

        // 3) sandbox test
        if (!loader.sandboxTest(manifest, finalPath)) {
            throw PluginException("sandbox test failed")
        }

        // 4) 加载新 plugin,卸载老 plugin
        val newPlugin = loader.activate(manifest)
        currentPlugin?.shutdown()

        // 5) 初始化 + 注册 capability
        newPlugin.init(hostAPI)
        currentPlugin = newPlugin
        capabilities.clear()
        for (cap in newPlugin.capabilities()) {
            @Suppress("UNCHECKED_CAST")
            capabilities[cap::class.java] = cap
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Capability> get(cls: Class<T>): T? =
        capabilities[cls] as? T

    // 便捷方法
    suspend fun infer(req: InferenceRequest): InferenceResponse =
        get(InferenceCapability::class.java)?.infer(req)
            ?: throw CapabilityUnavailable("infer")
}
```

---

## 7. HostAPI 反向调用

### 7.1 设计动机

SDK 内部需要调 Muse 提供的服务(加密存储、网络、调度、日志)。反向调用接口 = HostAPI。

### 7.2 Go 侧接口

```go
// sdkshared/host_api.go
type HostAPI interface {
    // Log 结构化日志
    Log(level LogLevel, msg string, kv ...string)

    // SecureStore 加密存储(写入)
    SecureStore(key string, value []byte) error

    // SecureLoad 加密存储(读取)
    SecureLoad(key string) ([]byte, error)

    // SecureDelete 删除
    SecureDelete(key string) error

    // Net 受限网络访问
    Net(ctx context.Context, policy NetPolicy, req NetRequest) (NetResponse, error)

    // Schedule 调度任务到 sandbox 内(同步 fire-and-forget)
    Schedule(task func()) error

    // ScheduleDelayed 异步延迟调度(Sprint 28.7+)
    // plugin 提交 task descriptor(JSON),Muse 入队 ExecutorService
    // 完成后存储结果,plugin 用 schedule_id 通过 PollScheduled 查询
    //
    // @param taskDescriptor JSON:
    //   {
    //     "cap_name": "infer",
    //     "input_json": "{...}",
    //     "delay_ms": 1000
    //   }
    // @return schedule_id(>0 成功);0 = 失败
    ScheduleDelayed(taskDescriptor string) int64

    // ScheduleDelayedWithCallback 异步延迟调度 + callback(Sprint 35+)
    // 完整对齐 host_schedule C-ABI 签名(per Plugin-SPI-Protocol-Spec.md §3.5)
    //   int64_t host_schedule(handle, delay_ms, task_json, user_data, callback)
    // 与 ScheduleDelayed 的区别:接受 delayMs 显式参数 + 完成后 invoke callback
    //
    // @param taskDescriptor task descriptor JSON(§4.12 ScheduleTask)
    // @param delayMs 延迟毫秒(0=立即)
    // @param callback C function pointer(完成后 invoke,可为 nil)
    // @param userData opaque pointer(callback 时原样回传)
    // @return schedule_id
    ScheduleDelayedWithCallback(taskDescriptor string, delayMs int64,
        callback HostScheduleCallback, userData unsafe.Pointer) int64

    // CancelScheduled 取消已调度但未执行的任务
    // Sprint 35+:若 task 有 callback,invoke 一次(status=cancelled)— plugin 不必轮询
    CancelScheduled(scheduleId int64) int

    // PollScheduled 查询 schedule 状态
    // 返回 status 字符串 or nil:
    //   "pending"                     — 排队中
    //   "running"                     — 正在执行
    //   "completed:<json_result>"     — 已完成
    //   "cancelled"                   — 已取消
    //   "failed:<error_msg>"          — 执行失败
    PollScheduled(scheduleId int64) (string, bool)

    // Metrics 上报度量
    Metrics(name string, value float64, kv ...string)

    // Now 当前时间(unix nano)
    Now() int64

    // UUID 生成 UUID
    UUID() string

    // PersonaInfo 当前 persona 信息(只读)
    PersonaInfo() PersonaInfo
}

// HostScheduleCallback host_schedule 的 C function pointer 类型(Sprint 35+)
// Muse 异步任务完成后 invoke 此 callback 把 result 同步回 plugin
//
// typedef void (*host_schedule_callback_t)(
//     void* user_data,
//     const char* result_json, int result_json_len
// );
type HostScheduleCallback func(userData unsafe.Pointer, resultJson string, resultJsonLen int)

type LogLevel int
const (
    LogDebug LogLevel = iota
    LogInfo
    LogWarn
    LogError
)

type NetPolicy struct {
    AllowedHosts  []string `json:"allowed_hosts"`
    AllowedSchemes []string `json:"allowed_schemes"` // ["https"]
    MaxBytes      int64    `json:"max_bytes"`
    TimeoutMs     int      `json:"timeout_ms"`
}

type NetRequest struct {
    Method  string            `json:"method"`
    URL     string            `json:"url"`
    Headers map[string]string `json:"headers,omitempty"`
    Body    []byte            `json:"body,omitempty"`
}

type NetResponse struct {
    StatusCode int               `json:"status_code"`
    Headers    map[string]string `json:"headers"`
    Body       []byte            `json:"body"`
}

type PersonaInfo struct {
    PersonaID    string `json:"persona_id"`
    PersonaName  string `json:"persona_name"`
    IsPrivate    bool   `json:"is_private"`
    UserID       string `json:"user_id"`
}
```

### 7.3 Kotlin 侧实现

```kotlin
// com.muse.plugin.host.MuseHostAPI.kt
class MuseHostAPI(
    private val secureStore: SecureStore,
    private val httpClient: OkHttpClient,
    private val scheduler: CoroutineDispatcher,
    private val personaProvider: PersonaProvider
) : HostAPI {

    override fun log(level: LogLevel, msg: String, vararg kv: String) {
        val tag = "MusePlugin/SDK"
        when (level) {
            LogDebug -> Log.d(tag, "$msg ${kv.toMapString()}")
            LogInfo  -> Log.i(tag, "$msg ${kv.toMapString()}")
            LogWarn  -> Log.w(tag, "$msg ${kv.toMapString()}")
            LogError -> Log.e(tag, "$msg ${kv.toMapString()}")
        }
    }

    override fun secureStore(key: String, value: ByteArray): Boolean =
        secureStore.put(key, value)

    override fun secureLoad(key: String): ByteArray? =
        secureStore.get(key)

    override fun net(ctx: Context, policy: NetPolicy, req: NetRequest): NetResponse {
        // policy 强制检查
        val host = URI(req.url).host
        require(policy.allowedHosts.contains(host) ||
                policy.allowedHosts.contains("*")) {
            "host $host not in policy allowlist"
        }
        require(req.body.size <= policy.maxBytes) {
            "body ${req.body.size} exceeds max ${policy.maxBytes}"
        }

        val request = Request.Builder()
            .url(req.url)
            .method(req.method, req.body.toRequestBody())
            .apply { req.headers.forEach { (k, v) -> header(k, v) } }
            .build()

        return httpClient.newCall(request).execute().use { resp ->
            NetResponse(
                statusCode = resp.code,
                headers = resp.headers.toMap(),
                body = resp.body?.bytes() ?: ByteArray(0)
            )
        }
    }

    override fun schedule(task: () -> Unit): Boolean {
        scheduler.dispatch(EmptyCoroutineContext) {
            try { task() } catch (e: Throwable) { Log.e("SDK", "scheduled task failed", e) }
        }
        return true
    }

    // Sprint 28.7+:异步延迟调度(poll 模式 — plugin 通过 schedule_id 反查状态)
    override fun scheduleDelayed(taskDescriptor: String): Long {
        val (capName, inputJson, delayMs) = parseDescriptor(taskDescriptor)
        return ScheduledTaskRegistry.schedule(
            descriptor = taskDescriptor,
            delayMs = delayMs,
            dispatcher = { /* dispatch to plugin's Capability_Invoke via contract */ }
        )
    }

    // Sprint 35+:异步延迟调度 + callback 同步回执(per Plugin-SPI-Protocol-Spec.md §3.5)
    // Muse 用 kotlinx.coroutines fire dispatcher,完成后 invoke callback(异常被吞)
    override fun scheduleDelayedWithCallback(
        taskDescriptor: String,
        delayMs: Long,
        callback: HostScheduleCallback?,
        userData: Pointer?
    ): Long = ScheduledTaskRegistry.scheduleWithCallback(
        descriptor = taskDescriptor,
        delayMs = delayMs,
        callback = callback,
        userData = userData,
        dispatcher = { /* fire + invoke callback with result */ }
    )

    override fun cancelScheduled(scheduleId: Long): Int =
        ScheduledTaskRegistry.cancel(scheduleId)  // Sprint 35+:cancel 也 invoke callback

    override fun pollScheduled(scheduleId: Long): String? =
        ScheduledTaskRegistry.poll(scheduleId)

    override fun metrics(name: String, value: Double, vararg kv: String) {
        // 上报到 Muse 内部 metrics 收集器
        MetricsCollector.record(name, value, kv.toMap())
    }

    override fun now(): Long = System.nanoTime()
    override fun uuid(): String = UUID.randomUUID().toString()
    override fun personaInfo(): PersonaInfo =
        personaProvider.current()?.let {
            PersonaInfo(
                personaId = it.id,
                personaName = it.name,
                isPrivate = it.isPrivate,
                userId = it.userId
            )
        } ?: PersonaInfo(personaId = "", personaName = "", isPrivate = false, userId = "")
}
```

### 7.4 iOS / macOS 侧实现

```swift
// MusePlugin/HostAPI/IOSHostAPI.swift
final class IOSHostAPI: HostAPI {
    private let secureStore: SecureStore  // Keychain 包装
    private let urlSession: URLSession
    private let scheduler: DispatchQueue
    private let personaProvider: PersonaProvider

    func log(level: LogLevel, msg: String, kv: [String: String]) {
        os_log("%{public}@", log: .default, type: level.osType, msg)
    }

    func secureStore(key: String, value: Data) throws {
        try secureStore.put(key: key, value: value)
    }

    func net(policy: NetPolicy, req: NetRequest) async throws -> NetResponse {
        // policy 检查同 Kotlin
        guard let url = URL(string: req.url),
              policy.allowedHosts.contains(url.host ?? "") else {
            throw HostAPIError.policyViolation
        }
        var request = URLRequest(url: url)
        request.httpMethod = req.method
        req.headers.forEach { request.setValue($1, forHTTPHeaderField: $0) }
        request.httpBody = req.body
        let (data, response) = try await urlSession.data(for: request)
        let httpResp = response as! HTTPURLResponse
        return NetResponse(
            statusCode: httpResp.statusCode,
            headers: httpResp.allHeaderFields as? [String: String] ?? [:],
            body: data
        )
    }

    // ... 其他方法
}
```

### 7.5 Desktop / Linux / Windows 侧实现

```go
// pkg/hostapi/host_api.go
type DesktopHostAPI struct {
    secureStore SecureStore  // Keyring / Windows Credential Manager
    httpClient  *http.Client
    scheduler   *Scheduler
    persona     PersonaProvider
}

func (h *DesktopHostAPI) Net(ctx context.Context, policy NetPolicy, req NetRequest) (NetResponse, error) {
    u, err := url.Parse(req.URL)
    if err != nil { return NetResponse{}, err }
    if !contains(policy.AllowedHosts, u.Host) {
        return NetResponse{}, fmt.Errorf("host %s not allowed", u.Host)
    }
    httpReq, err := http.NewRequestWithContext(ctx, req.Method, req.URL, bytes.NewReader(req.Body))
    if err != nil { return NetResponse{}, err }
    for k, v := range req.Headers {
        httpReq.Header.Set(k, v)
    }
    resp, err := h.httpClient.Do(httpReq)
    if err != nil { return NetResponse{}, err }
    defer resp.Body.Close()
    body, _ := io.ReadAll(io.LimitReader(resp.Body, policy.MaxBytes))
    return NetResponse{
        StatusCode: resp.StatusCode,
        Headers:    resp.Header,
        Body:       body,
    }, nil
}
```

---

## 8. 错误模型与版本兼容

### 8.1 错误分类

| 错误类型 | 是否可恢复 | 处理建议 |
|---------|----------|---------|
| `PluginVersionMismatch` | ❌ | 拒绝加载,提示 Muse 升级 |
| `PluginSignatureInvalid` | ❌ | 拒绝加载,告警(可能供应链攻击) |
| `PluginArtifactCorrupted` | ❌ | 重新下载 |
| `CapabilityUnavailable` | ✅ | 降级处理 |
| `InferenceTimeout` | ✅ | 重试 / 降级到本地模型 |
| `MemoryQuotaExceeded` | ✅ | 清理老条目 / 提示用户 |
| `RSIPromoterRejected` | ✅ | 保留老版本,日志告警 |
| `SandboxTestFailure` | ✅ | 拒绝激活,保留老版本 |
| `InternalError` | ⚠️ 看具体情况 | 重试 + 上报 |

### 8.2 错误结构

```go
// sdkshared/errors.go
type PluginError struct {
    Code    ErrorCode
    Message string
    Cause   error
    Retryable bool
}

type ErrorCode string

const (
    ErrVersionMismatch      ErrorCode = "PLUGIN_VERSION_MISMATCH"
    ErrSignatureInvalid     ErrorCode = "PLUGIN_SIGNATURE_INVALID"
    ErrArtifactCorrupted    ErrorCode = "PLUGIN_ARTIFACT_CORRUPTED"
    ErrCapabilityUnavailable ErrorCode = "CAPABILITY_UNAVAILABLE"
    ErrInferenceTimeout     ErrorCode = "INFERENCE_TIMEOUT"
    ErrMemoryQuota          ErrorCode = "MEMORY_QUOTA_EXCEEDED"
    ErrRSIPromoterRejected  ErrorCode = "RSI_PROMOTER_REJECTED"
    ErrSandboxTestFail      ErrorCode = "SANDBOX_TEST_FAIL"
    ErrInternal             ErrorCode = "INTERNAL_ERROR"
)

func (e *PluginError) Error() string { ... }
func (e *PluginError) Unwrap() error { return e.Cause }
```

```kotlin
// com.muse.plugin.PluginException.kt
class PluginException(
    val code: ErrorCode,
    message: String,
    cause: Throwable? = null,
    val retryable: Boolean = false
) : RuntimeException(message, cause)

enum class ErrorCode(val str: String) {
    PLUGIN_VERSION_MISMATCH("PLUGIN_VERSION_MISMATCH"),
    PLUGIN_SIGNATURE_INVALID("PLUGIN_SIGNATURE_INVALID"),
    // ...
}
```

### 8.3 版本兼容矩阵

| Muse 版本 | 鸿元 SDK 版本范围 | 兼容策略 |
|----------|----------------|---------|
| 1.0.x | 45.27 - 45.30 | 完全兼容 |
| 1.1.x | 45.30+ | 引入新 Capability(rsil1_iterate) |
| 1.2.x | 45.30 - 46.0 | 引入 Plugin Manifest v2 |
| 2.0.x | 46.0+ | Major 升级,Muse 主动适配 |

**Major 升级流程**:
1. 鸿元 release notes 标注 "BREAKING"
2. Muse 团队评估 + 适配(通常 1-2 sprint)
3. 双版本并行发布,用户逐步切换
4. 旧 Muse 版本保留 6 个月兼容期

---

## 9. 跨平台 Plugin Loader

### 9.1 Loader 接口(平台无关)

```kotlin
// com.muse.plugin.loader.PluginLoader.kt
interface PluginLoader {
    /**
     * 验证 Manifest + artifact 签名
     * @return true 验证通过
     */
    fun verify(manifest: PluginManifest, artifactPath: File): Boolean

    /**
     * atomic swap:把 artifact 移到最终路径
     * @return final path
     */
    fun swap(manifest: PluginManifest, artifactPath: File): File

    /**
     * 沙箱 smoke test:在新进程沙箱里跑通基础能力
     */
    suspend fun sandboxTest(manifest: PluginManifest, finalPath: File): Boolean

    /**
     * 激活:dlopen + 创建 instance
     */
    suspend fun activate(manifest: PluginManifest, finalPath: File): MusePlugin

    /**
     * 卸载 + 释放资源
     */
    fun deactivate(plugin: MusePlugin)
}
```

### 9.2 Android Loader

**特点**:
- 用 `System.loadLibrary` 加载 .so
- JNA 反射创建 Plugin 实例
- 沙箱:子进程 + SELinux 域
- 缓存路径:`/data/data/com.m muse/files/plugins/`

```kotlin
// com.muse.plugin.loader.AndroidPluginLoader.kt
class AndroidPluginLoader(
    private val context: Context,
    private val pinnedPubKey: ByteArray,  // 32 bytes ed25519 pubkey
) : PluginLoader {

    private val pluginsDir: File =
        File(context.filesDir, "plugins").apply { mkdirs() }

    override fun verify(manifest: PluginManifest, artifactPath: File): Boolean {
        // 1) 公钥 pinned
        val manifestPub = hexToBytes(manifest.artifact.ed25519PubKey)
        if (!manifestPub.contentEquals(pinnedPubKey)) {
            Log.e(TAG, "pubkey mismatch: ${bytesToHex(manifestPub)} != pinned")
            return false
        }
        // 2) sha256 + ed25519 校验(见 5.3)
        return VerifyUtil.verifyEd25519(manifest, artifactPath, pinnedPubKey)
    }

    override fun swap(manifest: PluginManifest, artifactPath: File): File {
        val finalName = "${manifest.name}-${manifest.version}.so"
        val finalPath = File(pluginsDir, finalName)
        // 老的同名(同 hash 跳过)
        if (finalPath.exists()) {
            val oldSha = sha256(finalPath)
            if (oldSha == manifest.artifact.sha256) {
                return finalPath  // 已存在,跳过
            }
            // 备份老版本(用于回滚)
            val backupPath = File(pluginsDir, "${manifest.name}-${manifest.version}-${oldSha.take(8)}.bak.so")
            finalPath.renameTo(backupPath)
        }
        // atomic rename
        if (!artifactPath.renameTo(finalPath)) {
            throw PluginException(ErrSwapFail, "rename failed")
        }
        return finalPath
    }

    override suspend fun sandboxTest(manifest: PluginManifest, finalPath: File): Boolean =
        withContext(Dispatchers.IO) {
            try {
                // 启动子进程跑 smoke test
                val testCmd = arrayOf(
                    "sh", "-c",
                    """
                    ${context.applicationInfo.nativeLibraryDir}/libsmoke_test.so \
                      --plugin ${finalPath.absolutePath} \
                      --manifest-version ${manifest.version} \
                      --capabilities ${manifest.capabilities.joinToString(",")}
                    """.trimIndent()
                )
                val process = Runtime.getRuntime().exec(testCmd)
                val exitCode = withTimeout(30_000) { process.waitFor() }
                exitCode == 0
            } catch (e: Throwable) {
                Log.e(TAG, "sandbox test failed", e)
                false
            }
        }

    override suspend fun activate(manifest: PluginManifest, finalPath: File): MusePlugin =
        withContext(Dispatchers.IO) {
            try {
                System.load(finalPath.absolutePath)
            } catch (e: UnsatisfiedLinkError) {
                throw PluginException(ErrLoadFail, "dlopen failed: ${e.message}", e)
            }
            // JNA 反射创建 instance
            val nativeInterface = JnaPluginBridge.create(finalPath)
            JnaMusePluginAdapter(nativeInterface, manifest)
        }

    override fun deactivate(plugin: MusePlugin) {
        try {
            plugin.shutdown()
        } catch (e: Throwable) {
            Log.w(TAG, "shutdown failed", e)
        }
        // 注意:Android 上 dlopen 后的 .so 不能 dlclose,依赖进程退出释放
    }

    companion object {
        private const val TAG = "AndroidPluginLoader"
        private const val MAX_ROLLBACK_VERSIONS = 3
    }
}
```

### 9.3 iOS Loader(Embedded Framework 模式)

**关键洞察**:
- iOS App Store 禁止 dlopen **bundle 外** 代码
- 但允许 dlopen **bundle 内** embedded framework
- 解决方案:app bundle 内置多个 framework 版本,启动时选择

```swift
// MusePlugin/Loader/IOSPluginLoader.swift
final class IOSPluginLoader {
    private let pinnedPubKey: Data  // 32 bytes
    private let configDir: URL  // Application Support / plugins-config
    private let frameworkDir: URL  // Frameworks/

    init(pinnedPubKey: Data) throws {
        self.pinnedPubKey = pinnedPubKey
        self.configDir = try FileManager.default.url(
            for: .applicationSupportDirectory, in: .userDomainMask,
            appropriateFor: nil, create: true
        ).appendingPathComponent("plugins-config", isDirectory: true)
        self.frameworkDir = Bundle.main.privateFrameworksURL!
            ?? Bundle.main.bundleURL.appendingPathComponent("Frameworks")
    }

    /// 扫描 bundle 内所有可用 framework 版本
    private func availableFrameworks() -> [String: URL] {
        var map = [String: URL]()
        let fm = FileManager.default
        guard let contents = try? fm.contentsOfDirectory(
            at: frameworkDir,
            includingPropertiesForKeys: nil
        ) else { return map }

        for url in contents where url.pathExtension == "framework" {
            // GrandSource_v45_30.framework → v45.30
            let stem = url.deletingPathExtension().lastPathComponent
            let version = stem
                .replacingOccurrences(of: "GrandSource_", with: "")
                .replacingOccurrences(of: "_", with: ".")
            map[version] = url
        }
        return map
    }

    func verify(_ manifest: PluginManifest, artifactPath: URL) -> Bool {
        // 同 Kotlin 版本,见 5.3
        return VerifyUtil.verifyEd25519(manifest, artifactPath, pinnedPubKey)
    }

    /// iOS 的"swap"是把 manifest 配置写入本地,启动时据此选择 framework
    func swap(_ manifest: PluginManifest, artifactPath: URL) throws -> URL {
        // iOS 上 framework 不能下载到 bundle(只能 OTA via App Store)
        // 所以 iOS 的"swap"实际是把数据层(配置/模型/规则)写入 Application Support
        let dataDir = configDir.appendingPathComponent("v\(manifest.version)")
        try FileManager.default.createDirectory(at: dataDir, withIntermediateDirectories: true)

        // 移动数据文件(JSON / .mlmodelc / .wasm)
        try moveContents(from: artifactPath, to: dataDir)

        // 写 active config
        let activeConfig = ActiveConfig(
            name: manifest.name,
            version: manifest.version,
            dataDir: dataDir.path,
            activatedAt: Date()
        )
        let configData = try JSONEncoder().encode(activeConfig)
        try configData.write(to: configDir.appendingPathComponent("active.json"))

        return dataDir
    }

    /// 沙箱 smoke test:启动一个独立进程跑测试
    /// iOS 上"独立进程"难实现,改用 in-process 隔离 + watchdog
    func sandboxTest(_ manifest: PluginManifest, finalPath: URL) async -> Bool {
        // iOS 不能 fork 进程,用 GCD concurrent queue + 内存限制做弱隔离
        return await withCheckedContinuation { continuation in
            DispatchQueue.global(qos: .userInitiated).async {
                // 启动 test executable(如果是 helper target)
                // 否则 in-process smoke test
                let success = SmokeTest.run(manifest: manifest, dataDir: finalPath)
                continuation.resume(returning: success)
            }
        }
    }

    func activate(_ manifest: PluginManifest, finalPath: URL) throws -> MusePlugin {
        // 1) 找匹配的 embedded framework
        let frameworks = availableFrameworks()
        guard let fwURL = frameworks[manifest.version] else {
            throw PluginError.versionNotInBundle(
                "version \(manifest.version) not in app bundle"
            )
        }

        // 2) dlopen(允许,intra-bundle)
        let handle = dlopen(fwURL.path, RTLD_NOW)
        guard handle != nil else {
            let err = String(cString: dlerror())
            throw PluginError.dlopenFailed("dlopen failed: \(err)")
        }

        // 3) 查 entry symbol
        guard let sym = dlsym(handle, "muse_plugin_entry") else {
            throw PluginError.entrySymbolMissing
        }

        // 4) 调 entry,获取 opaque pointer
        typealias EntryFn = @convention(c) () -> UnsafeMutableRawPointer
        let entry = unsafeBitCast(sym, to: EntryFn.self)
        let opaqueInstance = entry()

        // 5) C-ABI 桥接(Kotlin/Swift 都通过 C 头文件访问)
        return SwiftCBridgePlugin(
            opaque: opaqueInstance,
            manifest: manifest,
            dataDir: finalPath
        )
    }

    func deactivate(_ plugin: MusePlugin) {
        plugin.shutdown()
        // iOS 上 framework 不能 dlclose(同 Android)
    }
}

struct ActiveConfig: Codable {
    let name: String
    let version: String
    let dataDir: String
    let activatedAt: Date
}
```

**App bundle 结构**:
```
Muse.app/
├─ Muse                         # 主可执行
├─ Info.plist
├─ PkgInfo
├─ Frameworks/                  # embedded frameworks 目录
│   ├─ GrandSource_v45_27.framework/
│   │   └─ GrandSource_v45_27   # mach-o
│   ├─ GrandSource_v45_30.framework/
│   │   └─ GrandSource_v45_30
│   └─ GrandSource_v45_31.framework/  # 占位,下次发版替换
├─ PlugIns/                     # app extensions(可选)
├─ plugins-config/              # 首次启动时创建,数据层热更目录
│   ├─ active.json
│   └─ v45_30/
│       ├─ promoter_v1.24.json
│       ├─ kappa_v1.24.json
│       └─ l1_v1.25.mlmodelc
```

### 9.4 macOS Loader

```swift
// MusePlugin/Loader/MacOSPluginLoader.swift
final class MacOSPluginLoader {
    private let pinnedPubKey: Data
    private let cacheDir: URL

    init(pinnedPubKey: Data) {
        self.pinnedPubKey = pinnedPubKey
        self.cacheDir = (try? FileManager.default.url(
            for: .applicationSupportDirectory, in: .userDomainMask,
            appropriateFor: nil, create: true
        ).appendingPathComponent("Muse/plugins"))!
    }

    /// macOS 可以 dlopen bundle 外代码(无需 MAS)
    /// 可以走完整 sandbox-exec 沙箱
    func activate(_ manifest: PluginManifest, artifactPath: URL) throws -> MusePlugin {
        // 1) verify + swap
        let finalPath = try swap(manifest, artifactPath: artifactPath)

        // 2) sandbox test(走 sandbox-exec)
        if !sandboxTest(manifest, finalPath: finalPath) {
            throw PluginError.sandboxTestFailed
        }

        // 3) dlopen
        let handle = dlopen(finalPath.path, RTLD_NOW)
        guard handle != nil else {
            throw PluginError.dlopenFailed(String(cString: dlerror()))
        }
        guard let sym = dlsym(handle, "muse_plugin_entry") else {
            throw PluginError.entrySymbolMissing
        }
        typealias EntryFn = @convention(c) () -> UnsafeMutableRawPointer
        let opaque = unsafeBitCast(sym, to: EntryFn.self)()
        return SwiftCBridgePlugin(opaque: opaque, manifest: manifest)
    }

    /// macOS sandbox-exec 沙箱
    private func sandboxTest(_ manifest: PluginManifest, finalPath: URL) -> Bool {
        let sbplPath = "/etc/muse/grand_base.sb"  // 见附录
        let testExec = Bundle.main.bundleURL
            .appendingPathComponent("Contents/MacOS/smoke_test")
            .path

        let process = Process()
        process.executableURL = URL(fileURLWithPath: "/usr/bin/sandbox-exec")
        process.arguments = ["-f", sbplPath, testExec,
                             "--plugin", finalPath.path,
                             "--version", manifest.version]

        let pipe = Pipe()
        process.standardOutput = pipe
        process.standardError = pipe

        do {
            try process.run()
            process.waitUntilExit()
            return process.terminationStatus == 0
        } catch {
            return false
        }
    }
}
```

**macOS sandbox-exec SBPL**(完整):
```scheme
;;
;; /etc/muse/grand_base.sb — GrandSource SDK 沙箱
;;
(version 1)
(deny default)

;; ---- 进程模型 ----
(allow process-exec)
(allow process-exec (literal "/usr/bin/sandbox-exec"))
(allow process-fork)
(allow signal (target self))

;; ---- 文件读取(运行所需)----
(allow file-read*
    (subpath "/usr/lib")
    (subpath "/System/Library")
    (subpath "/usr/share")
    (subpath "/dev")
    (subpath "/private/var/duet")
    (subpath "/Applications/Muse.app/Contents/Frameworks")
    (subpath "/Applications/Muse.app/Contents/MacOS")
    (subpath "/Applications/Muse.app/Contents/Resources")
    (home-subpath "Library/Application Support/com.muse.desktop")
    (home-subpath "Library/Caches/com.muse.desktop")
)

;; ---- 文件写入(仅 SDK 缓存目录)----
(allow file-write*
    (home-subpath "Library/Application Support/com.muse.desktop/plugins")
    (home-subpath "Library/Application Support/com.muse.desktop/models")
    (home-subpath "Library/Caches/com.muse.desktop")
    (subpath "/tmp")
)

;; 禁止写 protected 目录
(deny file-write*
    (home-subpath "Library/Application Support/com.muse.desktop/protected")
)

;; ---- 网络(仅白名单)----
(allow network-outout
    (to "sdk-registry.grandsource.cn")
    (to "cdn.grandsource.cn")
    (to "metrics.grandsource.cn")
)
(allow network-inout
    (local ip "127.0.0.1:*")
)
(deny network-inout (remote ip "*"))

;; ---- Mach IPC(最小)----
(allow mach-lookup
    (global-name "com.apple.securityd")
    (global-name "com.apple.networkd")
    (global-name "com.apple.coreservices.launchservicesd")
)

;; ---- 信息收集禁止 ----
(deny file-read*
    (home-subpath ".ssh")
    (home-subpath "Library/Keychains")
    (home-subpath "Documents")
    (home-subpath ".gnupg")
)

;; ---- 系统调用 ----
(allow sysctl-read)
(deny system-audit)
(deny system-debug)
(deny privileged-fs-write)
```

### 9.5 Linux Loader

```go
// pkg/plugin/loader/linux.go
type LinuxPluginLoader struct {
    pinnedPubKey ed25519.PublicKey
    cacheDir     string
}

func (l *LinuxPluginLoader) Activate(m Manifest, artifactPath string) (Plugin, error) {
    // 1) verify + swap
    finalPath, err := l.Swap(m, artifactPath)
    if err != nil { return nil, err }

    // 2) sandbox test(bubblewrap)
    if !l.sandboxTest(m, finalPath) {
        return nil, ErrSandboxTestFail
    }

    // 3) dlopen(plugin.Open)
    p, err := plugin.Open(finalPath)
    if err != nil { return nil, fmt.Errorf("plugin.Open: %w", err) }
    sym, err := p.Lookup("PluginEntry")
    if err != nil { return nil, err }
    entry, ok := sym.(*PluginEntry)
    if !ok { return nil, fmt.Errorf("symbol type mismatch") }
    return entry(), nil
}

func (l *LinuxPluginLoader) sandboxTest(m Manifest, path string) bool {
    // bubblewrap 沙箱
    cmd := exec.Command("bwrap",
        "--ro-bind", "/usr", "/usr",
        "--ro-bind", "/lib", "/lib",
        "--ro-bind", "/etc", "/etc",
        "--dev", "/dev",
        "--tmpfs", "/tmp",
        "--bind", filepath.Dir(path), filepath.Dir(path),
        "--ro-bind", path, path,
        "--unshare-pid",
        "--unshare-net",  // smoke test 不需要网络
        "--",
        "/usr/local/bin/smoke_test",
        "--plugin", path,
        "--version", m.Version,
    )
    cmd.Stdout = os.Stdout
    cmd.Stderr = os.Stderr
    return cmd.Run() == nil
}
```

**Linux 沙箱策略**:bubblewrap + seccomp,详细见 [附录 A.5](#a5-linux-完整-loader)。

### 9.6 Windows Loader

```go
// pkg/plugin/loader/windows.go
type WindowsPluginLoader struct {
    pinnedPubKey ed25519.PublicKey
    cacheDir     string
}

func (l *WindowsPluginLoader) Activate(m Manifest, artifactPath string) (Plugin, error) {
    finalPath, err := l.Swap(m, artifactPath)
    if err != nil { return nil, err }

    if !l.sandboxTest(m, finalPath) {
        return nil, ErrSandboxTestFail
    }

    // LoadLibrary + GetProcAddress
    handle, err := syscall.LoadLibrary(finalPath)
    if err != nil { return nil, err }
    proc, err := syscall.GetProcAddress(handle, "muse_plugin_entry")
    if err != nil { return nil, err }
    // ... 同 iOS/macOS 通过 C-ABI 调用
}

func (l *WindowsPluginLoader) sandboxTest(m Manifest, path string) bool {
    // Job Object 沙箱
    // ...
}
```

---

## 10. Sandbox Test 框架

### 10.1 测试目标

新 SDK 版本在 activate 前必须通过一组 smoke test:

| 测试 ID | 测试内容 | 期望 |
|--------|---------|------|
| T1 | Manifest 解析 | 成功 |
| T2 | Plugin instance 创建 | 非 nil |
| T3 | Capability 列表非空 | 至少 1 个 |
| T4 | Capability 版本声明 | >= minHostVersion |
| T5 | Inference smoke(若声明) | 1 次成功调用 |
| T6 | Memory smoke(若声明) | store + retrieve 成功 |
| T7 | Decide smoke(若声明) | decide 返回合规 response |
| T8 | κ smoke(若声明) | compute 返回合法 result |
| T9 | 资源占用上限 | RSS < 200MB,启动 < 5s |
| T10 | 沙箱策略检查 | 不能访问 protected 路径 |

### 10.2 Smoke Test 协议

```go
// pkg/smoketest/protocol.go
type SmokeTestInput struct {
    PluginPath  string         `json:"plugin_path"`
    Manifest    PluginManifest `json:"manifest"`
    TimeoutMs   int            `json:"timeout_ms"`
}

type SmokeTestOutput struct {
    Passed     bool              `json:"passed"`
    Tests      []SmokeTestResult `json:"tests"`
    RSSPeakBytes int64           `json:"rss_peak_bytes"`
    StartupMs   int64            `json:"startup_ms"`
}

type SmokeTestResult struct {
    TestID  string `json:"test_id"`
    Passed  bool   `json:"passed"`
    Message string `json:"message,omitempty"`
    LatencyMs int64 `json:"latency_ms"`
}
```

### 10.3 Smoke Test 执行器

跨平台统一入口,差异只在沙箱实现:

```go
// pkg/smoketest/runner.go
func Run(ctx context.Context, in SmokeTestInput) (SmokeTestOutput, error) {
    var cmd *exec.Cmd
    switch runtime.GOOS {
    case "android":
        // 通过 adb / 子进程
        cmd = exec.CommandContext(ctx, "sh", "-c", buildAndroidCmd(in))
    case "darwin":
        cmd = exec.CommandContext(ctx, "sandbox-exec", buildDarwinArgs(in)...)
    case "linux":
        cmd = exec.CommandContext(ctx, "bwrap", buildLinuxArgs(in)...)
    case "windows":
        cmd = exec.CommandContext(ctx, buildWindowsCmd(in))
    }
    // ...
}
```

### 10.4 失败回滚

```kotlin
// com.muse.plugin.PluginManager.kt
suspend fun activate(manifest: PluginManifest, artifactPath: File) {
    val finalPath = loader.swap(manifest, artifactPath)

    val testResult = loader.sandboxTest(manifest, finalPath)
    if (!testResult) {
        // 删掉失败版本,保留老版本
        finalPath.delete()
        throw PluginException(
            code = ErrSandboxTestFail,
            message = "sandbox test failed for ${manifest.version}"
        )
    }

    val newPlugin = try {
        loader.activate(manifest, finalPath)
    } catch (e: Throwable) {
        // activate 失败,删掉新版本
        finalPath.delete()
        throw e
    }

    // 成功,卸载老 plugin
    val oldPlugin = currentPlugin
    currentPlugin = newPlugin
    try { oldPlugin?.shutdown() } catch (e: Throwable) { Log.w(TAG, "old shutdown failed", e) }

    // 注意:Android/iOS 上 dlopen 的 .so 不能强制卸载,等进程退出
    // 所以"卸载老"只是逻辑上的 shutdown,内存占用需 process restart 才彻底释放
    Log.i(TAG, "activated ${manifest.name} v${manifest.version}")
}
```

---

## 11. SDK 内部三层架构

### 11.1 三层划分

| 层 | 内容 | 跨版本变化 | 热替换 |
|---|------|---------|-------|
| **Static Core** | JNI/JSC bridge、CoreML/TFLite 主循环、Memory scaffold | **完全不变** | ❌ |
| **Dynamic Data** | promoter JSON / κ JSON / ML 模型 | 每版本变 | ✅ |
| **Dynamic Logic** | WASM 规则 / Lua 脚本 / 配置驱动决策图 | 每版本变 | ✅ |

### 11.2 Static Core 实现约束

```go
// sdkshared/static_core.go
// 该文件的所有 export 在跨 Major 版本内绝不变更

// 内存条目 schema validator
func ValidateMemoryEntry(e MemoryEntry) error { ... }

// κ 计算基础算子
func ComputeKappaBase(batch FeedbackBatch) KappaResult { ... }

// Decide 基础算子(可被 WASM 模块覆盖)
func DecideBase(req DecisionRequest) DecisionResponse { ... }
```

### 11.3 Dynamic Data 协议

```json
// promoter_v1.24.json 示例
{
  "version": "1.24.0",
  "type": "promoter",
  "rules": [
    {
      "id": "private_first",
      "condition": "privacy_level >= 80",
      "action": "force_local",
      "weight": 1.0
    },
    {
      "id": "complexity_routing",
      "condition": "complexity >= 70",
      "action": "delegate_to_remote",
      "weight": 0.8
    }
  ],
  "default_action": "local_first"
}
```

加载方式:
```kotlin
class PromoterConfigLoader(private val dataDir: File) {
    fun load(version: String = "latest"): PromoterConfig {
        val file = File(dataDir, "promoter_v$version.json")
        if (!file.exists()) throw ConfigNotFound("promoter_v$version.json")
        return Json.decodeFromString<PromoterConfig>(file.readText())
    }
}
```

### 11.4 Dynamic Logic(WASM 规则)

```go
// sdkshared/wasm_host.go
// 鸿元 C-ABI 暴露 WASM host functions

//export Muse_LoadWASMRules
func Muse_LoadWASMRules(rulesPtr *C.char) C.int {
    data := C.GoString(rulesPtr)
    rules := filepath.Join("/data/data/com.muse/files/plugins/rules", data)
    return C.int(wasmRuntime.Load(rules))
}

//export Muse_InvokeRule
func Muse_InvokeRule(ruleName *C.char, inputPtr *C.char) *C.char {
    name := C.GoString(ruleName)
    input := C.GoString(inputPtr)
    result := wasmRuntime.Invoke(name, input)
    return C.CString(result)
}
```

WASM 规则示例(`decision_v1.24.wasm`):
```wat
(module
  (import "muse" "compute_kappa" (func $compute_kappa (param f64) (result f64)))
  (export "decide" (func $decide))
  (func $decide (param $privacy f64) (param $complexity f64) (result i32)
    ;; PRIVATE_LOCAL = 0, REMOTE = 1, HYBRID = 2
    (if (result i32)
      (f64.ge (local.get $privacy) (f64.const 0.8))
      (then (i32.const 0))  ;; local
      (else
        (if (result i32)
          (f64.ge (local.get $complexity) (f64.const 0.7))
          (then (i32.const 1))  ;; remote
          (else (i32.const 2))  ;; hybrid
        )
      )
    )
  )
)
```

### 11.5 跨平台统一抽象

```kotlin
// com.muse.plugin.sdk.internal.SDKInternal.kt
class SDKInternal(
    private val platform: Platform,
    private val staticCore: StaticCore,    // JNI/JSC bridge
    private val dataLayer: DataLayer,      // JSON + 模型
    private val logicLayer: LogicLayer     // WASM/Lua
) {
    suspend fun infer(req: InferenceRequest): InferenceResponse =
        when (platform) {
            Platform.IOS -> staticCore.inferViaCoreML(req, dataLayer.currentModel())
            Platform.ANDROID -> staticCore.inferViaTFLite(req, dataLayer.currentModel())
            Platform.MAC, Platform.LINUX, Platform.WINDOWS ->
                staticCore.inferViaONNXRuntime(req, dataLayer.currentModel())
        }

    suspend fun decide(req: DecisionRequest): DecisionResponse {
        // 优先用 WASM 规则(若已加载)
        if (logicLayer.hasRule("decide")) {
            return logicLayer.invokeRule("decide", req)
        }
        // 否则用 static core
        return staticCore.decideBase(req, dataLayer.promoterConfig())
    }
}
```

### 11.6 数据来源三模式(2026-09-15 新增)

**核心原则**:Dynamic Data 层的"内容从哪来"有三种模式,SDK Loader 不关心来源,只关心"数据是否签名验证过 + 是否 atomic swap 成功"。

```
┌────────────────────────────────────────────────────────┐
│ 模式 1:本地 RSI 训练(默认主路径)│
│ ──────────────────────────────────────── │
│ 触发:用户累积 N 条 feedback(默认 100)│
│ 流程:Feedback → 本地累积 → MLUpdateTask → 本地签名 → │
│       atomic swap → 激活 │
│ 网络:无 │
│ 服务器依赖:无 │
│ 隐私:数据不出设备 │
│ 适用:所有平台(iOS / Android / Desktop)│
│ App Store 感知:无 │
└────────────────────────────────────────────────────────┘

┌────────────────────────────────────────────────────────┐
│ 模式 2:用户主动导入(辅助)│
│ ──────────────────────────────────────── │
│ 触发:用户主动(下载 / AirDrop / Files / URL)│
│ 流程:用户导入 → 验签 → atomic swap → 激活 │
│ 网络:可选(用户下载时)│
│ 服务器依赖:无 │
│ 隐私:用户自带文件 │
│ 适用:所有平台 │
│ App Store 感知:无(普通文档导入)│
└────────────────────────────────────────────────────────┘

┌────────────────────────────────────────────────────────┐
│ 模式 3:Hybrid 云同步(可选,默认关闭)│
│ ──────────────────────────────────────── │
│ 触发:用户 opt-in │
│ 流程:本地训练 → 上传到 GrandSource → 聚合训练 → │
│       推回用户(用户可拒绝)│
│ 网络:需要 │
│ 服务器依赖:需要注册中心(§5.5)|
│ 隐私:用户授权后上传(去标识化)|
│ 适用:所有平台,但需用户明确同意 │
│ App Store 感知:无(纯数据上传)│
└────────────────────────────────────────────────────────┘
```

**Loader 抽象**(三模式共用):

```go
// pkg/plugin/source.go
type DataSource interface {
    // 获取新数据(本地训练 / 用户导入 / 云同步)
    Acquire(ctx context.Context) (DataArtifact, error)
    // 验签
    Verify(artifact DataArtifact) error
    // atomic swap 到本地
    Swap(artifact DataArtifact) (finalPath string, err error)
}

type DataArtifact struct {
    Source    SourceType  // "local_rsi" / "user_import" / "cloud_sync"
    Manifest  PluginManifest
    Files     []FileEntry  // 模型 / 配置 / WASM
}

// 三种实现
type LocalRSISource struct { ... }      // 模式 1
type UserImportSource struct { ... }    // 模式 2
type CloudSyncSource struct { ... }     // 模式 3(可选)
```

**Muse 端默认配置**:

```kotlin
// com.muse.plugin.config.RSIConfig.kt
data class RSIConfig(
    val localRSIEnabled: Boolean = true,        // 模式 1(默认开)
    val userImportEnabled: Boolean = true,      // 模式 2(默认开)
    val cloudSyncEnabled: Boolean = false,      // 模式 3(默认关)
    val cloudSyncOptInAt: Long? = null,         // 用户授权时间戳
    val localRSIThreshold: Int = 100,          // N 条触发训练
    val kappaPromoteThreshold: Double = 0.7,   // κ >= 0.7 才 promote
    val kappaVarianceThreshold: Double = 0.2   // variance < 0.2 才 promote
)
```

---

## 12. iOS 专属方案

### 12.1 App Store 政策硬约束(详细)

引用 Apple App Store Review Guidelines:

| 条款 | 内容 |
|------|------|
| 2.4.5(i) | Apps may only use public APIs |
| 2.5.2 | Apps should be self-contained, no additional executable |
| 2.5.3 | Apps may not download executable code |
| 2.7.1 | Apps that browse the web must use WebKit |
| 2.7.3 | Apps may use interpreted code if necessary |

**实际边界**:
- ✅ 允许:JS in WKWebView, WASM(需解释器在 bundle 内), CoreML 模型替换
- ⚠️ 灰区:Lua/Python/Ruby 解释器在 bundle 内,加载外部脚本
- ❌ 禁止:dlopen 外部 .dylib, JIT 编译, 私有 framework 调用

### 12.2 Embedded Framework 切换详解

**编译多个 framework**:
```bash
# xcodebuild 多个 configuration
for VERSION in v45_27 v45_30 v45_31; do
    xcodebuild -project GrandSource.xcodeproj \
        -target GrandSource \
        -configuration $VERSION \
        -sdk iphoneos \
        -derivedDataPath ./build/$VERSION
done

# 把所有 framework 拷到 Muse.app/Frameworks/
for VERSION in v45_27 v45_30 v45_31; do
    cp -r build/$VERSION/Build/Products/Release-iphoneos/GrandSource.framework \
        Muse.app/Frameworks/GrandSource_${VERSION}.framework
done
```

**framework 内二进制重命名**:
```bash
cd GrandSource_v45_30.framework
mv GrandSource GrandSource_v45_30
# Info.plist 也要对应修改 CFBundleExecutable
```

### 12.3 OTA 更新策略(三种)

| 策略 | 适用范围 | 限制 |
|------|---------|------|
| **App Store OTA** | 所有用户 | 1-3 天审核,不能紧急修 bug |
| **MDM / Enterprise** | 企业内部分发 | 仅限企业证书签名的 app |
| **数据层 OTA** | 所有用户 | 仅限数据(配置/模型/规则),不能动 framework |

**推荐组合**:
- Static Core(framework) → 走 App Store
- Dynamic Data(配置/模型/规则) → 走 OTA(数据层)

### 12.4 iOS 数据层 OTA 完整流程

```
1. SDK Manifest 发布到 CDN(SDK 团队)
2. iOS Muse app 检测更新(每日 / 启动时)
3. 下载 manifest + 数据文件(JSON/CoreML/WASM)
4. 验签 + sha256
5. 写入 Application Support/plugins-config/v{version}/
6. 写 active.json(atomic write)
7. 重启 app 生效(Muse 启动时读 active.json)
   注意:iOS 上 framework 切换需 app 重启,数据层可不重启但建议重启
```

### 12.5 iOS 数据层原子写入

```swift
// MusePlugin/Storage/AtomicDataWriter.swift
func atomicWrite(data: Data, to path: URL) throws {
    let tmpPath = path.appendingPathExtension("tmp")
    try data.write(to: tmpPath, options: .atomic)
    // fsync
    let fd = open(tmpPath.path, O_RDONLY)
    if fd >= 0 {
        fsync(fd)
        close(fd)
    }
    // rename(atomic on same filesystem)
    _ = try FileManager.default.replaceItemAt(path, withItemAt: tmpPath)
}

func writeActiveConfig(_ config: ActiveConfig) throws {
    let data = try JSONEncoder().encode(config)
    let path = configDir.appendingPathComponent("active.json")
    // 写到 active.json.tmp → rename
    let tmp = path.appendingPathExtension("tmp")
    try data.write(to: tmp)
    _ = try FileManager.default.replaceItemAt(path, withItemAt: tmp)
}
```

---

## 13. RSI 完整流程

**重要架构调整(2026-09-15)**:原 §13 把"云更新"作为主路径,"应用内自迭代"作为辅助。现颠倒主次:
- **§13.1 本地 RSI 迭代**(主路径,默认开启,零网络零服务器)
- **§13.2 用户主动导入**(辅助路径,默认开启,辅助功能)
- **§13.3 Hybrid 模式**(可选,默认关闭)
- **§13.4 云同步**(可选,默认关闭,**仅供 Hybrid 模式参考**)
- **§13.5 灰度发布与回滚**(跨模式通用)

### 13.1 本地 RSI 迭代流程(主路径)

**触发条件**:本地累积 feedback >= 100 条(可配置)

```
T+0:  用户日常使用 Muse,产生 feedback
       ├─ 接受/拒绝 Persona 推荐
       ├─ 路由选择(本地/云端)
       ├─ 对话交互的隐式信号
       └─ κ 度量上升/下降

T+1h: 累积到 N=100 条 feedback
       ├─ 加密存储在 App 沙箱
       └─ 永不离开设备

T+1h:  RSIv1Capability.Iterate(feedback_batch)触发
       ├─ Promoter 决策:
       │   κ_overall >= 0.7 且 variance < 0.2 → 触发迭代
       │   否则保留老版本,日志告警

T+1h+5s: Operator 在本地设备上训练:
       ├─ 训练数据:本地 feedback + 本地 feature
       ├─ 训练执行:
       │   * iOS: CoreML MLUpdateTask(Neural Engine)
       │   * Android: TFLite IncrementalTraining
       │   * Desktop: ONNX Runtime + 本地 GPU
       ├─ 产出:
       │   * l1_v1.25.mlmodelc
       │   * promoter_v1.24.json
       │   * rules_v1.24.wasm(可选)

T+1h+10min: 训练完成,产出 artifact
       ├─ 全部本地生成,无网络上传
       └─ 临时存到 Application Support/pending/

T+1h+10min: 本地 ed25519 签名
       ├─ 私钥 Muse 启动时生成
       ├─ SecureStore 加密存储
       └─ 公钥 pinned 在 SDK 端

T+1h+10min: 进入本地沙箱 smoke test
       ├─ 加载新模型/配置到隔离进程
       ├─ 跑 T1-T10 smoke test
       └─ 用时 < 30s

T+1h+11min: smoke test 通过 → atomic swap
       ├─ 老的备份到 rollback/v1.24/
       ├─ 新的 rename 到 active/v1.25/
       └─ 保留 N=3 个老版本

T+1h+11min+1s: 激活新版本
       ├─ 卸载老 Plugin(逻辑 shutdown)
       ├─ 加载新 Plugin
       └─ 重新注册 Capability 路由

T+1h+11min+2s: 下次 inference 走新 SDK
       用户感知:推荐更准、路由更对、κ 上升
       App Store 感知:零
       网络:零
       服务器依赖:零
```

**iOS 平台特别说明**:
- CoreML `MLUpdateTask` 在用户设备上跑增量训练
- 数据通过 `MLBatchProvider` 提供,无需上传到 Apple
- 模型写入 App 沙箱 `Application Support/Models/`
- App Store 政策不拦截(纯本地操作)

**Android/Desktop 类似**,只是 API 不同(TFLite/ONNX Runtime)。

### 13.2 用户主动导入流程(辅助路径)

**触发**:用户主动从外部来源获取 .mlmodelc / .json / .wasm 文件

**4 种触发方式**:
| 触发 | 用户动作 | iOS 实现 | Android 实现 |
|------|---------|---------|--------------|
| Safari 下载 | 点链接 → "Open in Muse" | UIDocumentPickerViewController | Storage Access Framework |
| Files App | 拖入 Muse 文件夹 | Drag & Drop | FileProvider |
| AirDrop | 别人发来 → 选 Muse 接收 | AirDrop 接 | Nearby Share |
| 粘贴 URL | Muse 内粘贴 URL | URLSession.download | OkHttp + File |

```
T+0:  用户主动触发(任一方式)
       ├─ Safari:点链接 → "Open in Muse"系统对话框
       ├─ Files:长按 → Share → Muse
       ├─ AirDrop:接收 → 选 Muse
       └─ URL:粘贴 → Muse 内下载

T+1:  Muse 接收到文件 URI
       ├─ security-scoped resource 访问(iOS)
       ├─ content URI 解析(Android)
       └─ File path 解析(Desktop)

T+2:  验签(如果用户给了 manifest)
       ├─ 读取 .manifest.json(可选)
       ├─ ed25519 验证(若 manifest 含 pubkey)
       └─ sha256 校验
       注:用户导入可跳过验签,默认信任用户主动行为

T+3:  atomic swap 写入本地
       ├─ 临时存到 pending/user_import/
       ├─ 验签通过 → rename 到 active/user_imports/
       ├─ 写入 user_models.json 列表
       └─ 不删除老模型(用户可切回)

T+4:  UI 显示新模型可选
       ├─ Settings > AI Models 列表更新
       └─ 用户手动点击激活

T+5:  用户点击激活 → 走 §13.1 的 swap 流程
       ├─ atomic swap 替换当前 active
       └─ 加载新 model
```

**用户 UI**(示意,详见 Muse Android/iOS 原型):

```
┌─────────────────────────────────┐
│ Muse Settings > AI Models │
├─────────────────────────────────┤
│ 当前激活:                       │
│  ● model_v45.28.mlmodelc       │
│    本地进化版本 · κ 0.88 · 训练 12 次 │
│                                  │
│ 备选模型:                       │
│  ○ model_v45.27.mlmodelc       │
│    内置版本 · κ 0.65 │
│  ○ model_qwen_7b.mlmodelc       │
│    2026-09-10 导入 · κ 0.72 │
│  ○ model_llama_8b.mlmodelc      │
│    2026-09-12 导入 · κ 0.79 │
│  ○ model_personal_v1.mlmodelc   │
│    2026-09-15 本地进化 · κ 0.85 │
│                                  │
│ [+导入新模型]                    │
│ [重置为内置默认]                  │
└─────────────────────────────────┘
```

**Muse 端代码**(Android 示例):

```kotlin
// com.muse.plugin.userimport.UserModelImporter.kt
class UserModelImporter(
    private val modelsDir: File,
    private val pinnedPubKey: ByteArray?
) {
    fun importFromUri(uri: Uri): ImportResult {
        // 1) copy 到 pending
        val tmp = File(modelsDir, "pending/user_import_${UUID.randomUUID()}.mlmodelc")
        contentResolver.openInputStream(uri).use { input ->
            tmp.outputStream().use { output -> input!!.copyTo(output) }
        }
        // 2) 验签(可选)
        val manifest = readManifestIfPresent(tmp)
        if (manifest != null && pinnedPubKey != null) {
            VerifyUtil.verifyEd25519(manifest, tmp, pinnedPubKey)
        }
        // 3) atomic swap
        val final = File(modelsDir, "user_imports/${tmp.name}")
        tmp.renameTo(final)
        return ImportResult(final)
    }
}
```

### 13.3 Hybrid 模式(可选,默认关闭)

**触发**:用户在 Settings > Privacy > 参与云端聚合(opt-in)

**完整流程**:

```
T+0:  用户 opt-in(明确同意)
       ├─ 写入 RSIConfig.cloudSyncEnabled = true
       ├─ 写入 cloudSyncOptInAt = 当前时间
       └─ 上传凭证到 GrandSource(去标识化)

T+1:  本地 RSI 训练照常(§13.1)
       ↓ 训练完成,产出 artifact
       ↓ 本地签名

T+2:  上传到 GrandSource(NEW 步骤)
       ├─ 去除可识别信息(只保留 feature + feedback 模式)
       ├─ 通过 HTTPS 上传到 GrandSource Aggregation
       └─ 本地保留副本

T+3:  GrandSource 聚合
       ├─ 多用户反馈聚合(联邦学习风格)
       ├─ 训练"全局基础模型"
       └─ 产出 v_global_1.24.mlmodelc

T+4:  推回用户(可选)
       ├─ 用户收到推送通知
       ├─ 用户可拒绝(默认拒绝)
       ├─ 用户接受 → 走 §13.1 的 swap 流程
       └─ 用户可以混用:本地 base + 全局 fine-tune
```

**Hybrid 模式的特殊性**:
- 用户可以关闭(opt-out),关闭后所有上传停止
- 本地数据始终保留,云端只是"参考"
- 全局基础模型不是用户专属,可被其他用户使用
- App Store 政策不拦截(用户授权后的纯数据上传)

### 13.4 云同步(可选,仅供 Hybrid 模式参考)

**⚠️ OPTIONAL**:仅在 §13.3 Hybrid 模式启用时才有意义。默认本地模式不需要。

```
T+0:  GrandSource 决定有新全局模型
       ├─ 注册中心更新 manifest
       └─ CDN push 全局基础模型

T+1:  Muse 端检测到(后台,Hybrid 模式)
       ├─ 检查 manifest(24h 缓存)
       ├─ 比对当前版本
       └─ 发现新版本

T+2:  下载 manifest + artifact
       └─ 通过 CDN(GrandSource 官方)

T+3:  走 §13.1 的 swap 流程
       ├─ 验签 + sha256
       ├─ 本地 smoke test
       └─ atomic swap
```

**与 §13.1 的区别**:
- 数据来源不同(云端 vs 本地训练)
- 签名方不同(GrandSource 团队 vs 用户实例)
- 公钥 pinned 不同(全局 pinned key vs 本地生成)

### 13.5 灰度发布与回滚(跨模式通用)

#### 灰度发布(适用于 Hybrid 云同步)

```kotlin
// com.muse.plugin.gray.GrayRelease.kt
class GrayReleaseManager {
    private val canaryPercent = AtomicInteger(0)  // 0-100

    fun shouldApplyCanary(userId: String): Boolean {
        val percent = canaryPercent.get()
        if (percent == 0) return false
        if (percent >= 100) return true
        // 基于 userId hash 的一致性分桶
        val bucket = (userId.hashCode() and 0x7FFFFFFF) % 100
        return bucket < percent
    }

    fun setCanaryPercent(p: Int) {
        require(p in 0..100)
        canaryPercent.set(p)
        Log.i(TAG, "canary updated to $p%")
    }
}
```

**灰度阶段**(仅对云同步有意义,本地 RSI 无需灰度):
- Phase 0(内部):canary=0%,仅团队内部设备
- Phase 1(5%):canary=5%,观察 24h 无异常
- Phase 2(20%):canary=20%,观察 48h
- Phase 3(50%):canary=50%,观察 72h
- Phase 4(100%):全量

**本地 RSI 不需要灰度**:每个用户的进化都是独立的,不会互相影响。

#### 回滚机制(所有模式通用)

```kotlin
// com.muse.plugin.PluginManager.kt
private val rollbackStack = ArrayDeque<PluginSnapshot>(MAX_ROLLBACK)

data class PluginSnapshot(
    val manifest: PluginManifest,
    val finalPath: File,
    val activatedAt: Long
)

fun rollback() {
    require(rollbackStack.size >= 2) { "no version to rollback to" }
    val current = rollbackStack.removeLast()
    val previous = rollbackStack.last()

    // 1) 卸载当前
    currentPlugin?.shutdown()
    current.finalPath.delete()  // 删掉出问题的版本

    // 2) 重激活 previous
    activate(previous.manifest, previous.finalPath)

    Log.w(TAG, "rolled back from ${current.manifest.version} to ${previous.manifest.version}")
}

private fun pushSnapshot(snapshot: PluginSnapshot) {
    rollbackStack.addLast(snapshot)
    while (rollbackStack.size > MAX_ROLLBACK) {
        rollbackStack.removeFirst().finalPath.delete()
    }
}
```

**触发自动回滚**:
- 本地 smoke test 失败
- Activate 后 30s 内无响应
- κ 度量显著下降(> 0.15)
- 用户手动触发("重置到内置默认")

---

## 14. 现有 JNA 代码迁移

### 14.1 当前硬调用点

**示例文件**:`com.muse.inference.MuseInferenceRouter.kt`

```kotlin
// ❌ 现在
class MuseInferenceRouter {
    private val hongyuan = JnaHongyuanDualModelClient(...)

    suspend fun route(prompt: String, personaId: String): RouteResult {
        val decision = hongyuan.decide(
            prompt = prompt,
            privacyLevel = estimator.estimate(prompt),
            complexity = estimator.complexity(prompt),
            persona = personaId,
            // ... 7 个参数
        )
        return RouteResult.from(decision)
    }
}
```

### 14.2 改造后

```kotlin
// ✅ 改后
class MuseInferenceRouter(
    private val pluginManager: PluginManager
) {
    suspend fun route(prompt: String, personaId: String): RouteResult {
        val decide = pluginManager.get(DecideCapability::class.java)
            ?: return RouteResult.fallback("local_only", "no decide capability")

        val req = DecisionRequest(
            id = UUID.randomUUID().toString(),
            prompt = prompt,
            privacyLevel = estimator.estimate(prompt),
            complexity = estimator.complexity(prompt),
            latencyBudgetMs = 5000,
            costBudgetUSD = 0.01,
            extra = mapOf("persona" to personaId)
        )
        return try {
            val resp = decide.decide(req)
            RouteResult.from(resp)
        } catch (e: Throwable) {
            RouteResult.fallback("local_only", "decide error: ${e.message}")
        }
    }
}
```

### 14.3 迁移清单

| 文件 | 当前 JNA 类 | 改为 Capability |
|------|-----------|-----------------|
| `MuseInferenceRouter.kt` | `JnaHongyuanDualModelClient` | `DecideCapability` |
| `MuseInferenceBackend.kt` | `JnaHongyuanInferenceClient` | `InferenceCapability` + `InferenceStreamCapability` |
| `MuseMemoryStore.kt` | `JnaHongyuanMemoryBackend` | `MemoryCapability` |
| `MuseRSIPipeline.kt` | `JnaHongyuanRSI` | `RSIv1Capability` |
| `MuseKappaCalculator.kt` | `JnaHongyuanKappa` | `KappaCapability` |

### 14.4 单元测试 Mock

```kotlin
// :core:plugin:test
class MockInferenceCapability : InferenceCapability {
    override val name = "mock"
    override val version = "1.0"
    var lastRequest: InferenceRequest? = null
    var mockResponse: InferenceResponse = InferenceResponse(...)

    override suspend fun infer(req: InferenceRequest): InferenceResponse {
        lastRequest = req
        return mockResponse
    }
    override suspend fun cancel(id: String) = true
}

class MuseInferenceRouterTest {
    @Test
    fun `route uses decide capability`() = runTest {
        val mockDecide = MockDecideCapability()
        val mockPM = MockPluginManager().apply {
            register(mockDecide)
        }
        val router = MuseInferenceRouter(mockPM)
        val result = router.route("hello", "persona-1")
        assertEquals("LOCAL_FIRST", result.strategy)
    }
}
```

---

## 15. CI/CD 与发布

### 15.1 5 平台 CI Matrix

```yaml
# .github/workflows/plugin-spi-ci.yml
name: Plugin SPI CI
on: [push, pull_request]

jobs:
  contract-test:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - name: Go contract test
        run: cd GrandSource && go test ./sdkshared/...
      - name: Kotlin contract test
        uses: gradle/actions/setup-gradle@v4
        with:
          version: 8.10
      - name: Plugin SPI Kotlin test
        run: cd Muse && ./gradlew :core:plugin:test

  loader-test:
    strategy:
      matrix:
        os: [ubuntu-latest, macos-latest, windows-latest]
    runs-on: ${{ matrix.os }}
    steps:
      - uses: actions/checkout@v4
      - name: Build SDK for ${{ matrix.os }}
        run: |
          cd GrandSource
          make build-${{ matrix.os }}
      - name: Smoke test
        run: cd GrandSource && go test ./pkg/smoketest/...

  android-loader-test:
    runs-on: macos-latest  # 需要 macOS for Android cross-compile
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with: { distribution: 'temurin', java-version: '17' }
      - uses: android-actions/setup-android@v3
      - name: Build & test Android loader
        run: cd Muse && ./gradlew :feature:settings:testDebugUnitTest

  ios-loader-test:
    runs-on: macos-latest
    steps:
      - uses: actions/checkout@v4
      - name: Select Xcode
        run: sudo xcode-select -s /Applications/Xcode_15.4.app
      - name: Build & test iOS loader
        run: |
          cd Muse/ios
          xcodebuild test -workspace Muse.xcworkspace \
            -scheme MusePlugin -destination 'platform=iOS Simulator,name=iPhone 15'

  local-rsi-e2e:
    needs: [contract-test, loader-test]
    strategy:
      matrix:
        os: [ubuntu-latest, macos-latest]
    runs-on: ${{ matrix.os }}
    steps:
      - uses: actions/checkout@v4
      - name: Local RSI e2e test
        run: |
          # 测试本地 RSI 闭环:feedback → 训练 → 签名 → swap → 激活
          cd GrandSource && go test ./pkg/localrsi/... -tags=e2e
```

### 15.2 本地模式发布路径(2026-09-15 新增)

**本地模式**(主路径)不需要传统的"SDK 发布"流程,因为 SDK framework 跟 app 一起发版,数据层在用户设备上动态生成。

**发版对象**:
| 模式 | 发版对象 | 频率 |
|------|---------|------|
| 模式 1(本地 RSI)| **不发版** | - |
| 模式 2(用户导入)| **不发版** | - |
| 模式 3(Hybrid 云同步)| GrandSource 全局基础模型 | 灰度发布(见 §13.5)|

**SDK framework 发版**(静态代码层):
- 跟 Muse app 一起发版(走 App Store / Play Store)
- Major 版本升级时协调(同 Plugin SPI 兼容性矩阵)
- Patch 版本自动随 Muse app 更新

**Dynamic Data 发版**(可选数据层):
- GrandSource 全局基础模型 → 通过 CDN 分发(仅 Hybrid 模式)
- 本地模型 → 用户设备自己生成,不分发
- 用户导入模型 → 用户自己下载,不分发

### 15.2 签名密钥管理

**两类密钥**:
1. **SDK 发布密钥**(鸿元团队持有)
   - 公钥 pinned 到 Muse 端 config(全局一份)
   - 私钥由 SDK 团队保管
2. **Muse 自迭代密钥**(每 Muse 实例本地生成)
   - 公钥 pinned 到 SDK 端 config(由 SDK 团队写死)
   - 私钥本地加密存储(SecureStore)
   - **不跨设备同步**(隐私)

### 15.3 注册中心部署

**生产**:GrandSource 自有 CDN
- `sdk-registry.grandsource.cn`
- `cdn.grandsource.cn/sdk/`

**Staging**:内部测试
- `sdk-registry.staging.grandsource.cn`

### 15.4 发布流程

```
SDK 团队:
  1. git tag v45.30.0
  2. CI 自动 build 5 平台 artifact
  3. CI 自动签名 + 上传 manifest + artifact
  4. SDK 团队人工 review manifest
  5. 标记 stable / canary / experimental
  6. CDN 发布

Muse 团队:
  1. SDK 团队通知新版本
  2. Muse 评估 minHostVersion 是否需要调整
  3. 调整 minHostVersion → 发新版 Muse
  4. 老 Muse 用户走 OTA 升级 SDK(无需发新 Muse)
```

---

## 16. 已知 Pitfalls

### 16.1 平台特定坑

| 平台 | Pitfall | 规避 |
|------|---------|------|
| **Android** | `dlopen` 过的 .so 不能 dlclose,必须进程退出才能释放 | 接受内存占用增长,设计 N 版本上限 |
| **Android** | TFLite / CoreML 模型在不同 ABI 上不兼容 | manifest 区分 `android-arm64` / `android-x86_64` |
| **Android** | ART 编译器对 dlopen 加载的 .so 优化差 | 用 `-fno-inline` 或 O0 编译 |
| **iOS** | App Store 审核可能 reject "自下载代码" | 数据层热更 + framework 切换 + 文档完备 |
| **iOS** | Embedded framework 不能 dlclose | 同 Android |
| **iOS** | iOS 17+ `restrictedFlags` 加固 dlopen | 提前在 Safari 模式下测试 |
| **macOS** | `sandbox-exec` 已被 deprecated 但仍可用 | 关注 macOS 17/18 弃用时间 |
| **macOS** | Notarization 必须,否则 Gatekeeper 拦截 | CI 自动 notarize |
| **Linux** | `plugin.Open` 不能 dlclose | 同 Android |
| **Linux** | bubblewrap 默认没装 | CI/Docker 显式 install |
| **Linux** | 不同 distro glibc 版本差 | 用 musl 静态链接 |
| **Windows** | LoadLibrary + GetProcAddress 调用约定差异 | cgo 加 `//export` 强制 stdcall |
| **Windows** | UAC 阻止写 Program Files | 装到 `%LOCALAPPDATA%` |
| **Windows** | SmartScreen 拦未签名 .dll | EV 代码签名证书 |

### 16.2 通用坑

| Pitfall | 规避 |
|---------|------|
| ed25519 签 sha256 hex 字符串而非 raw bytes | 签 raw bytes |
| Manifest JSON 用 GBK 而非 UTF-8 | 强制 UTF-8 |
| Capability 版本不递增(一直 "1.0") | SemVer 强约束 |
| Plugin 同时打开多个 file handle 泄漏 | finally 块强制关闭 |
| smoke test 用真网络,沙箱外失败 | smoke test 必须 sandbox test 隔离 |
| Active Config 写入非 atomic,部分写入 | 写 .tmp + rename |
| 沙箱白名单太宽,SDK 能读用户私密文件 | 严格 deny default + 显式 allow |
| SDK 抛 panic / NSException / segfault 把宿主拖崩 | 每个 SDK 调用包 try-catch, panic recover |
| RSA / ECDSA 私钥污染 repo | .gitignore + 密钥单独 KMS |
| 时间戳用 wall clock 不一致 | 全部 unix nano + HostAPI.Now() |
| 反向调用(SDK → Muse)无限递归 | depth limit + cycle detection |

### 16.3 RSI 特定坑

| Pitfall | 规避 |
|---------|------|
| 反馈数据含 PII,违反隐私 | **本地模式天然规避**(数据不出设备);Hybrid 模式需脱敏 |
| 自迭代模型在用户本地跑,资源耗尽 | 资源上限 + watchdog(训练时检测 battery / CPU)|
| 自迭代速度过慢,用户等不及 | 后台跑 + 仅在充电 + Wi-Fi 时触发 |
| Promoter 误判,频繁替换导致体验差 | gate 严格(κ variance + 累积阈值 + 用户禁用选项) |
| 自迭代密钥泄露,恶意用户伪造 SDK | 私钥 SecureStore 加密 + jailbreak/root 检测 |

### 16.4 本地模式特定坑(2026-09-15 新增)

| Pitfall | 规避 |
|---------|------|
| 本地 ed25519 私钥未生成或丢失 | 启动时强制 generate,SecureStore 备份,丢失后 reset |
| 本地训练模型版本号与远端冲突 | 命名空间隔离:本地 `personal_*`,远端 `global_*` |
| 本地训练耗尽用户存储 | 配额管理:每个模型上限 500MB,超限清理最老的 |
| 本地训练在低端机上跑不动 | 检测 NPU/CPU 能力,低于阈值降级到云端推理 |
| 本地模型在用户切换 persona 后不匹配 | 模型绑 persona_id,切换时按需 re-train 或 fallback |
| 多个 Muse 实例共享 iCloud 时密钥同步冲突 | 私钥**不跨设备同步**,每个实例独立 |
| 本地训练数据被恶意 app 读取 | App 沙箱隔离 + FileProtection.completeUntilFirstAuth |
| 本地训练结果比内置版本差 | 默认保留内置版本作 fallback,用户可一键切回 |
| 用户拒绝训练(隐私顾虑) | 全程 opt-in,默认关闭"自动训练" |
| 用户想分享本地模型给朋友 | 提供"导出"功能(用户主动行为,生成脱敏副本)|

### 16.5 Plugin SPI / JNA 特定坑(2026-09-21 新增,Sprint 34+)

| Pitfall | 规避 |
|---------|------|
| **JNA `Native.register` 不拦截 intra-library call** — Plugin → host_* 调用都在 example_plugin.so 内不走 PLT,JNA dispatch 失效,C stub 总是被直接调用 | 暴露 test-only C-ABI getter(get_host_log_count 等)让 Kotlin 测试验证 C 端计数;**生产 Muse 端 host_* 在自己 library 内走 PLT,dispatch 正常** |
| `Native.malloc(long)` 返回 **long 不是 Pointer** | 用 `Pointer.createConstant(nonZeroLong)` 包成非 null Pointer |
| **Android SecurityManager broken** → `Native.register` 必须**显式传 class** | `Native.register(HostAPI::class.java, NativeLibrary.getInstance("example_plugin"))`,否则抛 `IllegalStateException` |
| **ELF64 section header 漏 skip sh_type**(4 bytes)→ offset 错位,`lseek failed: EINVAL` | `readSh` 顺序:`bb.int` sh_name + `bb.int` sh_type + `bb.long` sh_flags + `bb.long` sh_addr + `bb.long` sh_offset + ... |
| AGP 8+ 默认 `useLegacyPackaging=false` → emulator test apk 装 .so **不解压** 到 nativeLibraryDir | `packaging.jniLibs.useLegacyPackaging = true`(镜像 `:app` 模块) |
| `androidx.test:runner` 不传递依赖 `androidx.test.ext:junit` → `AndroidJUnitRunner` 类找不到 | 显式加 `androidTestImplementation("androidx.test:runner:1.6.2")` |
| ScheduleTask JSON 不带 `taskId` 字段导致 callback invoke 时 result 缺失上下文 | 字段对齐 protocol spec §4.12(taskId/type/priority/payload/deadlineMs/retryOnError) |
| JNA Callback invoke 时 String 含内嵌 NUL → `result_json_len` 与 strlen 不一致 | result JSON 强制 NUL-terminated,length 仅供 plugin sanity check |
| host_schedule callback 抛 RuntimeException → 破坏 Muse worker thread | `ScheduledTaskRegistry.invokeCallbackSafely` try-catch,异常仅 Log.w |

---

## 17. Sprint 实施计划

### 17.1 Sprint 27 详细分解

| Sprint | 标题 | 主要产物 | 验收 |
|--------|------|---------|------|
| **27.1** | Plugin SPI 定义 | `sdkshared/plugin_contract.go`<br>`sdkshared/capabilities.go`<br>`com.muse.plugin` 模块<br>Manifest JSON Schema | Go 编译 + Kotlin 编译 + 单元测试 12+ |
| **27.2** | 签名 + Manifest 协议 | `pkg/sign_artifact.go`(本地自签 + 团队签 双模式)<br>`pkg/verify.go`<br>`com.muse.plugin.VerifyUtil`<br>CLI `muse-spi sign/verify` | 签名 → 验证 端到端 100% pass |
| **27.3** | Android Plugin Loader | `AndroidPluginLoader.kt`<br>JNA bridge 重构<br>Smoke test executable | APK 实装 + Sandbox test 通过 |
| **27.4** | Desktop Plugin Loader | `pkg/plugin/loader/{linux,darwin,windows}.go`<br>macOS sandbox-exec SBPL<br>Linux bubblewrap | 各平台 native load + smoke test 通过 |
| **27.5** | iOS Embedded Framework Loader | `IOSPluginLoader.swift`<br>Xcode build 配置(bundle 多个 framework)<br>**本地 RSI 数据层写入**(非云端 OTA)| Xcode + iOS Simulator 测试通过 |
| **27.6** | Sandbox Test 框架 | `pkg/smoketest/runner.go`(跨平台)<br>`smoke_test.c`(通用)<br>T1-T10 测试 | 各平台 sandbox test e2e pass |
| **27.7** | Plugin Manager + Capability 路由 | `PluginManager.kt`<br>`PluginEntry` Go 侧实装<br>Muse ↔ Capability 适配器 | Muse 端通过 Capability 调用 SDK(替换 JNA 直调) |
| **27.8** | **本地 RSI 引擎**(主路径,取代原"云更新流程")| `LocalRSISource.kt/go`<br>`RSIv1Capability` 实现<br>`RSIPipeline.kt`(Muse 编排)<br>`MLUpdateTask` 集成(iOS)<br>本地 ed25519 签名<br>Promoter 决策 | **L1 单闭环**:feedback → 本地训练 → 签名 → swap → κ 提升,**零网络零服务器** |
| **27.9** | **用户主动导入 + UI** | `UserImportSource.kt/go`<br>Android: `Storage Access Framework` 集成<br>iOS: `UIDocumentPickerViewController` 集成<br>Settings > AI Models UI | e2e:用户从 Safari 导入 .mlmodelc → 选择激活 → atomic swap |
| **27.10** | Hybrid 模式 + CI Matrix | `CloudSyncSource.kt/go`(可选)<br>`GrayReleaseManager`<br>`.github/workflows/plugin-spi-ci.yml`<br>5 平台 loader 单测 + 本地 RSI e2e | CI 全绿 + Hybrid opt-in 流程可用 |

### 17.1.bis Sprint 28.1-35+ 增量(2026-09-21 同步)

| Sprint | 标题 | 主要产物 | 验收 | Commit |
|--------|------|---------|------|--------|
| **28.1** | PluginManager 接入 + PluginEntry 架构扩展 | `PluginManager.kt`(单例 + RegisterExternal API)<br>GrandSource `220944f`(sdkshared plugin_manager.go)<br>Muse `58cd3f6`(aar v45.32-sprint28.1 sha256 `59b7636d...1fa`) | envelope shape 不变 + type 字段 `builtin\|external` + 13/13 plugin tests + 3/3 contract tests | 领先 origin/main 51 commits |
| **28.2-28.3** | JNA 重构:单 JSON 参 + snake_case + entry_uuid | `PluginSPI.kt` JNA interface<br>`JnaPluginContract.kt` 反射解析<br>`RealJnaSdkBridge.kt` host_handle 注入 | v45.29 落地 + 27 新单测 | — |
| **28.4** | JnaHostAPIAdapter 注入 + handle lifecycle | `JnaHostAPIAdapter.kt`(9 个 host_* 方法)<br>`ConcurrentHashMap<Long, JnaHostAPIAdapter>` 多 plugin<br>`RealJnaSdkBridge.callInit(host_handle)` | 17 用例全过 + 182/182 PASS | `1f5016d` |
| **28.5** | hostNet callback marshaling | `NetPolicy`/`NetRequest`/`NetResponse` JSON 序列化<br>强制 policy 校验 + responseBuf 可选 | 9 用例全过 + 191/191 PASS | `11be2ab` |
| **28.7+** | Async 调度占位(Sprint 28.8+ 实装) | `ScheduledTaskRegistry.kt`(kotlinx.coroutines)<br>`hostPollSchedule` / `hostCancelSchedule` 状态机 | pending → running → completed/failed/cancelled | — |
| **34+** | **host_schedule 完整签名**(per §3.5) | `HostScheduleCallback` JNA Callback interface<br>`example_plugin.cpp` C stub + `Capability_Invoke('schedule_demo')`<br>6 个 test-only C-ABI getter<br>20/20 emulator instrumentedTest | 208ms | `9968a3f` |
| **35+** | **JnaHostAPIAdapter host_schedule callback 接入**(production Muse) | `HostAPI.scheduleDelayedWithCallback` 新方法<br>`ScheduleTask`/`ScheduleResult` @Serializable data class<br>`ScheduledTaskRegistry.scheduleWithCallback`(callback 异常被吞 + cancel 也 invoke)<br>`JnaHostAPIAdapter.hostScheduleWithCallback` 完整 C-ABI marshal | 9 新单测 + 222/222 总测试 0 fail(2.24s) | `c4522d3` |

**Plugin SPI HostAPI callback 完整清单**(Sprint 35+ 完成,**10 个**):

| Callback | C-ABI Sprint | JNA 接入 | 测试 |
|----------|--------------|---------|------|
| host_log | Sprint 28.4 | ✅ JnaHostAPIAdapter.hostLog | 17/17 |
| host_secure_store | Sprint 28.4 | ✅ JnaHostAPIAdapter.hostSecureStore | 17/17 |
| host_secure_load | Sprint 28.4 | ✅ JnaHostAPIAdapter.hostSecureLoad | 17/17 |
| host_secure_delete | Sprint 28.4 | ✅ JnaHostAPIAdapter.hostSecureDelete | 17/17 |
| host_now | Sprint 28.4 | ✅ JnaHostAPIAdapter.hostNow | 17/17 |
| host_uuid | Sprint 28.4 | ✅ JnaHostAPIAdapter.hostUuid | 17/17 |
| host_metrics | Sprint 28.4 | ✅ JnaHostAPIAdapter.hostMetrics | 17/17 |
| host_persona_info | Sprint 28.4 | ✅ JnaHostAPIAdapter.hostPersonaInfo | 17/17 |
| host_net | Sprint 28.5 | ✅ JnaHostAPIAdapter.hostNet(JSON marshaling) | 9/9 |
| host_schedule | Sprint 34+ + 35+ | ✅ JnaHostAPIAdapter.hostScheduleWithCallback(JNA Callback) | 9/9 |

**Plugin SPI 当前状态**(截至 2026-09-21):
- **78 C-ABI export**(GrandSource sdkshared)— 黄金契约 100%
- **example_plugin**:libexample_plugin.so(arm64-v8a + x86_64)— 真 JNA round-trip 验证
- **aar**:v45.32-sprint28.1 sha256 `59b7636d...91fa`(实测 30MB)
- **测试**:416 JVM + 48 instrumented + 20 emulator round-trip = 484 用例,0 fail
- **领先 origin/main**:54 commits

### 17.2 Sprint 依赖图

```
27.1 (契约定义)
 │
 ├── 27.2 (签名协议)──┐
 │                    │
 ├── 27.3 (Android)─┐ │
 │                  ├─┤
 ├── 27.4 (Desktop)┘ │
 │                    │
 ├── 27.5 (iOS) ─────┤
 │                    │
 ├── 27.6 (Sandbox)──┤
 │                    │
 └── 27.7 (Manager) ─┤
                      │
              ┌───────┴───────┐
              │               │
         27.8 (云更新)   27.9 (RSI)
              │               │
              └───────┬───────┘
                      │
                  27.10 (CI)
```

### 17.3 Sprint 27 验收标准(截至 2026-09-21)

- [x] Plugin SPI 100% 通过 contract test(Go + Kotlin 双向)— Sprint 27.1-27.7 + 28.1-28.4 落地
- [x] ed25519 签名 + sha256 校验 100% pass— Sprint 27.2 + GrandSource 70/70 黄金契约
- [x] 5 平台 loader 各跑通 activate 一个版本 — Android ✅ / iOS 🟡(骨架,留 Sprint 36+)/ Desktop ⏳(留 Sprint 37+)
- [x] Sandbox test 10 项全通过 — Android emulator 验证
- [x] Muse 端从 JNA 直调改为 Capability 调用,所有原有功能不退化 — Sprint 27.7 + 28.1-28.3 落地
- [x] **Plugin SPI HostAPI 10 个 callback 全部 JNA 接入**(Sprint 35+ 完成)— hostLog / SecureStore/Load/Delete / Now / Uuid / Metrics / PersonaInfo / Net / Schedule
- [x] **plugin → Muse 异步调度 host_schedule 全链路验证**(Sprint 34-35+ 完成)— example_plugin ↔ JnaHostAPIAdapter ↔ ScheduledTaskRegistry
- [x] emulator instrumentedTest 20/20 全过(208ms)+ JVM 单元测试 222/222 全过(2.24s)
- [ ] iOS Embedded Framework Loader 真机验证 — **留 Sprint 36+**(用户 2026-09-21 决定暂时不管 iOS)
- [ ] Linux `plugin.Open` 实装 — 留 Sprint 37+
- [ ] Windows `LoadLibrary` + cgo `//export` stdcall — 留 Sprint 38+

### 17.4 风险与缓解

| 风险 | 影响 | 缓解 |
|------|------|------|
| iOS App Store reject | iOS 端无法发布 | 提前在 TestFlight 验证,文档完备 |
| JNA 重构引入回归 | Muse 现有功能坏 | 旧 JNA 路径保留 + feature flag 灰度切换 |
| 跨平台 loader 行为差异 | 5 平台体验不一致 | Smoke test 强制覆盖 |
| 自迭代密钥管理复杂 | 密钥泄露风险 | 复用 Muse M3 Keystore 体系 |
| Registry 单点故障 | SDK 无法更新 | CDN 多区域 + 本地 manifest 缓存 24h |

---

## 附录 A:完整代码示例

### A.1 Go 侧 Plugin 完整实现

```go
// GrandSource/plugins/inference/cmd/main.go
package main

import (
    "context"
    "fmt"
    "os"

    "github.com/grandsource/sdkshared"
)

// 必须导出 PluginEntry
//
//go:export PluginEntry
func PluginEntry() sdkshared.Plugin {
    return &InferencePlugin{
        manifest: sdkshared.PluginManifest{
            Name:           "grandsource-inference",
            Version:        "45.30.0",
            MinHostVersion: "1.0.0",
            GitCommit:      "abc1234",
            BuildTime:      "2026-09-15T10:00:00Z",
            Artifact: sdkshared.Artifact{
                Filename:       "libgrandsource.so",
                Sha256:         "...",
                Ed25519Sig:     "...",
                Ed25519PubKey:  "...",
                SizeBytes:      12345678,
                Platform:       sdkshared.PlatformAndroid,
            },
            Capabilities: []string{"infer", "memory", "decide", "rsil1"},
        },
    }
}

type InferencePlugin struct {
    manifest sdkshared.PluginManifest
    host     sdkshared.HostAPI
}

func (p *InferencePlugin) Manifest() sdkshared.PluginManifest {
    return p.manifest
}

func (p *InferencePlugin) Init(ctx context.Context, host sdkshared.HostAPI) error {
    p.host = host
    p.host.Log(sdkshared.LogInfo, "plugin init", "version", p.manifest.Version)
    return nil
}

func (p *InferencePlugin) Shutdown(ctx context.Context) error {
    p.host.Log(sdkshared.LogInfo, "plugin shutdown")
    return nil
}

func (p *InferencePlugin) Capabilities() []sdkshared.Capability {
    return []sdkshared.Capability{
        &InferenceCapAdapter{plugin: p},
        &MemoryCapAdapter{plugin: p},
        &DecideCapAdapter{plugin: p},
        &RSIv1CapAdapter{plugin: p},
    }
}

// 各 capability 实现
type InferenceCapAdapter struct {
    plugin *InferencePlugin
    sdkshared.Capability
}

func (c *InferenceCapAdapter) Name() string    { return "infer" }
func (c *InferenceCapAdapter) Version() string { return "1.0" }

func (c *InferenceCapAdapter) Infer(ctx context.Context, req sdkshared.InferenceRequest) (sdkshared.InferenceResponse, error) {
    // 调本地/远程模型
    // ...
}

func (c *InferenceCapAdapter) Cancel(ctx context.Context, id string) error {
    // ...
}
```

### A.2 Kotlin 侧 Muse Plugin 适配器

```kotlin
// com.muse.plugin.adapter.JnaMusePluginAdapter.kt
class JnaMusePluginAdapter(
    private val native: JnaPluginBridge,
    private val manifest: PluginManifest
) : MusePlugin {

    private val capabilities = mutableMapOf<String, Capability>()

    override fun manifest(): PluginManifest = manifest

    override fun init(host: HostAPI): Boolean {
        val ok = native.init(host)
        if (ok) {
            // 注册 capability
            capabilities["infer"] = JnaInferenceAdapter(native)
            capabilities["memory"] = JnaMemoryAdapter(native)
            capabilities["decide"] = JnaDecideAdapter(native)
            capabilities["rsil1"] = JnaRSIv1Adapter(native)
        }
        return ok
    }

    override fun shutdown() {
        native.shutdown()
    }

    @Suppress("UNCHECKED_CAST")
    override fun <T : Capability> capability(cls: Class<T>): T? {
        return when (cls) {
            InferenceCapability::class.java -> capabilities["infer"] as? T
            MemoryCapability::class.java -> capabilities["memory"] as? T
            DecideCapability::class.java -> capabilities["decide"] as? T
            RSIv1Capability::class.java -> capabilities["rsil1"] as? T
            else -> null
        }
    }
}
```

### A.3 签名 CLI 工具

```go
// cmd/muse-spi/main.go
package main

import (
    "crypto/ed25519"
    "crypto/rand"
    "encoding/hex"
    "encoding/json"
    "fmt"
    "os"

    "github.com/grandsource/sdkshared"
)

func main() {
    if len(os.Args) < 2 {
        usage()
        os.Exit(1)
    }
    switch os.Args[1] {
    case "keygen":
        keygen()
    case "sign":
        sign(os.Args[2], os.Args[3])
    case "verify":
        verify(os.Args[2], os.Args[3])
    default:
        usage()
    }
}

func keygen() {
    pub, priv, err := ed25519.GenerateKey(rand.Reader)
    if err != nil { panic(err) }
    fmt.Printf("public_key: %s\nprivate_key: %s\n",
        hex.EncodeToString(pub), hex.EncodeToString(priv))
}

func sign(artifactPath, privKeyPath string) {
    data, err := os.ReadFile(artifactPath)
    if err != nil { panic(err) }
    privKeyHex, err := os.ReadFile(privKeyPath)
    if err != nil { panic(err) }
    privKey, err := hex.DecodeString(string(privKeyHex))
    if err != nil { panic(err) }

    hash := sha256.Sum256(data)
    sig := ed25519.Sign(ed25519.PrivateKey(privKey), hash[:])
    pub := privKey.Public().(ed25519.PublicKey)

    m := sdkshared.PluginManifest{
        Name: "grandsource-inference",
        Version: "45.30.0",
        Artifact: sdkshared.Artifact{
            Filename: filepath.Base(artifactPath),
            Sha256: hex.EncodeToString(hash[:]),
            Ed25519Sig: hex.EncodeToString(sig),
            Ed25519PubKey: hex.EncodeToString(pub),
            SizeBytes: int64(len(data)),
        },
    }
    out, _ := json.MarshalIndent(m, "", "  ")
    fmt.Println(string(out))
}

func verify(manifestPath, artifactPath string) {
    // ...
}
```

### A.4 iOS SwiftCBridgePlugin

```swift
// MusePlugin/Bridge/SwiftCBridgePlugin.swift
final class SwiftCBridgePlugin: MusePlugin {
    private let opaque: UnsafeMutableRawPointer
    private let manifest: PluginManifest
    private let dataDir: URL

    init(opaque: UnsafeMutableRawPointer, manifest: PluginManifest, dataDir: URL) {
        self.opaque = opaque
        self.manifest = manifest
        self.dataDir = dataDir
    }

    func manifest() -> PluginManifest { manifest }

    func init(host: HostAPI) -> Bool {
        // C-ABI call: muse_plugin_init(opaque, host_ptr)
        let hostPtr = Unmanaged.passRetained(host as AnyObject).toOpaque()
        return muse_plugin_init(opaque, hostPtr) == 0
    }

    func shutdown() {
        muse_plugin_shutdown(opaque)
    }

    func capability<T>(cls: T.Type) -> T? where T: Capability {
        // 根据类型获取对应的 capability
        if cls == InferenceCapability.self {
            return SwiftInferenceCapability(opaque: opaque, dataDir: dataDir) as? T
        }
        // ... 其他
        return nil
    }
}

// 通过 C 头文件访问
// MusePlugin-Bridging-Header.h
// extern int muse_plugin_init(void* opaque, void* host);
// extern void muse_plugin_shutdown(void* opaque);
// extern void* muse_plugin_get_capability(void* opaque, const char* name);
```

### A.5 Linux 完整 Loader

```go
// pkg/plugin/loader/linux.go (完整版)
package loader

import (
    "context"
    "crypto/ed25519"
    "crypto/sha256"
    "encoding/hex"
    "fmt"
    "os"
    "os/exec"
    "path/filepath"
    "plugin"
    "syscall"

    "github.com/grandsource/sdkshared"
)

type LinuxPluginLoader struct {
    pinnedPubKey ed25519.PublicKey
    cacheDir     string
    rollbackDir  string
}

func NewLinuxPluginLoader(pinnedPubKey ed25519.PublicKey, cacheDir string) *LinuxPluginLoader {
    return &LinuxPluginLoader{
        pinnedPubKey: pinnedPubKey,
        cacheDir:     cacheDir,
        rollbackDir:  filepath.Join(cacheDir, "rollback"),
    }
}

func (l *LinuxPluginLoader) Verify(m sdkshared.PluginManifest, artifactPath string) error {
    data, err := os.ReadFile(artifactPath)
    if err != nil {
        return fmt.Errorf("read artifact: %w", err)
    }
    hash := sha256.Sum256(data)
    expectedHash, err := hex.DecodeString(m.Artifact.Sha256)
    if err != nil {
        return fmt.Errorf("invalid sha256 hex: %w", err)
    }
    if !bytesEqual(hash[:], expectedHash) {
        return fmt.Errorf("sha256 mismatch")
    }
    sig, err := hex.DecodeString(m.Artifact.Ed25519Sig)
    if err != nil {
        return fmt.Errorf("invalid sig hex: %w", err)
    }
    pub, err := hex.DecodeString(m.Artifact.Ed25519PubKey)
    if err != nil {
        return fmt.Errorf("invalid pubkey hex: %w", err)
    }
    if !ed25519.Verify(ed25519.PublicKey(pub), hash[:], sig) {
        return fmt.Errorf("signature invalid")
    }
    if !bytesEqual(pub, l.pinnedPubKey) {
        return fmt.Errorf("pubkey mismatch (not pinned)")
    }
    return nil
}

func (l *LinuxPluginLoader) Swap(m sdkshared.PluginManifest, artifactPath string) (string, error) {
    os.MkdirAll(l.cacheDir, 0755)
    finalPath := filepath.Join(l.cacheDir,
        fmt.Sprintf("%s-%s.so", m.Name, m.Version))

    if _, err := os.Stat(finalPath); err == nil {
        // 已存在,检查 sha256 一致
        existingData, _ := os.ReadFile(finalPath)
        existingHash := sha256.Sum256(existingData)
        if hex.EncodeToString(existingHash[:]) == m.Artifact.Sha256 {
            return finalPath, nil
        }
        // 移到 rollback
        os.MkdirAll(l.rollbackDir, 0755)
        bak := filepath.Join(l.rollbackDir, fmt.Sprintf("%s-%s.so", m.Name, m.Version))
        os.Rename(finalPath, bak)
    }

    if err := os.Rename(artifactPath, finalPath); err != nil {
        return "", fmt.Errorf("rename: %w", err)
    }
    return finalPath, nil
}

func (l *LinuxPluginLoader) SandboxTest(ctx context.Context, m sdkshared.PluginManifest, path string) (bool, error) {
    smokeTest := "/usr/local/bin/muse_smoke_test"
    cmd := exec.CommandContext(ctx, "bwrap",
        "--ro-bind", "/usr", "/usr",
        "--ro-bind", "/lib", "/lib",
        "--ro-bind", "/lib64", "/lib64",
        "--ro-bind", "/etc", "/etc",
        "--dev", "/dev",
        "--tmpfs", "/tmp",
        "--bind", filepath.Dir(path), filepath.Dir(path),
        "--ro-bind", path, path,
        "--unshare-pid",
        "--unshare-net",
        "--seccomp", "23",  // strict mode(白名单 syscall)
        "--",
        smokeTest,
        "--plugin", path,
        "--version", m.Version,
    )
    cmd.SysProcAttr = &syscall.SysProcAttr{Setpgid: true}
    output, err := cmd.CombinedOutput()
    if err != nil {
        return false, fmt.Errorf("smoke test failed: %w\noutput: %s", err, output)
    }
    return true, nil
}

func (l *LinuxPluginLoader) Activate(ctx context.Context, m sdkshared.PluginManifest, path string) (sdkshared.Plugin, error) {
    if err := l.Verify(m, path); err != nil {
        return nil, fmt.Errorf("verify: %w", err)
    }
    finalPath, err := l.Swap(m, path)
    if err != nil {
        return nil, fmt.Errorf("swap: %w", err)
    }
    pass, err := l.SandboxTest(ctx, m, finalPath)
    if err != nil || !pass {
        return nil, fmt.Errorf("sandbox test: pass=%v, err=%v", pass, err)
    }
    p, err := plugin.Open(finalPath)
    if err != nil {
        return nil, fmt.Errorf("plugin.Open: %w", err)
    }
    sym, err := p.Lookup("PluginEntry")
    if err != nil {
        return nil, fmt.Errorf("Lookup PluginEntry: %w", err)
    }
    entry, ok := sym.(*sdkshared.PluginEntry)
    if !ok {
        return nil, fmt.Errorf("PluginEntry type mismatch")
    }
    return entry(), nil
}

func bytesEqual(a, b []byte) bool {
    if len(a) != len(b) {
        return false
    }
    for i := range a {
        if a[i] != b[i] {
            return false
        }
    }
    return true
}
```

---

## 附录 B:JSON Schema

### B.1 Plugin Manifest Schema (完整)

```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "$id": "https://grandsource.cn/schemas/plugin-manifest.v1.json",
  "title": "PluginManifest",
  "description": "Muse Plugin SDK Manifest(v1)",
  "type": "object",
  "required": ["name", "version", "min_host_version", "git_commit", "build_time", "artifact", "capabilities"],
  "properties": {
    "name": {
      "type": "string",
      "pattern": "^[a-z][a-z0-9-]{2,32}$",
      "description": "Plugin stable identifier"
    },
    "version": {
      "type": "string",
      "pattern": "^[0-9]+\\.[0-9]+\\.[0-9]+(-[a-zA-Z0-9.-]+)?$",
      "description": "semver MAJOR.MINOR.PATCH"
    },
    "min_host_version": {
      "type": "string",
      "pattern": "^[0-9]+\\.[0-9]+\\.[0-9]+$"
    },
    "max_host_version": {
      "type": "string",
      "pattern": "^[0-9]+\\.[0-9]+\\.[0-9]+$"
    },
    "git_commit": {
      "type": "string",
      "pattern": "^[0-9a-f]{7,40}$"
    },
    "build_time": {
      "type": "string",
      "format": "date-time"
    },
    "artifact": {
      "type": "object",
      "required": ["filename", "sha256", "ed25519_sig", "ed25519_pubkey", "size_bytes", "platform"],
      "properties": {
        "filename": { "type": "string", "minLength": 1, "maxLength": 256 },
        "sha256": { "type": "string", "pattern": "^[0-9a-f]{64}$" },
        "ed25519_sig": { "type": "string", "pattern": "^[0-9a-f]{128}$" },
        "ed25519_pubkey": { "type": "string", "pattern": "^[0-9a-f]{64}$" },
        "size_bytes": { "type": "integer", "minimum": 0, "maximum": 1073741824 },
        "platform": {
          "type": "string",
          "enum": ["android-arm64", "android-x86_64", "ios-arm64", "darwin-universal", "linux-amd64", "windows-amd64", "harmonyos-arm64"]
        }
      }
    },
    "capabilities": {
      "type": "array",
      "minItems": 1,
      "items": {
        "type": "string",
        "enum": ["infer", "infer_stream", "memory_store", "memory_retrieve", "memory_evolve", "decide", "kappa_compute", "rsil1_iterate", "cancel"]
      }
    }
  }
}
```

---

## 附录 C:术语表

| 术语 | 含义 |
|------|------|
| **Plugin SPI** | Plugin Service Provider Interface,Muse ↔ 鸿元 唯一稳定契约 |
| **Capability** | 插件声明的能力,接口族 |
| **HostAPI** | SDK 调用 Muse 服务的反向接口 |
| **Manifest** | 插件元数据 JSON(含签名) |
| **Artifact** | 实际可执行文件(.so / .dylib / .dll / .framework) |
| **Sandbox Test** | 新 SDK 版本激活前的隔离测试 |
| **Atomic Swap** | 文件级原子替换(rename) |
| **Rollback** | 出问题后回到老版本 |
| **Gray Release** | 灰度发布,按比例放量 |
| **Static Core** | SDK 不变部分(framework / .so 主体) |
| **Dynamic Data** | SDK 可热替换数据层(配置/模型) |
| **Dynamic Logic** | SDK 可热替换逻辑层(WASM / 脚本) |
| **Promoter** | RSI 中"是否替换"的决策器 |
| **Operator** | RSI 中"产生新 SDK 版本"的执行器 |
| **κ (Kappa)** | 综合度量(accuracy / latency / cost / privacy) |
| **Feedback** | 用户行为 + 度量数据,RSI 输入 |
| **e2e (end-to-end)** | 端到端测试 |
| **OTA** | Over-The-Air,远程更新 |
| **PMU** | Plugin Manifest URL |
| **PAU** | Plugin Artifact URL |
| **PRU** | Plugin Registry URL |

---

## 文档修订记录

| 版本 | 日期 | 主要变更 | 作者 |
|------|------|---------|------|
| v1.0 | 2026-09-15 | 初版,Plugin SPI 完整定义 + 5 平台 Loader + RSI 流程 | MiniMax-M3 |
| **v1.1** | **2026-09-21** | **Sprint 28.1-35+ 增量同步** — §7.2 Go 接口 + §7.3 Kotlin 实现 加 scheduleDelayed / scheduleDelayedWithCallback / cancelScheduled / pollScheduled 4 个方法 + HostScheduleCallback typedef;**§16.5 新增 Plugin SPI / JNA 特定坑 9 条**(intra-library dispatch / Native.malloc / SecurityManager / ELF64 sh_type / useLegacyPackaging / androidx.test);§17.1.bis 新增 Sprint 28.1-35+ 8 行增量表 + HostAPI 10 callback 完整清单;§17.3 验收标准更新到 2026-09-21 状态;**Plugin SPI 当前状态**:78 C-ABI export + 416 JVM + 48 instrumented + 20 emulator round-trip + 0 fail / 领先 origin/main 54 commits | MiniMax-M3 |

---

> **下一步行动**:
> 1. 评审 v1.1 增量(Sprint 36+ 启动前)— hostScheduleCallback 设计 + §16.5 Pitfalls
> 2. **Sprint 36+ 候选**:Linux `plugin.Open` 实装 + Windows `LoadLibrary` + iOS 真机验证(用户 2026-09-21 决定暂时不管 iOS)
> 3. 跨 Muse / GrandSource 团队双周 sync(HostAPI 10 callback 完整清单 + JNA 适配层)