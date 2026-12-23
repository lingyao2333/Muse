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

| 端 | 技术栈 | 核心定位 | 当前状态(2026-12-23) |
|-----|------|----------|---|
| `android/` | 纯 Android 原生（Kotlin + Jetpack Compose） | 任务发布、快速对话、跨端协同 | ✅ 20 module + 真 JNA（基座 `v45.33.0`）+ 本地 Qwen3.5-0.8B / 视觉 / ASR + 云端直连 BYO + 记忆 4.1/4.2 完整闭环 + 模拟器/真机 instrumented（详见 `CHANGELOG.md §Sprint 62`） |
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
| **云端直连 BYO**(Sprint 57 起) | — | 用户自填 BaseURL / API Key / 模型名,设备直连厂商(OpenAI 兼容为主),MuseCloud 不参与推理 | ✅ key 经 Keystore AES-256-GCM 仅存本机;`GET {baseURL}/models` 拉列表 + 测试连接;Sprint 55 已退役 MuseCloud 透明代理与 `:core:remote` |

云端档默认关闭需用户显式启用,PRIVATE 人格与断网强制本地。

## 端侧三模型架构(鸿元 hybrid dispatcher + 基座直连 BYO)

`Android/Settings → AI 模型 → 打开`:

1. **本地模型** — 扫描 `filesDir/models/*.gguf`,展示文件名/大小/选中状态;支持 SAF 导入 / 应用内下载;100MB 阈值过滤;选中 / 删除 / DataStore 持久化(`LocalModelManager`)
2. **云端模型(直连 BYO)** — 用户填写厂商/模型名/端点/API Key,先「测试连接」再启用;`InferenceRouter.decide` 走基座 `DualModelDecide`
3. **PRIVATE 人格铁律** — 永远只走本地模型,云模型配置不影响(路由槽位 + provider 双层防御)
4. **调度链** — `cache → 本地模型 → 云端直连(启用时)`,对齐鸿元 hybrid dispatcher
5. **隐私** — 云端档 opt-in;API Key 不出本机;PRIVATE 记忆独立密钥且不同步

详见 [`CHANGELOG.md`](CHANGELOG.md)（Sprint 55/57/62）+ [`android/README.md`](android/README.md)。

详见 [`CHANGELOG.md` §Sprint 42](CHANGELOG.md) + [`android/README.md`](android/README.md)。

## 一句话

> 培育你的"人格"，数据永远属于你
