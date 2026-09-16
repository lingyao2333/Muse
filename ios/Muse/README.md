# Muse iOS — 主 App Target

Sprint 27.14 起点:Sprint 27.14 只完成 SPM 核心库(MuseCore)的骨架,**主 App target 尚未启用**。

## 计划(等 Muse iOS 客户端启动时填实)

- `Info.plist` — 权限声明(HealthKit/HomeKit/Photos/Contacts/Microphone 等)
- `Assets.xcassets` — App Icon + 启动屏
- `Sources/MuseApp.swift` — `@main App struct` 入口(Sprint 27.14 已写占位)
- `Sources/RootView.swift` — SwiftUI 根视图(待填实)
- `Sources/Features/...` — 各特性模块(MuseChat / MusePersona / MuseSettings)

## 与 Android 端的对照

| Android | iOS |
|---|---|
| `MuseApp.kt @HiltAndroidApp` | `MuseApp.swift @main` |
| `MainActivity : ComponentActivity` + NavGraph | `RootView` + NavigationStack |
| `:feature:chat / persona / settings` 三个 module | `MuseChat / MusePersona / MuseSettings` 三个 SPM target |

详细见 [`../Docs/iOS-CoreML-LoRA-Design-Note.md`](../Docs/iOS-CoreML-LoRA-Design-Note.md)。