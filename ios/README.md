# iOS 端 - Muse

纯 iOS 原生实现。**不使用 Flutter / React Native / 任何跨平台框架**。

## 技术栈

- 语言：Swift（主） / Objective-C（兼容 C/C++ 推理库桥接）
- UI：SwiftUI（推荐） / UIKit
- 最低支持：iOS 16（与 openminis.app 一类隐私敏感型端侧 AI 应用对齐）
- 架构：MVVM + Coordinator
- 依赖管理：Swift Package Manager（SPM）
- 异步：Swift Concurrency（async/await、AsyncSequence、Actor）
- 本地推理：Core ML / MediaPipe LLM / llama.cpp iOS fork（与 openminis/ish-arm64 一类 ARM64 编译路径）
- 加密：Keychain + CryptoKit
- 持久化：GRDB（加密 SQLite）/ SwiftData（视场景）

## 目录骨架（待填）

```
ios/
├── Muse/                     # 主 App target
│   ├── App/                  # App 入口
│   ├── Features/             # 特性模块
│   ├── Resources/            # 资源
│   └── Info.plist
├── MuseCore/                 # 核心库：人格、加密、记忆、推理抽象
├── MuseChat/                 # 对话特性（独立 framework）
├── MusePersona/              # 人格特性
├── MuseSettings/             # 设置特性
├── MuseTests/                # 单元测试
├── MuseUITests/              # UI 测试
├── Package.swift             # SPM 根清单（模块化方案）
└── Muse.xcodeproj            # 或生成 Xcode 工程
```

## 平台集成（iOS 原生能力）

- HealthKit、HomeKit、Reminders、Calendar、Contacts、Photos
- Vision（OCR、物体识别、条码）
- Speech（语音转写、TTS）
- CoreLocation、MapKit
- Bluetooth、Core NFC
- App Intents + Siri Shortcuts
- BackgroundTasks（人格培育后台）

## 隐私

- API Key 与模型权重走 Keychain（kSecAttrAccessibleWhenUnlockedThisDeviceOnly）
- `private` 人格数据加密落盘（CryptoKit + GRDB SQLCipher）
- App Tracking Transparency 透明声明
- 不接入任何分析/崩溃上报 SDK

## 构建与运行

> 待 `developer` rein 根据选定栈填入具体命令（Xcode 版本、SDK、SPM 依赖等）。
