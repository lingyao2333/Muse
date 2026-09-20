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

| 端 | 技术栈 | 核心定位 | 当前状态(2026-09-20) |
|-----|------|----------|---|
| `android/` | 纯 Android 原生（Kotlin + Jetpack Compose） | 任务发布、快速对话、跨端协同 | ✅ 20 module + 193M APK + 真 JNA 46/46 |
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

云端推理(cloud_path)需用户显式 opt-in,GranularConsent 默认全 off;PRIVATE 人格强制禁云。

## 一句话

> 培育你的"人格"，数据永远属于你
