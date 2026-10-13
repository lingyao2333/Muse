# 灵犀 (Muse) 文档地图

> **新人第一站**：clone 完仓库后，从这里开始看。

灵犀是"个人智慧伴侣"——培育专属于你的"人格"，数据 100% 本地，端到端加密，三端纯原生。

---

## 📚 文档分层

| 层 | 文件 | 受众 | 何时读 |
|---|---|---|---|
| **理念层** | [`../README.md`](../README.md) | 所有人 | 5 分钟了解产品 |
| **规约层** | [`../SPEC.md`](../SPEC.md) | 架构师 / owner | 拍板前必读 |
| **协作层** | [`../AGENTS.md`](../AGENTS.md) | 协作者 | 加入团队前 |
| **架构层** | [`ARCHITECTURE_BOUNDARIES.md`](ARCHITECTURE_BOUNDARIES.md) | 架构师 / 跨仓开发者 | 涉及多仓改动前 |
| **实施层** | [`MVP_PATH.md`](MVP_PATH.md) | 开发者 | 准备开工 |
| **测试层** | [`TESTING-GUIDE.md`](TESTING-GUIDE.md) | 开发 / 测试 | **开工前先看这里** |
| **测试层** | [`MULTIMODAL-TESTING.md`](MULTIMODAL-TESTING.md) | 开发 / 测试 | 图片 / 语音链路 |
| **发布层** | [`RELEASE-CHECKLIST.md`](RELEASE-CHECKLIST.md) | owner / 发布负责人 | 发版前 |
| **协议层** | [`../../MuseCloud/docs/INTEGRATION_MUSE.md`](../../MuseCloud/docs/INTEGRATION_MUSE.md) | 客户端开发者 | 接入 muse-cloud |
| **专题层** | [`architecture/`](architecture/) | 领域工程师 | 各专项 |
| **变更层** | [`../CHANGELOG.md`](../CHANGELOG.md) | 所有人 | 每次升级看 |

---

## 🏗️ 架构专题（[`architecture/`](architecture/)）

| 文件 | 内容 | 负责角色 |
|---|---|---|
| [`data-model.md`](architecture/data-model.md) | Room/SQLCipher schema，Persona/Session/Message/MemoryItem 数据结构 | Android 工程师 |
| [`crypto-spec.md`](architecture/crypto-spec.md) | 加密落地细节：Argon2id 参数、BIP39 路径、AES-GCM nonce、X25519 envelope | 安全工程师 |
| [`inference-routing.md`](architecture/inference-routing.md) | 推理路由决策矩阵：fast/orchestration/cloud 三路选择规则 | 客户端 + 基座 owner |
| [`cross-session-continuity.md`](architecture/cross-session-continuity.md) | 跨会话连续性成熟度评估 + 6 个修复断点 + 三层数据流设计 (draft) | Muse 团队 + 基座 owner |

---

## 🔗 跨仓引用

灵犀不是孤岛——它依赖两个外部仓：

| 外部仓 | 提供 | 引用位置 |
|---|---|---|
| [`../../GrandSource/`](../../GrandSource/) | AI Agent Runtime 基座（AAR + DLL + 41 个 C-ABI 导出） | `android/core/hongyuan/` 通过 AAR 消费 |
| [`../../MuseCloud/`](../../MuseCloud/) | 灵犀个人 SaaS（auth / sync / token / metering） | `android/core/sync/` 通过 REST API 消费 |
| [`../../museCloud-admin-web/`](../../museCloud-admin-web/) | 后管 UI（运营用，与终端用户体验无关） | 仅内部运营 |

**关键边界判定**：见 [`ARCHITECTURE_BOUNDARIES.md`](ARCHITECTURE_BOUNDARIES.md)

---

## 🤖 协作角色（[`.harness/reins/`](../.harness/reins/)）

灵犀的 agent 编排系统，按角色分配任务：

| 角色 | 职责 | 何时唤醒 |
|---|---|---|
| `agent.md`（Orchestrator） | 任务分发 / 协调 | 每次任务启动 |
| `developer` | 实现代码 | 接到实现类任务 |
| `tester` | 测试 / 隐私审计 | 接到测试任务 / 重大变更前 |
| `code-reviewer` | 代码审查 | 提交 PR 时 |
| `persona-expert` | 人格引擎设计 | 涉及人格/记忆/隐私的决策 |
| `inference-expert` | 推理路由 / 模型选型 | 涉及 fast_path / orchestration_path / 性能 |

