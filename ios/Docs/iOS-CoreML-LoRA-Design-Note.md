# iOS CoreML LoRA 骨架 — Sprint 27.14 设计笔记

> **状态**: 骨架阶段,无 iOS 真机。XCTest 占位,待 Sprint 27.11+ 真机验证后实装 CoreML/MLUpdateTask。

---

## 1. 设计目标

镜像 Android `:core:plugin` 的 Plugin SPI 架构到 iOS 端,但不要求 iOS 客户端现在就跑通。Sprint 27.14 仅交付:

1. SPM 多 target 包结构
2. C-ABI 桥接骨架(Swift ↔ C++)
3. Mock LoRA Trainer 实现(可跑单元测试)
4. CoreML LoRA Trainer 接口契约(编译时关闭,等真机)
5. RSI 自反思模块镜像(DecisionLog / ReflectionEngine / AdjustmentPolicy / SelfReflectionService)
6. PluginManager 路由聚合

**等真机验证的工作**:
- CoreML `MLUpdateContext` 实装
- mlmodelc 编译流程
- 真实 LoRA 训练 / 应用流水线

---

## 2. SPM 模块结构

```
ios/
├── Package.swift                            # SPM 根清单
├── Muse/
│   ├── Muse.xcodeproj/                      # 后续填充
│   └── Info.plist
├── MuseApp/                                 # 主 App target
│   ├── Sources/MuseApp.swift                # 占位 App 入口
│   └── Resources/
├── MuseCore/                                # 核心库(SPM 多 target)
│   ├── Sources/
│   │   ├── MuseCoreLoRA/                    # LoRA Capability
│   │   │   ├── include/MuseCoreLoRA.h       # C ABI 头文件
│   │   │   ├── Internal/MuseLoRABridge.cpp  # C-ABI Mock 实现
│   │   │   ├── LoRAHyperParams.swift
│   │   │   ├── LoRAAdapter.swift
│   │   │   ├── LoRATrainingCapability.swift # 协议 + MuseCoreError
│   │   │   ├── CLoRABridge.swift            # @_silgen_name 绑定
│   │   │   ├── MockLoRATrainer.swift        # actor Mock 实现
│   │   │   ├── CoreMLLoRATrainer.swift      # CoreML 骨架(关闭)
│   │   │   └── LoRATrainerFactory.swift     # backend 决策
│   │   ├── MuseCoreRSI/                     # RSI 自反思
│   │   │   ├── DecisionLog.swift
│   │   │   ├── ReflectionEngine.swift
│   │   │   ├── AdjustmentPolicy.swift
│   │   │   └── SelfReflectionService.swift
│   │   └── MuseCorePlugin/                  # 路由聚合
│   │       └── MuseCorePluginManager.swift
│   └── Tests/
│       ├── MuseCoreLoRATests/LoRATests.swift
│       ├── MuseCoreRSITests/RSITests.swift
│       └── MuseCorePluginTests/MuseCorePluginTests.swift
└── Docs/
    └── iOS-CoreML-LoRA-Design-Note.md       # 本文档
```

---

## 3. C ABI 对齐(Sprint 26 SOP v2.0)

所有 LoRA C 函数走单 JSON in/out:

```c
int muse_lora_train(const char *req_json, char *out_result, int out_cap);
int muse_lora_apply(const char *req_json, char *out_result, int out_cap);
int muse_lora_list(char *out_result, int out_cap);
int muse_lora_version(char *out_result, int out_cap);
```

字段命名规则:snake_case(swift Codable CodingKeys 显式映射)。

错误码范围:
- `0` 成功
- `-1` invalid_input
- `-2` not_found
- `-3` capacity
- `-4` internal
- `-5` unsupported
- `-6` privacy_denied

---

## 4. Mock 实现路径

`MuseLoRABridge.cpp`:
- stdlib c++17,无第三方依赖
- 最小 JSON 字段提取器(避免引入 cJSON)
- mock 训练:`sleep(min(10, steps/100) ms)` + 伪 sha256(32-byte hex)
- mock apply:返回 ok

Swift `MockLoRATrainer`:
- `actor` 实现,线程安全
- 训练响应缓存上限 50(对齐 Android `LoRARepository.maxAdapters`)
- 内部 `activeAdapterId` 由 actor 状态保护

---

## 5. CoreML 真实实装路径(Sprint 27.11+)

文件:`CoreMLLoRATrainer.swift`(当前是骨架,只声明签名)

实装步骤:
1. **MLModelConfiguration**: 创建基础模型配置
2. **MLUpdateContext.task = .createMLModel**: 注册训练任务
3. **MLArrayBatchProvider**: 输入 batch provider
4. **mlmodelc 编译**: 用 coremltools 把 .mlmodel 编译成 .mlmodelc
5. **context.update(...)** + progress handlers
6. **保存 LoRA**: 写出到 mlprogram 格式的 zip

