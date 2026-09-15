# AGENTS.md

灵犀（Muse）— 个人智慧伴侣：培育专属于你的"人格"，数据 100% 本地，**三端纯原生**（Android / iOS / HarmonyOS）协同，本地推理（Phi-3-mini / Qwen2.5 / Llama3.2）。

> **2026-09-07 文档重整**:本文件已根据实际状态重写——所有"待填""TBD"占位替换为指向外部仓产物或下轮 PR 的位置;Open decisions 列表收窄为剩余未拍板项。

---

## 文档地图

| 入口 | 受众 | 时机 |
|---|---|---|
| [`README.md`](README.md) | 所有人 | 5 分钟了解产品 |
| [`SPEC.md`](SPEC.md) | 架构师 / owner | 拍板前必读 |
| [`docs/README.md`](docs/README.md) | 新人 | 第一站 |
| [`docs/ARCHITECTURE_BOUNDARIES.md`](docs/ARCHITECTURE_BOUNDARIES.md) | 架构师 | 涉及多仓改动前 |
| [`docs/MVP_PATH.md`](docs/MVP_PATH.md) | 开发者 | 准备开工 |
| [`docs/api-protocol.md`](docs/api-protocol.md) | 客户端开发者 | 接入 muse-cloud |
| [`docs/architecture/`](docs/architecture/) | 领域工程师 | 专项设计 |
| [`CHANGELOG.md`](CHANGELOG.md) | 所有人 | 每次升级看 |

---

## 现状盘点（截至 2026-09-07）

### 已具备产物（外部仓）

| 产物 | 位置 | 状态 |
|---|---|---|
| HongyuanSDK.kt JNA 直连 | `../GrandSource/bindings/kotlin/HongyuanSDK.kt` | ✅ 70 个 C-ABI 导出全部映射(基座 v45.27 黄金契约面) |
| hongyuan-sdk.aar | `../GrandSource/dist/hongyuan-sdk.aar` | ✅ 4.6MB |
| libhongyuan-sdk-android.so | `../GrandSource/dist/` | ✅ arm64-v8a 9.2MB |
| 桌面 JVM 冒烟测试 | `../GrandSource/sdkshared/smoke/` | ✅ 全绿 |
| muse-cloud SaaS | `../MuseCloud/` v40.6.0 | ✅ 云侧 M4 完成,端侧待启动 |

### Muse 仓内部缺口

| 项 | 状态 | 下一步 |
|---|---|---|
| `android/build.gradle.kts` 等 Gradle 工程 | ❌ 缺失 | M1 启动时生成 |
| `android/core/hongyuan/` Kotlin 封装 | ❌ 缺失 | M1 启动时生成 |
| `android/core/protocol/` data class | ❌ 缺失 | M2 启动时生成 |
| `android/core/memory/` Room + SQLCipher | ❌ 缺失 | M2 启动时生成 |
| `android/core/persona/` Persona Engine | ❌ 缺失 | M2 启动时生成 |
| `android/core/inference/` Inference Router | ❌ 缺失 | M2 启动时生成 |
| `android/feature/chat/` Compose UI | ❌ 缺失 | M2 启动时生成 |
| 本地 llama.cpp 集成 | ❌ 缺失 | M2 启动时生成 |
| `ios/` 全部 | ❌ 远期 | M5 |
| `harmonyos/` 全部 | ❌ 远期 | M5 |
| `desktop/` | ❌ 0 字节空 | 独立规划 |

**详细差距清单 + 实施路径**:见 [`docs/MVP_PATH.md`](docs/MVP_PATH.md)。

---

## 三端 Setup 命令

> **当前状态**:三端 Setup 命令尚未固化(对应栈选定后由 `developer` rein 填入)。下方为占位提示,实际命令由 M1 启动时沉淀。

