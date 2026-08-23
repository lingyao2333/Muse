# AGENTS.md

灵犀（Muse）— 个人智慧伴侣：培育专属于你的"人格"，数据 100% 本地，**三端纯原生**（Android / iOS / HarmonyOS）协同，本地推理（Phi-3-mini / Qwen2.5 / Llama3.2）。

## Setup commands

> 当前处于早期阶段，技术栈细节尚未固化（见 "Open decisions"）。下列命令待对应栈选定后填入。

| 端 | Install | Dev / Build | Test | Lint |
|---|---|---|---|---|
| Android | `TBD`（Gradle wrapper，待 `developer` 填入） | `./gradlew :app:installDebug` / `./gradlew :app:assembleRelease` | `./gradlew test` | `./gradlew lint` |
| iOS | `TBD`（SPM / CocoaPods，待 `developer` 填入） | `xcodebuild -scheme Muse -destination 'platform=iOS Simulator,name=iPhone 15'` | `xcodebuild test` | `swiftlint` |
| HarmonyOS | `TBD`（hvigorw，待 `developer` 填入） | `hvigorw assembleHap --mode module -p product=default` | `hvigorw test` | `hvigorw lint` |

## Project layout

| 路径 | 状态 | 用途 |
|------|------|------|
| `README.md` | 已有 | 产品愿景（人格 / 三端原生 / 隐私 / 推理） |
| `SPEC.md` | 空 | **待填**：技术栈、数据模型、人格协议、加密方案、同步策略 |
| `AGENTS.md` | 当前文件 | 跨端协作规约 |
| `config/muse.yaml` | 空 | **待填**：运行配置（模型路径、人格权重、同步开关） |
| `android/` | 纯原生骨架 | Android 端（Kotlin / Jetpack Compose） |
| `ios/` | 纯原生骨架 | iOS 端（Swift / SwiftUI） |
| `harmonyos/` | 纯原生骨架 | HarmonyOS 端（ArkTS / ArkUI） |
| `desktop/` | 空 | 桌面端（人格培育、本地推理主力，独立栈待定） |
| `.harness/` | 已有 | Orchestrator + reins 任务规约 |

## Code style

- **平台原生优先**：禁止引入 Flutter / React Native / 任何跨平台 UI 框架；跨端只共享**协议与数据模型**（在 `config/` 或独立 `protocol/` 包定义），不允许共享 UI 代码
- 隐私优先：任何上传/同步/遥测前必须经过 `code-reviewer` 的隐私审查
- 本地优先：默认离线工作；网络为可选增强，非依赖路径
- 加密默认开启：`private` 人格相关数据**禁止**明文落盘
- 三端命名一致性：核心能力（如 `Persona Protocol`、`Memory Engine`、`Inference Router`）在三端用同名模块组织，目录约定 `core/` + `features/`

## Testing instructions

- 测试金字塔：单元 → 集成 → 端到端（每端分别）
- 隐私相关逻辑必须有专门测试：明文泄漏、密钥派生、加密往返
- 推理路径必须有：模型路由、fallback、离线/在线切换三种场景
- 所有 PR 必须附变更测试，**禁止**跳过 `tester` 的关卡
- 跨端协议变更必须同时更新三端的协议测试用例

## PR & commit conventions

- 从 `main` 开分支；禁止直接 push 到 `main`
- Conventional Commits：`feat:` / `fix:` / `docs:` / `refactor:` / `chore:` / `test:`
- 涉及 `private` 人格或加密路径的改动，PR 标题需加 `[privacy]` 前缀
- 涉及多端的改动，PR 标题需加端前缀，例如 `[android] feat:` / `[ios] fix:` / `[harmonyos] refactor:`
- 开启 PR 前确认：`developer` + `tester` + `code-reviewer` 三方均已 sign-off

## Security

- `.env`、密钥、模型权重文件**一律**加入 `.gitignore`
- 远程同步（如启用）必须端到端加密（libsodium / age / 等），密钥不出设备
- 任何第三方依赖新增，必须 `code-reviewer` 复审其供应链与许可证
- 推理模型权重只走官方来源（HF / Ollama / llama.cpp 官方仓库），禁止下载社区镜像
- iOS Keychain / Android Keystore / HarmonyOS HUKS — 三端密钥存储规范对齐，**禁止**明文偏好/SharedPreferences

## Open decisions（需要用户确认后再写代码）

1. Android 端 UI：Jetpack Compose（推荐） / 传统 View？
2. iOS 端 UI：SwiftUI（推荐） / UIKit？
3. HarmonyOS 端 Stage 模型（推荐） / FA 模型？
4. 桌面端栈：Tauri (Rust+Web) / Electron / 原生？→ 决定 `desktop/` 的技术形态
5. Web 配置端是否做？React / Vue / Svelte？→ 决定是否新增 `web/`
6. 推理运行时：LiteRT / llama.cpp 直接 / Ollama / MediaPipe LLM / MindSpore Lite？→ 每端单独决定
7. 加密栈：libsodium / age / SQLCipher / Tink / CryptoKit？→ 决定 `persona-expert` 的密钥/存储方案
8. 跨端同步：仅 LAN P2P / 自托管 relay / 完全离线？→ 决定是否需要同步子模块

## Team

- Orchestrator: `.harness/agent.md`
- Specialists: `.harness/reins/{developer,tester,code-reviewer,persona-expert,inference-expert}/agent.md`
- 详细分工与 stop-condition 见各 `agent.md`