启用条件:
- `#if canImport(CoreML) && !targetEnvironment(simulator) && os(iOS)`
- 环境变量 `MUSECORE_USE_COREML=1` 或 `MUSECORE_LORA_FORCE_BACKEND=coreml`

---

## 6. RSI 自反思(Sprint 27.14 镜像)

Android 端在 Sprint 27.13 完成 SelfReflection 模块,iOS 端 Sprint 27.14 镜像:

| Android | iOS |
|---|---|
| `:core:plugin:rsi/DecisionLog.kt` | `MuseCore/Sources/MuseCoreRSI/DecisionLog.swift` |
| `:core:plugin:rsi/ReflectionEngine.kt` | `ReflectionEngine.swift` |
| `:core:plugin:rsi/AdjustmentPolicy.kt` | `AdjustmentPolicy.swift` |
| `:core:plugin:rsi/SelfReflectionService.kt` | `SelfReflectionService.swift` |

关键设计 fix(从 Android 端搬运):
- **过滤中性 outcome**: `analyze` / `system` 等不参与模式识别
- **决策 outcome 集合**: `promote / accept / apply / reject / skip`
- **5 模式**: ALL_ACCEPT / ALL_REJECT / MIXED / HIGH_VARIANCE / INSUFFICIENT_SAMPLES
- **4 安全约束**: ±0.05 幅度限制、24h 最小间隔、阈值上下限、无变化跳过

---

## 7. PluginManager 路由

Android 端 `PluginManager.kt` 用 capability name 路由(动态加载 .so / .aar)。
iOS 端当前用静态注入:

```swift
public final class MuseCorePluginManager {
    public static let shared = MuseCorePluginManager()
    public private(set) var loraTrainer: any LoRATrainingCapability
    public private(set) var loraApplier: any LoRAApplyCapability
    public private(set) var selfReflection: SelfReflectionService
    public func setLoRATrainer(_ trainer: ...)
}
```

**单例 + setXxx 注入**:测试 / 远程 plugin 替换都走这一入口。
**未来扩展**: 走 dylib 动态加载(`dlsym` 风格) — 等 Muse iOS 客户端有真实 plugin 需求再做。

---

## 8. XCTest 覆盖(13 个测试)

| 文件 | 测试数 | 覆盖 |
|---|---|---|
| `LoRATests.swift` | 11 | HyperParams Codable / Adapter Codable / C-Bridge train-apply-list-version / Mock trainer / Factory 决策 |
| `RSITests.swift` | 13 | DecisionLog record/filter/cache-overflow / 5 模式识别 / 中性 outcome 过滤 / AdjustmentPolicy 间隔+边界+无变化 / Service 端到端 |
| `MuseCorePluginTests.swift` | 4 | 默认 capability 注册 / 查找 / 注入自定义 trainer |

> 当前所有 XCTest 都是占位,需要在 macOS + Xcode 上 `swift test` 验证。本工作流(Windows + Git Bash)无 Xcode,故只能写到测试编译通过但无法 `swift test` 跑通。

---

## 9. 待办(等 Sprint 27.11+)

1. macOS + 真机验证 C ABI 调用路径
2. MLUpdateContext 真实接入(替换 Mock 实现)
3. mlmodelc 编译流水线(用 coremltools Python)
4. SPM XCTest 在 macOS CI 上跑通
5. dylib 动态加载路径(若 Muse iOS 客户端有 plugin 需求)

---

## 10. 与 Android 端的契约对照

| Android (:core:plugin) | iOS (MuseCore) |
|---|---|
| `PluginManager` (单例) | `MuseCorePluginManager.shared` |
| `LoRATrainingCapability` (interface) | `LoRATrainingCapability` (protocol) |
| `LoRAApplyCapability` (interface) | `LoRAApplyCapability` (protocol) |
| `LoRAHyperParams` (data class) | `LoRAHyperParams` (struct Codable) |
| `LoRAInfo` / `LoRATrainRequest` / `LoRATrainResult` | `LoRAAdapter` / `LoRATrainRequest` / `LoRATrainResponse` |
| `LoRAService` (Plugin(name="lora_service")) | `MockLoRATrainer` / `CoreMLLoRATrainer` (Factory 注入) |
| `DecisionLog` (JSON Lines) | `DecisionLog` (JSON Lines) |
| `ReflectionEngine` | `ReflectionEngine` |
| `AdjustmentPolicy` (synchronized) | `AdjustmentPolicy` (actor) |
| `SelfReflectionService` (object) | `SelfReflectionService` (actor) |

所有 Capability name 常量 (`lora_training` / `lora_apply` / `rsi_v1`) 在两端 `PluginCapability` enum 完全一致。