| 端 | Install | Dev / Build | Test | Lint |
|---|---|---|---|---|
| Android | JDK 17 + Gradle 8.4 + Android SDK 34(推荐 `E:\dev\` 安装,见 MVP_PATH) | `./gradlew :app:installDebug` / `./gradlew :app:assembleRelease` | `./gradlew test` | `./gradlew lint` |
| iOS | TBD(SPM / CocoaPods,待 M5 启动时定) | `xcodebuild -scheme Muse -destination 'platform=iOS Simulator,name=iPhone 15'` | `xcodebuild test` | `swiftlint` |
| HarmonyOS | TBD(hvigorw,待 M5 启动时定) | `hvigorw assembleHap --mode module -p product=default` | `hvigorw test` | `hvigorw lint` |

---

## Project layout（实际状态）

| 路径 | 状态 | 用途 / 引用 |
|---|---|---|
| `README.md` | 已有 | 产品愿景 |
| `SPEC.md` | 已有 | 技术规格(263 行,含 M0-M5 里程碑) |
| `AGENTS.md` | 当前文件 | 协作规约 |
| `CHANGELOG.md` | 已有 | 变更日志(M0 起步条目) |
| `config/muse.yaml` | 骨架 | 运行配置(persona / memory / crypto / inference / sync) |
| `docs/` | 新增 | 文档地图 + 架构专题 + MVP 路径 + API 协议 |
| `.harness/` | 已有 | Orchestrator + 6 个 reins + 领域文档目录 |
| `android/` `ios/` `harmonyos/` | 占位 README | 三端源码(待生成) |
| `desktop/` | 0 字节 | 桌面端(独立规划) |
| `设计图/` | 视觉素材 | 与开发无关 |

**跨仓引用**:
- 基座产物: `../GrandSource/dist/hongyuan-sdk.aar` 等
- muse-cloud 协议: `../MuseCloud/docs/INTEGRATION_MUSE.md`
- 后管 UI 映射: `../museCloud-admin-web/docs/API_MAPPING.md`

---

## Code style

- **平台原生优先**：禁止引入 Flutter / React Native / 任何跨平台 UI 框架；跨端只共享**协议与数据模型**（在 `core/protocol/` 定义），不允许共享 UI 代码
- **隐私优先**：任何上传/同步/遥测前必须经过 `code-reviewer` 的隐私审查
- **本地优先**：默认离线工作；网络为可选增强，非依赖路径
- **加密默认开启**：`private` 人格相关数据**禁止**明文落盘
- **三端命名一致性**：核心能力（如 `Persona Protocol`、`Memory Engine`、`Inference Router`）在三端用同名模块组织，目录约定 `core/` + `feature/`
- **基座 vs 应用层分离**：通用能力归基座 GrandSource，业务规则归 Muse；详见 [`docs/ARCHITECTURE_BOUNDARIES.md`](docs/ARCHITECTURE_BOUNDARIES.md)

---

## Testing instructions

- 测试金字塔：单元 → 集成 → 端到端（每端分别）
- 隐私相关逻辑必须有专门测试：明文泄漏、密钥派生、加密往返
- 推理路径必须有：模型路由、fallback、离线/在线切换三种场景
- 所有 PR 必须附变更测试，**禁止**跳过 `tester` 的关卡
- 跨端协议变更必须同时更新三端的协议测试用例
- 基座消费场景：使用 `../GrandSource/sdkshared/smoke/` 桌面 JVM 冒烟作为基座连通回归（无需每次启动 Android 模拟器）

---

## PR & commit conventions

- 从 `main` 开分支；禁止直接 push 到 `main`
- Conventional Commits：`feat:` / `fix:` / `docs:` / `refactor:` / `chore:` / `test:`
- 涉及 `private` 人格或加密路径的改动，PR 标题需加 `[privacy]` 前缀
- 涉及多端的改动，PR 标题需加端前缀，例如 `[android] feat:` / `[ios] fix:` / `[harmonyos] refactor:`
- 涉及基座扩展的改动，需在 PR 描述中链接 `Muse/docs/ARCHITECTURE_BOUNDARIES.md` 的对应边界条目
- 开启 PR 前确认：`developer` + `tester` + `code-reviewer` 三方均已 sign-off

---

## Security

- `.env`、密钥、模型权重文件**一律**加入 `.gitignore`
- 远程同步（如启用）必须端到端加密（libsodium / age / 等），密钥不出设备
- 任何第三方依赖新增，必须 `code-reviewer` 复审其供应链与许可证
- 推理模型权重只走官方来源（HF / Ollama / llama.cpp 官方仓库），禁止下载社区镜像
- iOS Keychain / Android Keystore / HarmonyOS HUKS — 三端密钥存储规范对齐，**禁止**明文偏好/SharedPreferences
- **不接入任何分析/崩溃上报 SDK**（灵犀核心承诺）
- PR 涉及数据路径必须说明"该字段是密文还是元数据"（muse-cloud 铁律,灵犀同样适用）

---

## Open decisions（剩余未拍板项）

> **2026-08-26 拍板记录**:云服务形态 = 独立边缘云 MuseCloud(Auth/加密同步/token/计量,零知识)、
> 安卓端先落鸿元 JNA 绑定(GrandSource P0)、三端 UI 栈按 README 固化 —— 已固化进
> [`SPEC.md`](SPEC.md) §0。**2026-09-07 增补**:模型选型 = Qwen3-1.7B-Instruct(端侧首选,见 MVP_PATH §Phase E)。

下表为剩余未决项:

1. ~~Android 端 UI~~ ✅ Jetpack Compose(SPEC D3)
2. iOS 端 UI：SwiftUI（推荐） / UIKit？
3. HarmonyOS 端 Stage 模型（推荐） / FA 模型？
4. 桌面端栈：Tauri (Rust+Web) / Electron / 原生？→ 决定 `desktop/` 的技术形态
5. Web 配置端是否做？React / Vue / Svelte？→ 决定是否新增 `web/`
6. 推理运行时：llama.cpp 直接（安卓首选，见 SPEC §10） / LiteRT / MediaPipe LLM？→ iOS/HarmonyOS 待定
7. 加密栈：Tink + SQLCipher + Keystore（安卓已定,SPEC §6） / iOS CryptoKit 对齐方案待定
8. 跨端同步：自托管 muse-cloud relay（已拍板,零知识）+ LAN P2P 是否追加待定
9. M4 envelope 加密实现时机：MuseCloud `internal/cifr` 文档先行,代码 PR 待排期
10. muse-cloud metering→modelconfig 热读:配额当前硬编码,修复 PR 待排期
11. muse-cloud auditlog Writer 装配到业务域:当前未挂载,运营追溯能力缺失

---

## Team

- Orchestrator: `.harness/agent.md`
- Specialists: `.harness/reins/{developer,tester,code-reviewer,persona-expert,inference-expert}/agent.md`
- 领域知识: `.harness/docs/{persona-protocol,inference-routing}.md`(已新建)
- 详细分工与 stop-condition 见各 `agent.md`