每个角色的领域知识在 [`.harness/docs/`](../.harness/docs/) 下：
- [`persona-protocol.md`](../.harness/docs/persona-protocol.md)
- [`inference-routing.md`](../.harness/docs/inference-routing.md)

---

## 📋 实施路线图

按 [`../SPEC.md §11`](../SPEC.md#11-里程碑) 的里程碑顺序（2026-09-20 状态）：

| 阶段 | 目标 | 当前状态 | 关键产物位置 |
|---|---|---|---|
| **M0** | 基座 AAR 冒烟通过 | ✅ 完成（2026-09-07） | `GrandSource/dist/hongyuan-sdk.aar` |
| **M1** | 安卓骨架 + Compose 壳 + 接 AAR | ✅ 完成（2026-09-07） | 9 module → 20 module(`android/`) |
| **M2** | 最小闭环：断网完成带记忆对话 | ✅ 完成（2026-09-08） | `feature/chat` + `feature/persona` + `MemoryRepository` |
| **M3** | 加密完善 + 隐私测试 | ✅ 完成（2026-09-09） | `:core:crypto` Argon2id + BIP39 + SaaSKeyWrapper + `:core:memory` SQLCipher |
| **M4** | muse-cloud MVP + 安卓 sync 客户端 | ✅ 双侧完成（云 09-09,端 09-17） | 云：`MuseCloud/` v40.7.0;端：`:feature:sync` + `:core:plugin/cloud` |
| **M5** | iOS / HarmonyOS 复刻 | 🟡 iOS 骨架（09-16）/ HarmonyOS ⏳ | `ios/MuseApp/` + `ios/MuseCore/` 16 文件 1862 行;`harmonyos/` 仅 README |
| **Sprint 27** | Plugin SPI + Local RSI Engine | ✅ 完成（2026-09-16） | `:core:plugin/` 13 文件 + 116 测试用例 + Ed25519 androidTest |
| **Sprint 27.10+27.12+27.13** | Cloud Sync 隐私优先 + Self-reflection | ✅ 完成（2026-09-16） | `:core:plugin/cloud/` + `:feature:settings/SelfReflection` |
| **Sprint 27.14+27.15** | iOS CoreML LoRA cgo + Compose CloudSync UI | 🟡 iOS 骨架入栈 | `ios/MuseCore/MuseCoreLoRA` + `MuseCoreRSI` + `MuseCorePlugin` |
| **Sprint 28.1** | PluginManager 接入 + RegisterExternal API | ✅ 完成（2026-09-18） | aar v45.32-sprint28.1 + 9 unit test |
| **Sprint 36-38+** | Plugin SPI 10 callback + Capability + Integrity | ✅ 完成（2026-09-21） | `:core:plugin/` CapabilityDispatcher + 双层防御;emulator 10/10 PASS |
| **Sprint 39** | 生产 MuseHostApi(host_net 最后一公里)+ Release 打包链路 | ✅ 完成（2026-09-22） | 16 unit + R8 release 签名 |
| **Sprint 40** | PluginManager → PluginTaskDispatcher + 生产 keystore 流水线 | ✅ 完成（2026-09-22） | `PluginDelegateSink` + `muse-release-production.jks`(RSA 4096)+ verify-release-store.ps1 |
| **Sprint 41** | ~~AI 模型设置页(本地 GGUF + BYO 云模型)+ 接缝修复~~ | 🟡 **Sprint 42 撤销 BYO 化路径**(owner 反馈"用户使用时无感知"+"为什么有 mock 业务") | 5 instrumented 真机 PASS + 真后端 `https://115.191.42.13/` 全链路截图 |
| **Sprint 42** | **BYO 撤销 + Muse 透明代理 MuseCloud + 删全部 mock test**(2026-09-23 重做) | ✅ 完成 | BYO 三个输入字段完全删除 + `MuseRemoteProvider` 占位调 MuseCloud `/api/v1/chat/completions` 用 Bearer access_token(`MuseCloudTokenSource` 接口隔离 `:core:remote` ↔ `:feature:sync`)+ 删除 ApiKeyStore/PrivacySettingsStore + 删除 23 mockk case + emulator 真机截图 `screenshots/sprint42b-{01..03}.png` |

---

## 🚀 快速开始

**先看什么**：
1. [`../README.md`](../README.md) — 产品愿景（5 分钟）
2. [`../SPEC.md §0`](../SPEC.md#0-已拍板决策记录2026-08-26-owner-确认) — 已拍板决策（10 分钟）
3. [`ARCHITECTURE_BOUNDARIES.md`](ARCHITECTURE_BOUNDARIES.md) — 三仓边界（15 分钟）
4. [`MVP_PATH.md`](MVP_PATH.md) — M1/M2 实施细节（20 分钟）

**动手前确认**：
- JDK 17（推荐 E:\dev\jdk-17）+ Android SDK 34 + Gradle 8.4+
- 详细环境要求：见 [`../SPEC.md §3`](../SPEC.md#3-安卓端技术栈d3--androidreadme-固化)

---

## 📦 配置与产物

| 文件 | 用途 |
|---|---|
| [`../config/muse.yaml`](../config/muse.yaml) | Muse 运行配置骨架（人格/记忆/加密/推理/同步） |
| `../GrandSource/dist/hongyuan-sdk.aar` | 基座 AAR，需 copy 到 `android/core/hongyuan/libs/` |
| `../GrandSource/dist/libhongyuan-sdk-android.so` | arm64-v8a native，已内嵌在 AAR 中 |
| `../GrandSource/dist/hongyuan-sdk.dll` | Windows DLL（桌面 JVM 冒烟用） |

---

## 🛡️ 安全与隐私

灵犀的核心承诺：**100% 本地、端到端加密、零知识同步**。

- **不接入任何分析/崩溃上报 SDK**（见 `../AGENTS.md`）
- **PR 涉及数据路径必须说明"该字段是密文还是元数据"**（MuseCloud 铁律，灵犀同样适用）
- **密钥层次全量落地**：Keystore → DEK → 字段级 AES-256-GCM
- **PRIVATE 人格强制禁云**：即使设备在线也不走 cloud_path
- **BYO 已撤销**(Sprint 42)— 用户登录 Muse 后,MuseRemoteProvider 自动用 access_token 调 MuseCloud `/api/v1/chat/completions`;MuseCloud 持有 OpenAI/DeepSeek 等第三方 key,Muse 端无 BYO 配置入口
- **API key 永不落明文**(历史 Sprint 41 BYO 撤销):Muse 端**不再有** `ApiKeyStore` / BYO UI 入口。第三方服务密钥(BYO 云模型 / Plugin SPI)由 MuseCloud / GrandSource 各自持有;Muse 端用 access_token Bearer 调 MuseCloud,token 由 AuthSession 管理(EncryptedSharedPreferences 持久化)

详细技术细节：[`architecture/crypto-spec.md`](architecture/crypto-spec.md)

---

## ❓ 找东西

| 我想知道... | 看哪里 |
|---|---|
| 产品愿景 | [`../README.md`](../README.md) |
| 数据结构 | [`../SPEC.md §4`](../SPEC.md#4-数据模型coreprotocol-权威定义三端同构) + [`architecture/data-model.md`](architecture/data-model.md) |
| 加密方案 | [`../SPEC.md §6`](../SPEC.md#6-加密方案) + [`architecture/crypto-spec.md`](architecture/crypto-spec.md) |
| 推理路由 | [`../SPEC.md §10`](../SPEC.md#10-推理路由inference-router) + [`architecture/inference-routing.md`](architecture/inference-routing.md) |
| 跨会话连续性 / 情感记忆 / 任务续接 | [`architecture/cross-session-continuity.md`](architecture/cross-session-continuity.md) |
| 同步策略 | [`../SPEC.md §9`](../SPEC.md#9-同步策略) + [`../../MuseCloud/docs/INTEGRATION_MUSE.md`](../../MuseCloud/docs/INTEGRATION_MUSE.md) |
| 与基座/云/Muse 边界 | [`ARCHITECTURE_BOUNDARIES.md`](ARCHITECTURE_BOUNDARIES.md) |
| 我今天该干什么 | [`MVP_PATH.md`](MVP_PATH.md) |
| 怎么跑测试 / fixture 怎么准备 | [`TESTING-GUIDE.md`](TESTING-GUIDE.md) |
| 图片识别 / 语音转写怎么测 | [`MULTIMODAL-TESTING.md`](MULTIMODAL-TESTING.md) |
| 发版前要处理什么 | [`RELEASE-CHECKLIST.md`](RELEASE-CHECKLIST.md) |
| muse-cloud 怎么启动 | [`../../MuseCloud/QUICKSTART.md`](../../MuseCloud/QUICKSTART.md) |
| 客户端怎么调 muse-cloud | [`../../MuseCloud/docs/INTEGRATION_MUSE.md`](../../MuseCloud/docs/INTEGRATION_MUSE.md) |
