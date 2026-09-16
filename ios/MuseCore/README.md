# MuseCore — iOS 核心库(SPM 多 target)

Sprint 27.14 完成的 iOS 端核心库,与 Android `:core:plugin` 镜像。

## 模块结构(SPM)

- **`MuseCoreLoRA`** — LoRA Capability(Swift protocol + C-ABI 桥 + Mock + CoreML 骨架)
- **`MuseCoreRSI`** — 自反思 / 自调节服务(DecisionLog + ReflectionEngine + AdjustmentPolicy + SelfReflectionService)
- **`MuseCorePlugin`** — 路由聚合中心(MuseCorePluginManager 单例)

每个 module 都有对应的 XCTest target(占位,等 macOS 真机验证后跑通)。

## 编译

```bash
# 在 macOS + Xcode 15+ 上(本仓库为 Windows + Git Bash,无 Xcode)
swift build
swift test
```

## 与 Android 的字段对照

| Android (:core:plugin) | iOS (MuseCore) |
|---|---|
| `PluginManager` | `MuseCorePluginManager.shared` |
| `LoRATrainingCapability` (interface) | `LoRATrainingCapability` (protocol) |
| `LoRAApplyCapability` (interface) | `LoRAApplyCapability` (protocol) |
| `LoRAHyperParams` | `LoRAHyperParams` (struct Codable) |
| `LoRATrainRequest / LoRATrainResult` | `LoRATrainRequest / LoRATrainResponse` |
| `DecisionLog` (JSON Lines) | `DecisionLog` (actor + JSON Lines) |
| `ReflectionEngine` | `ReflectionEngine` (actor) |
| `AdjustmentPolicy` (synchronized) | `AdjustmentPolicy` (actor) |
| `SelfReflectionService` (object) | `SelfReflectionService` (actor) |

详细见 [`../Docs/iOS-CoreML-LoRA-Design-Note.md`](../Docs/iOS-CoreML-LoRA-Design-Note.md)。