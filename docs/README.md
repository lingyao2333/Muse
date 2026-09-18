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
| **协议层** | [`api-protocol.md`](api-protocol.md) | 客户端开发者 | 接入 muse-cloud |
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

按 [`../SPEC.md §11`](../SPEC.md#11-里程碑) 的里程碑顺序：

| 阶段 | 目标 | 当前状态 | 关键产物位置 |
|---|---|---|---|
| **M0** | 基座 AAR 冒烟通过 | ✅ 完成（2026-09-07） | `GrandSource/dist/hongyuan-sdk.aar` |
| **M1** | 安卓骨架 + Compose 壳 + 接 AAR | ⏳ 待启动 | 将在 `android/` 下生成 |
| **M2** | 最小闭环：断网完成带记忆对话 | ⏳ 待启动 | 详见 [`MVP_PATH.md`](MVP_PATH.md) |
| **M3** | 加密完善 + 隐私测试 | ⏳ 待启动 | 详见 [`architecture/crypto-spec.md`](architecture/crypto-spec.md) |
| **M4** | muse-cloud MVP + 安卓 sync 客户端 | 🟡 云侧 ✅ / 端侧 ⏳ | 云侧：`MuseCloud/` v40.6.0；端侧：见 [`api-protocol.md`](api-protocol.md) |
| **M5** | iOS / HarmonyOS 复刻 | ⏳ 远期 | `ios/`、`harmonyos/` 当前为空 |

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
| 同步策略 | [`../SPEC.md §9`](../SPEC.md#9-同步策略) + [`api-protocol.md`](api-protocol.md) |
| 与基座/云/Muse 边界 | [`ARCHITECTURE_BOUNDARIES.md`](ARCHITECTURE_BOUNDARIES.md) |
| 我今天该干什么 | [`MVP_PATH.md`](MVP_PATH.md) |
| muse-cloud 怎么启动 | [`../../MuseCloud/QUICKSTART.md`](../../MuseCloud/QUICKSTART.md) |
| 客户端怎么调 muse-cloud | [`api-protocol.md`](api-protocol.md) + [`../../MuseCloud/docs/INTEGRATION_MUSE.md`](../../MuseCloud/docs/INTEGRATION_MUSE.md) |
