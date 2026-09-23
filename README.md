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
| **Qwen3-1.7B-Instruct** | Q4 | 端侧首选(手机/平板) | ✅ Sprint 27 Plugin SPI 锁定 |
| **Qwen3.8-27B-EfficientThink-DFlash2** | Q4_K_M | 桌面端(深度推理) | ✅ M2-Phase-E 决策 |
| **端侧 LoRA 自训练** | 数据不是模型 | 全部平台 | ✅ `feedback-lora-training-is-allowed-on-device`(LoRA 是数据不是模型,Promoter/Trainer/Signer 在 GrandSource,Muse 端只 consumer) |
| **BYO 云模型** | OpenAI 兼容 /v1/chat/completions | 用户配置的第三方 API | ✅ Sprint 41 数据层 + UI(待 Sprint 42 dispatcher GAP-1 接入);API key 走 Android Keystore AES-256-GCM |

云端推理(cloud_path)需用户显式 opt-in,GranularConsent 默认全 off;PRIVATE 人格强制禁云。

## AI 模型设置页(Sprint 41)

`Android/Settings → AI 模型 → 打开` 提供 3 卡界面:

1. **本地模型** — 扫描 `filesDir/models/*.gguf`,展示文件名/大小/选中状态;支持 SAF 导入用户本地 .gguf 文件;100MB 阈值过滤;选中 / 删除 / 数据存储持久化(`LocalModelManager`)
3. **云模型(BYO)** — 自带 BaseURL + 模型名 + API Key 三件套;协议 OpenAI 兼容 `/v1/chat/completions`,适配 OpenAI / DeepSeek / 月之暗面 / Ollama / vLLM / LM Studio 等;`ApiKeyStore` 用 Android Keystore AES-256-GCM 加密存储,**永不落明文**(`apiKeyStore_encrypts_and_decrypts_round_trip` + `apiKeyStore_blank_save_clears` 验证)
4. **模型隐私说明** — 数据流向 + Keystore 加密 + PRIVATE 人格铁律 + Sprint 42 dispatcher 接入计划

emulator 7/7 PASS,真后端 `https://115.191.42.13/` 全链路走通。详见 [`CHANGELOG.md` §Sprint 41](CHANGELOG.md) + [`android/README.md`](android/README.md)。

## 一句话

> 培育你的"人格"，数据永远属于你
