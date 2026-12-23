<p align="center"><img src="docs/muse-logo.png" width="120" alt="灵犀 LOGO"/></p>

# 灵犀 (Muse) - 个人智慧伴侣

## 核心理念

**培育专属于你的"人格"，成为真正的第二大脑**

- 个人隐私永远本地存储
- 端到端加密，不上传云端
- 一键切换工作/生活/私密模式

## 人格系统

```
主人格 (核心性格、习惯、偏好)
  ├── 工作人格 (专注、高效、专业)
  ├── 生活人格 (轻松、陪伴、贴心)
  └── 隐私人格 (完全加密、本地存储)
```

## 三端原生

| 端 | 技术栈 | 核心定位 | 当前状态(2026-09-23) |
|-----|------|----------|---|
| `android/` | 纯 Android 原生（Kotlin + Jetpack Compose） | 任务发布、快速对话、跨端协同 | ✅ 20 module + 193M APK + 真 JNA + AI 模型设置页(Sprint 41) + emulator **17/17 instrumented** |
| `ios/` | 纯 iOS 原生（Swift + SwiftUI） | 任务发布、快速对话、Apple 生态深度集成 | 🟡 16 swift 文件 / 1862 行(骨架,无 xcodebuild) |
| `harmonyos/` | 纯 HarmonyOS 原生（ArkTS + ArkUI） | 任务发布、快速对话、分布式流转 | ⏳ 仅 README |

> **不使用 Flutter / React Native / 任何跨平台框架**——三端各自原生实现，最大化利用各平台原生能力与隐私 API。

桌面端与 Web 端按需扩展，详见 `desktop/`（暂留空，独立规划）。

## 隐私优先

```
数据归属：个人 100%
├── 记忆加密存储
├── 端到端加密
├── 完全离线可用
└── 导出完全可控
```

## 本地推理

| 模型 | 量化 | 设备 | 状态 |
|------|------|------|------|
| **Qwen3.5-0.8B** | Q4_K_M | 端侧首选(手机/平板, 508 MiB) | ✅ 2026-10 定版;APK 内真实链路 41 题 **75.6 分 / 831ms 每题**,两变体均第一;**带视觉投影器** → 图片能力白拿(同一主模型 + 198 MiB mmproj);来源 `unsloth/Qwen3.5-0.8B-GGUF` |
| TinyLlama-1.1B-Chat-v1.0 | Q4_K_M | 备选(~0.7GB) | ⚠️ 已弃用为默认(Sprint 44 时代选型),质量与速度均劣于 0.8B,仅留作极低端设备兜底 |
| **MiniCPM-3-4B**(候选) | Q4 | 桌面端(深度推理, ~2.5GB) | 🟡 后续 Sprint 候选 |
| **端侧 LoRA 自训练** | 数据不是模型 | 全部平台 | ✅ `feedback-lora-training-is-allowed-on-device`(LoRA 是数据不是模型,Promoter/Trainer/Signer 在 GrandSource,Muse 端只 consumer) |
| **MuseCloud 透明 LLM** | — | MuseCloud 持有 OpenAI/DeepSeek/Claude 等第三方 key,Muse 端用 access_token 自动调用 | ✅ Sprint 42 占位 MuseRemoteProvider(等 MuseCloud 仓补 `/api/v1/chat/completions` endpoint) |

云端推理(cloud_path)需用户显式 opt-in,GranularConsent 默认全 off;PRIVATE 人格强制禁云。

## 端侧三模型架构(Sprint 42 / 鸿元 v40 hybrid dispatcher)

`Android/Settings → AI 模型 → 打开` 显示 1 卡本地 + 5 条隐私要点:

1. **本地模型** — 扫描 `filesDir/models/*.gguf`,展示文件名/大小/选中状态;支持 SAF 导入用户本地 .gguf 文件;100MB 阈值过滤;选中 / 删除 / 数据存储持久化(`LocalModelManager`)
2. **云端 LLM** — **登录 Muse 后,Muse 透明调用 MuseCloud,MuseCloud 持有第三方 API key**(用户**不填**任何 BYO 配置)
3. **PRIVATE 人格铁律** — 永远只走本地模型,云模型配置不影响
4. **端侧三模型 dispatcher** — `cache(本地查询,零延迟) → 本地模型(端侧推理) → MuseCloud LLM(透明代理)`,对齐鸿元 v40 hybrid.go
5. **用户无感** — dispatcher 按请求复杂度自动路由,用户不需要配置任何 BaseURL/API Key

**Sprint 42 撤销 BYO 化路径**:不再让用户填 BaseURL/模型名/API key。`MuseRemoteProvider` 在 Muse 端占位调 `https://115.191.42.13/api/v1/chat/completions`,用 access_token Bearer(从 `AuthSession` 读,`MuseCloudTokenSource` 接口隔离 `:core:remote` ↔ `:feature:sync`)。当前 MuseCloud 端 404(待 MuseCloud 仓补 chat endpoint),dispatcher 正常降级本地。

详见 [`CHANGELOG.md` §Sprint 42](CHANGELOG.md) + [`android/README.md`](android/README.md)。

## 一句话

> 培育你的"人格"，数据永远属于你
