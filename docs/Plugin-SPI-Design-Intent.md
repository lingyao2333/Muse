# Plugin SPI + Local-First RSI 设计意图书

> **版本**:v1.0 (2026-09-15,初版)
> **读者**:Muse 团队 + 鸿元 SDK 团队
> **目的**:在进入 Sprint 27 实装前,把"用户真实意图 + 思路演进 + 推荐方案 + 对原文档的修正"整理成一份可评审的设计意图书,作为后续所有实装的依据
> **配套文档**:
> - [`Plugin-SPI-Architecture.md`](./Plugin-SPI-Architecture.md) — 当前架构文档(待按本意图书修正)
> - [`ARCHITECTURE_BOUNDARIES.md`](./ARCHITECTURE_BOUNDARIES.md) — 三仓关系 + 三轴判定
> - 鸿元 `docs/grand-redesign-v3.md §12` v46+ 聚合路线图

---

## 目录

1. [用户真实意图](#1-用户真实意图)
2. [思路演进与关键决策](#2-思路演进与关键决策)
3. [推荐方案:Local-First 三模式](#3-推荐方案local-first-三模式)
4. [Plugin SPI 核心架构](#4-plugin-spi-核心架构)
5. [iOS 方案详解](#5-ios-方案详解)
6. [对原 Plugin-SPI-Architecture.md 的修正](#6-对原-plugin-spi-architecturemd-的修正)
7. [核心原则](#7-核心原则)
8. [下一步行动](#8-下一步行动)

---

## 1. 用户真实意图

### 1.1 Muse 与 SDK 的边界(明确分离)

**Muse(主程序)**:
- 负责**用户业务**:**登录、注册、消息、个人信息配置、persona 自档案 / 他人档案**
- 偏用户业务线,稳定不变
- 永远不发版来响应"模型升级"

**鸿元 SDK(插件)**:
- 负责**AI 能力**:**本地模型、远程模型、记忆系统、决策规则、RSI 引擎**
- 偏基座能力,**可热替换**
- 这是 RSI 的承载体

### 1.2 SDK 热替换的核心诉求

SDK 必须**热更新、自动更新**,包括但不限于:
- **云更新**(可选模式):从 GrandSource CDN push 新版本
- **应用内自我迭代更新**(主模式):用户使用过程中自动进化
- **用户主动导入**(辅助模式):用户主动下载/更换本地模型

**关键约束**:**任何一次 SDK 进化都不应该强制 Muse 重新发版**。

### 1.3 RSI 的本质 = 用户使用中进化(不是服务器 push)

> 用户原话:"和服务器没关系啊。是用户在不断使用过程中进化。"

- RSI 在**用户设备本地**发生,不在云端
- 用户的反馈(接受/拒绝/修改/隐式行为)是训练信号
- **用户数据永不离开设备**(隐私优先)
- App Store 永远不需要知道发生了什么
- 每个用户有**自己独立的进化轨迹**

### 1.4 用户主动控制(可选项)

> 用户原话:"如果用户主动去下载/更换本地的模型,我应该不需要重新发版吧"

- 用户可以**主动**下载/导入/更换本地模型
- 用户可以**重置**到内置默认
- 这些都是普通 iOS app 标准能力,**不需要 App Store 特殊审核**
- 不需要发版

### 1.5 iOS 是一等公民

- 必须**完整支持 iOS**,不能有任何降级
- 所有 RSI 能力在 iOS 上必须**全功能**实现
- iOS App Store 政策**不能成为 RSI 的障碍**

---

## 2. 思路演进与关键决策

### 2.1 起步:沙箱自更新(2026-09-15 早)

**问题**:Android/iOS/Linux/Mac/Windows 能否创建内置沙箱,沙箱内自我迭代和自我更新?

**初步答案**:
- 沙箱:5 平台都能做,能力 Linux > macOS ≈ Windows > Android > iOS
- 自更新 binary:mobile 严苛,desktop 宽松
- 真正的瓶颈:**mobile 端做不出完整的 RSI**

### 2.2 收敛:SDK 自更新 / 动态加载(2026-09-15 中)

**用户判断**:"或者不完全自更新,仅自更新 sdk 或者动态加载"

**确认**:这个范围**务实得多**,5 平台都能做:
- SDK / 组件自更新:Chrome、VS Code、ICU 等成熟方案
- 动态加载新模块:OSGi、Go plugin、JVM、JS bundle
- ML 模型 / Prompt 热替换:**最大公约数,全平台可行**

### 2.3 架构定型:Plugin SPI(2026-09-15 晚)

**用户定义**:
> 主函数或者说主本体(muse) 专门负责主要业务的处理
> 辅助函数或者说组件或者说插件或者说 SDK,这部分负责本地模型、远程模型、记忆系统等鸿元基座目的
> 因为要做到 RSI,所以这部分得热更新、自动更新

**定型架构**:
- **Plugin SPI 架构**(主程序 + 插件层)
- 已被 VSCode / Chrome / Eclipse / IntelliJ 等大规模验证
- 5 平台走同一份 SPI,差异只在 Loader

### 2.4 关键澄清 1:RSI ≠ 服务器 push

**用户的修正**:"和服务器没关系啊。是用户在不断使用过程中进化"

**澄清**:
- 原文档过度强调"云更新"
- 实际上 RSI 是**本地驱动**的:用户行为 → 本地累积 → 本地训练 → 本地签名 → 本地 swap
- **服务器不是 RSI 的必要组件**,而是可选增强(Hybrid 模式)

### 2.5 关键澄清 2:用户主动导入不需要发版

**用户的确认**:"如果用户主动去下载/更换本地的模型,我应该不需要重新发版吧"

**确认**:
- 用户主动导入 = 简单的"下载文件 + 验签 + atomic swap + 激活"
- 这是普通 iOS app 标准能力,不需要 App Store 特殊审核
- 不需要发版

### 2.6 关键澄清 3:iOS 不是障碍

**关键认知**:
- iOS App Store 政策禁止"下载代码并 dlopen"
- 但允许"下载数据文件"(JSON / CoreML / WASM)
- 所有 RSI 产物都是**数据**(模型/配置/规则),不是代码
- iOS 上 RSI 是**最优解**,因为它强制做正确的事:代码稳定 + 数据流动

---

## 3. 推荐方案:Local-First 三模式

### 3.1 三模式总览

| 模式 | 触发者 | 数据来源 | 服务器依赖 | 默认 |
|------|-------|---------|-----------|------|
| **模式 1:本地 RSI 训练** | 系统自动(累积 feedback)| 本地设备训练 | **无** | ✅ **默认主路径** |
| **模式 2:用户主动导入** | 用户主动 | 用户下载/导入 | 无 | 辅助功能 |
| **模式 3:Hybrid 云同步** | 用户 opt-in | 本地 + 云端聚合 | 可选 | ❌ 默认关闭 |

### 3.2 模式 1:本地 RSI 训练(主)

**触发**:累积 N 条 feedback(默认 100 条,可配置)

**完整流程**:
```
用户日常使用 iOS Muse app
 │
 ├─ Persona 推荐 → 用户接受/拒绝/修改(隐式 + 显式反馈)
 ├─ 路由选择 → 本地/云端
 ├─ 对话交互 → κ 度量上升/下降
 │
 ↓
本地累积 feedback(加密存储,App 沙箱内)
 │
 ↓
RSIv1 Capability.Iterate(feedback_batch)触发
 │
 ├─ Promoter 决策(基于本地 κ)
 │   κ_overall >= 0.7 且 variance < 0.2 → 触发迭代
 │
 ├─ Operator 在设备上训练
 │   ├─ CoreML MLUpdateTask(iOS)
 │   ├─ TFLite / ONNX(Android/Desktop)
 │   ├─ 产出:l1_v1.24.mlmodelc
 │   └─ 产出:promoter_v1.24.json
 │
 ├─ 本地 ed25519 签名
 │   ├─ 私钥 Muse 启动时生成,SecureStore 加密存储
 │   ├─ 公钥 pinned 到 SDK 端
 │   └─ 不跨设备同步
 │
 ├─ atomic swap 写入本地
 │   ├─ Application Support/plugins/v1.24/
 │   ├─ 老的备份到 rollback/
 │   └─ active.json 更新
 │
 ↓
下次 Muse inference加载新 model
 │
 ↓
用户感知:推荐更准、路由更对、κ上升
```

**关键特性**:
- ✅ 0 网络请求
- ✅ 0 服务器依赖
- ✅ 数据不离开设备
- ✅ App Store 不知情
- ✅ 用户无感知停机

### 3.3 模式 2:用户主动导入(辅)

**触发方式**(iOS):
| 触发 | 用户动作 | 技术实现 |
|------|---------|---------|
| Safari 下载 | 点链接 → "Open in Muse" | UIDocumentPickerViewController |
| Files App | 拖入 Muse 文件夹 | Drag & Drop / Share Sheet |
| AirDrop | 别人发来 → 选 Muse 接收 | AirDrop 接 →导入 |
| 粘贴 URL | Muse 内粘贴 URL | URLSession 下载 |

**完整流程**:
```
用户主动触发
 │
 ├─ 用户从 Safari/Files/AirDrop 拿到 .mlmodelc 文件
 ├─ 系统弹出"Open in Muse"对话框
 │
 ↓
Muse 端 UIDocumentPickerViewController 接收
 │
 ├─ security-scoped resource 访问
 ├─ 复制到 Application Support/Models/user_imports/
 ├─ 验签(可选,如果用户给了 manifest)
 ├─ 写入 user_models.json
 │
 ↓
用户在 Settings > AI Models 列表中看到新模型
 │
 ↓
选择激活 → atomic swap → 加载新 model
```

**用户 UI**(示意):
```
┌─────────────────────────────────┐
│ Muse Settings > AI Models │
├─────────────────────────────────┤
│ 当前激活: │
│  ● model_v45.28.mlmodelc │
│    本地进化版本 · κ 0.88 │
│ │
│ 备选模型: │
│  ○ model_v45.27.mlmodelc │
│    内置版本 · κ 0.65 │
│  ○ model_qwen_7b.mlmodelc │
│    2026-09-10 导入 · κ 0.72 │
│  ○ model_llama_8b.mlmodelc │
│    2026-09-12 导入 · κ 0.79 │
│ │
│ [+导入新模型] │
│ [重置为内置默认] │
└─────────────────────────────────┘
```

### 3.4 模式 3:Hybrid 云同步(可选)

**触发**:用户显式 opt-in(隐私设置里勾选"参与云端聚合")

**完整流程**:
```
用户 opt-in
 │
 ↓
本地训练 → 产出
 │
 ├─ 本地签名 → push 到 GrandSource(去标识化)
 ├─ GrandSource 聚合多个用户的反馈(联邦学习风格)
 │
 ↓
训练"全局基础模型"
 │
 ↓
可选地推回用户设备(用户可拒绝)
 │
 ↓
用户可以在本地 base model + 个性化模型之间切换
```

**默认关闭**,需要用户明确同意。**不是 RSI 主路径**,只是可选增强。

### 3.5 三模式的共同基础

无论哪个模式,**底层机制完全相同**:
1. 训练/获取新数据(模型/配置/规则)
2. ed25519 签名
3. atomic swap 写入本地
4. Sandbox test(可选,本地模式可跳过)
5. 激活新 Plugin / 加载新数据

**Plugin SPI 架构 + 跨平台 Loader 是不变的**。变的只是数据来源。

---

## 4. Plugin SPI 核心架构

### 4.1 三层架构(不变)

```
┌─────────────────────────────────────────────────────────────┐
│ 第 1 层:Muse Main Body(用户业务层)│
│ 编译进 app,绝不自改 │
│  ├─ Auth / Register / Login │
│  ├─ Persona Management │
│  ├─ Chat / Messaging / Stream │
│  ├─ Settings / Profile │
│  └─ Plugin Manager │
└─────────────────────────────────────────────────────────────┘
 │
 │ Plugin SPI(稳定契约)
 ↓
┌─────────────────────────────────────────────────────────────┐
│ 第 2 层:鸿元 SDK Plugin(可热替换层)│
│  ├─ Plugin Manifest │
│  ├─ Capability 实现(Inference / Memory / Decide / RSIv1)│
│  ├─ Static Core(不变)│
│  │   ├─ JNI/JSC bridge │
│  │   ├─ CoreML/TFLite 推理主循环 │
│  │   └─ Memory scaffold │
│  └─ Dynamic Data + Logic(可热替换)│
│ ├─ promoter_v*.json │
│ ├─ kappa_v*.json │
│ ├─ l1_v*.mlmodelc / .tflite / .onnx │
│ └─ rules_v*.wasm │
└─────────────────────────────────────────────────────────────┘
 │
 │ 平台原生 ABI
 ↓
┌─────────────────────────────────────────────────────────────┐
│ 第 3 层:Runtime(沙箱化执行层)│
│  ├─ Android: .so + JNA │
│  ├─ iOS: embedded .framework + dlopen │
│  ├─ macOS: .framework + sandbox-exec │
│  ├─ Linux: .so + dlopen + namespaces │
│  └─ Windows: .dll + LoadLibrary │
└─────────────────────────────────────────────────────────────┘
```

### 4.2 核心契约(不变)

| 契约 | 说明 |
|------|------|
| `Plugin` 接口 | Muse 能 load 的所有 SDK 实现的统一入口 |
| `PluginManifest` | 版本 + 签名 + capabilities 声明 |
| `Capability` 接口族 | 9 个子接口(infer / memory / decide / rsil1 等) |
| `HostAPI` 接口 | SDK 反向调用 Muse 服务 |
| `ed25519` 签名 | 跨版本稳定性承诺(Major.Minor 强兼容) |

**契约稳定性**:
- Major.Minor 强兼容
- Patch 自由
- Major 升级需协调

### 4.3 5 平台统一(不变)

| 平台 | Plugin Loader | 沙箱 |
|------|--------------|------|
| Android | System.loadLibrary + JNA | Process sandbox + SELinux |
| iOS | Embedded framework + dlopen | GCD + 内存限制 |
| macOS | plugin.Open + dlopen | sandbox-exec SBPL |
| Linux | plugin.Open + dlopen | bubblewrap + seccomp |
| Windows | LoadLibrary + GetProcAddress | Job Object |

---

## 5. iOS 方案详解

### 5.1 iOS App Store 政策盲区

| 行为 | 政策 | Muse 做法 |
|------|------|---------|
| 下载 `.dylib` / `.framework` 并 dlopen | ❌ 2.5.2/2.5.3 禁止 | **不做**(改 App Store 发版) |
| 下载 `.mlmodelc` | ✅ 数据,允许 | **做**(本地训练 / 用户导入)|
| 下载 `.json` 配置 | ✅ 数据,允许 | **做**(promoter / κ 配置)|
| 下载 `.wasm` | ✅ WASM,允许 | **做**(决策规则)|
| 在 WKWebView 跑 JS | ✅ 允许 | **做**(可选,某些决策逻辑)|

**关键洞察**:**所有 RSI 产物都是数据文件,iOS 不管 app 用了什么数据,只管 app 是不是下载了新代码。**

### 5.2 iOS 上的 RSI 等价物

| RSI 组件 | iOS 实现 |
|---------|---------|
| 推理循环 | CoreML inference loop(framework 内)|
| 训练 | CoreML MLUpdateTask(设备上)|
| 模型 | .mlmodelc(可热替换)|
| 配置 | JSON(可热替换)|
| 规则 | WASM(可热替换)|
| 签名 | CryptoKit ed25519 |
| 沙箱 | App 沙箱(Application Support / Documents)|
| atomic swap | .tmp + rename |

### 5.3 用户导入的 4 种触发方式

iOS 上所有方式都是**普通 iOS app 标准能力**:

```swift
// UIDocumentPickerViewController
let picker = UIDocumentPickerViewController(
    documentTypes: ["com.apple.coreml.model", "public.data"],
    in: .import
)
picker.delegate = self
present(picker, animated: true)

// Share Sheet 接 Open in
// Info.plist 注册 CFBundleDocumentTypes

// AirDrop 接
// 系统自动弹"Open in Muse"

// 粘贴 URL
URLSession.shared.download(from: url)
```

---

## 6. 对原 Plugin-SPI-Architecture.md 的修正

### 6.1 必须改的章节

| 章节 | 当前内容 | 改为 | 优先级 |
|------|---------|------|-------|
| **§3.3 控制流图(RSI 闭环)** | "Feedback → CDN → MuseCloud" | "Feedback → 本地累积 → 本地训练 → 本地签名 → 本地 swap" | P0 |
| **§13.1 云更新流程** | 主路径 | 改为 §13.5,**降级为可选项** | P0 |
| **§13.2 应用内自迭代流程** | 第二路径 | **升级为主路径**,强化"本地"措辞 | P0 |
| **§5.5 注册中心协议** | 默认启用 | 标 **OPTIONAL**:仅 Hybrid 模式用 | P1 |
| **§1.1 现状问题** | 第4 项"无 iOS 等价路径" | 重写:iOS 本来就支持本地 RSI,问题改为"无显式三模式支持" | P1 |

### 6.2 新增的章节

| 新章节 | 内容 | 优先级 |
|--------|------|-------|
| **§11.6 数据来源三模式** | 明确三种来源:本地训练 / 用户导入 / Hybrid 云同步 | P0 |
| **§13.3 用户主动导入流程** | 用户从 Safari / Files / AirDrop 导入 .mlmodelc | P0 |
| **§13.4 Hybrid 模式** | 本地为主 + 可选云增强(联邦学习风格)| P1 |

### 6.3 不变的章节

| 章节 | 为什么不变 |
|------|-----------|
| §2 设计目标 | 仍然成立 |
| §4 Plugin SPI 契约 | 契约面不变 |
| §5.1-5.4 Manifest /签名 | 签名机制不变,只是签名方变化(从团队 → 每实例)|
| §6 Capability 子接口 | 接口不变 |
| §7 HostAPI | 不变 |
| §9 跨平台 Plugin Loader | 不变 |
| §10 Sandbox Test | 不变(本地 smoke test)|
| §11.1-11.5 SDK 三层架构 | 不变 |
| §12 iOS 方案 | 不变 |
| §14 现有 JNA 代码迁移 | 不变 |
| §17 Sprint 计划 | 略调整(§13.x 编号变化)|

### 6.4 改动清单

```
P0(必做):
- §3.3 控制流图:去除"CDN / MuseCloud"主路径
- §13.1 + §13.2 章节顺序倒置,本地为主路径
- §13.3 标题改为"用户主动导入流程"(原 13.3 是灰度发布)
- §13.4 标题改为"Hybrid 模式"(原 13.4 是回滚机制)
- §13.5 标题改为"云同步(可选)"(原 13.5 不存在)
- §13.6 标题改为"灰度发布与回滚"
- 新增 §11.6 数据来源三模式(在 §11.5 之后)
- 新增 §13.3 用户主动导入流程

P1(配套):
- §5.5 注册中心协议:头部加"OPTIONAL"
- §1.1 第4 问题重写
- §15 CI/CD 增加"本地模式"发布路径
- §16 Pitfalls 补充本地模式特定坑(keypair 管理、本地算力上限)
```

---

## 7. 核心原则

### 7.1 代码稳定 + 数据流动

| 层 | 稳定性 | 更新频率 |
|---|--------|---------|
| **Static Core**(framework / .so 主体) | 跨 Major 版本不变 | 跟 app 发版 |
| **Dynamic Data**(模型 / 配置) | 跨 Minor 版本兼容 | RSI 高频 |
| **Dynamic Logic**(WASM / 规则) | 跨 Minor 版本兼容 | RSI 中频 |

**原则**:"怎么做"稳定不变,"做什么"动态优化。

### 7.2 本地优先(Local-First)

- RSI 默认在本地发生
- 服务器是可选增强,不是必需
- 用户数据不离开设备
- 每个用户有独立进化轨迹

### 7.3 用户控制

- 用户可以主动导入模型
- 用户可以重置到内置默认
- 用户可以拒绝云同步(opt-in)
- 用户可以删除任何已激活模型

### 7.4 隐私优先

- 本地训练 = 数据不出设备
- 沙箱测试 = 模型跑在隔离环境
- ed25519 签名 = 防伪来源
- 用户密钥本地生成 + SecureStore 加密

### 7.5 iOS 一等公民

- 所有 RSI 能力在 iOS 上全功能实现
- 不依赖任何私有 API
- App Store 合规
- iOS 不允许的事(iOS 端不做),iOS 允许的事(iOS 端全做)

---

## 8. 下一步行动

### 8.1 立即行动(本周)

- [ ] 评审本设计意图书
- [ ] 评审 [Plugin-SPI-Architecture.md](./Plugin-SPI-Architecture.md) 的 §6.4 改动清单
- [ ] 决策:确认 P0 章节改动范围

### 8.2 文档修正(下周一)

- [ ] 按 §6.4 清单修改 Plugin-SPI-Architecture.md
- [ ] 新增 §11.6 数据来源三模式
- [ ] 新增 §13.3 用户主动导入流程
- [ ] 倒置 §13.1 / §13.2 主次

### 8.3 Sprint 27 启动(下周二)

- [ ] Sprint 27.1 — Plugin SPI 契约定义(Go + Kotlin 双侧 + Manifest Schema)
- [ ] Sprint 27.2 — ed25519 签名协议 + Manifest(适配"每实例自签")
- [ ] Sprint 27.3 — Android Plugin Loader
- [ ] Sprint 27.4 — Desktop Plugin Loader
- [ ] Sprint 27.5 — iOS Plugin Loader + Embedded Framework
- [ ] Sprint 27.6 — Sandbox Test 框架
- [ ] Sprint 27.7 — Plugin Manager + Capability 路由
- [ ] Sprint 27.8 — **本地 RSI 引擎**(取代原"云更新流程")
- [ ] Sprint 27.9 — **用户主动导入 + UI**
- [ ] Sprint 27.10 — Hybrid 模式(可选,延后)

### 8.4 关键里程碑

| 里程碑 | 日期 | 标志 |
|--------|------|------|
| 设计意图书冻结 | 本周末 | 本文评审通过 |
| 文档修正完成 | 下周一 | Plugin-SPI-Architecture.md v2.0 |
| 契约层完成 | Sprint 27.1 末 | Go + Kotlin 双侧编译通过 |
| Loader 完成 | Sprint 27.7 末 | 5 平台 native load 验证 |
| **本地 RSI 单闭环** | **Sprint 27.8 末** | **feedback → 训练 → 签名 → swap → 激活** |
| 用户导入 UI | Sprint 27.9 末 | iOS Simulator 实装 |
| CI 全绿 | Sprint 27.10 末 | 5 平台 e2e |

---

## 文档修订记录

| 版本 | 日期 | 主要变更 | 作者 |
|------|------|---------|------|
| v1.0 | 2026-09-15 | 初版,捕获用户真实意图 + 思路演进 + 推荐方案 | MiniMax-M3 |

---

> **核心立场**:
> 用户的 RSI 不是一个"云端 push"的架构,也不是一个"App Store 发版"的架构。
> 它是**用户在用的过程中,app 本地进化、数据流动、代码稳定**的架构。
> iOS 不是障碍,而是**强制你做正确的事**的伙伴。
> 服务器不是 RSI 的必要组件,而是**可选的增强**。
> 用户才是 RSI 的真正驱动者。