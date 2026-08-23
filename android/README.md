# Android 端 - Muse

纯 Android 原生实现。**不使用 Flutter / React Native / 任何跨平台框架**。

## 技术栈

- 语言：Kotlin（主） / Java（兼容）
- UI：Jetpack Compose（推荐） / 传统 View
- 最低支持：Android 10 (API 29)
- 架构：MVVM + Repository
- 依赖注入：Hilt
- 异步：Coroutines + Flow
- 本地推理：LiteRT (TensorFlow Lite) / llama.cpp Android / MediaPipe LLM
- 加密：Android Keystore + Tink
- 持久化：Room（加密） + DataStore

## 目录骨架（待填）

```
android/
├── app/                  # 主应用模块
│   ├── src/main/
│   │   ├── java/com/muse/      # Kotlin 源码
│   │   ├── res/                # 资源
│   │   └── AndroidManifest.xml
│   └── build.gradle.kts
├── core/                 # 核心库：人格、加密、记忆
├── feature/
│   ├── chat/             # 对话
│   ├── persona/          # 人格管理
│   └── settings/         # 设置
├── build.gradle.kts
├── settings.gradle.kts
└── gradle/libs.versions.toml
```

## 平台集成（Android 原生能力）

- Accessibility Service（自动化 / 跨应用操作）
- Shizuku（特权 API）
- MediaPipe / LiteRT（端侧模型推理）
- WorkManager + Foreground Service（人格培育后台任务）
- BiometricPrompt（解锁隐私人格）

## 隐私

- API Key 与模型权重使用 Android Keystore 加密存储
- `private` 人格数据不写明文 SharedPreferences / DataStore
- 任何上传/同步前由 `code-reviewer` 隐私审查

## 构建与运行

> 待 `developer` rein 根据选定栈填入具体命令（gradle wrapper、SDK 版本、JDK 版本等）。
