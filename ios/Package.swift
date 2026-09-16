// swift-tools-version: 5.9
//
// MuseCore — iOS 端核心库(Sprint 27.14 骨架)
//
// 设计原则:
//   - 与 Android :core:plugin 1:1 对应(LoRA / RSI / CloudSync 三个 Capability 镜像)
//   - SPM 多 target 模块化(每个 Capability 一个 target,各自单元测试)
//   - 编译时关闭 CoreML 实装(等真机验证 — Sprint 27.11+ 计划)
//   - Mock 优先,保证 CI 编译通过 + XCTest 跑通
//
// 与 Android 的对照:
//   - Android: :core:plugin:MusePlugin.kt ← Kotlin 接口
//   - iOS:    MuseCore/MuseCoreLoRA/LoRATrainingCapability.swift ← Swift protocol
//   - Android: :core:plugin:PluginManager.kt ← 路由
//   - iOS:    MuseCore/MuseCoreLoRA/PluginManager.swift ← 路由
//
// 状态:
//   - Sprint 27.14: 骨架阶段,无真机,所有 .xcframework / CoreML 集成代码均处于
//     `#if canImport(CoreML)` 守卫后,默认不参与编译
//   - 测试:XCTest 占位(mock 实现 + 接口契约测试),等待真机调试
//
// 不要把 CoreML 代码路径压入到 CI 默认编译 target,否则 Linux/macOS CI 会
// 直接编译失败(iOS only API)。

import PackageDescription

let package = Package(
    name: "MuseCore",
    platforms: [
        .iOS(.v16),
        .macOS(.v13),
    ],
    products: [
        .library(name: "MuseCoreLoRA", targets: ["MuseCoreLoRA"]),
        .library(name: "MuseCoreRSI", targets: ["MuseCoreRSI"]),
        .library(name: "MuseCorePlugin", targets: ["MuseCorePlugin"]),
    ],
    targets: [
        // ===== LoRA 训练 / 应用 =====
        .target(
            name: "MuseCoreLoRA",
            path: "MuseCore/Sources/MuseCoreLoRA",
            publicHeadersPath: "include",
            cSettings: [
                .define("MUSECORE_LORA_VERSION", to: "\"1.0.0\""),
            ]
        ),
        .testTarget(
            name: "MuseCoreLoRATests",
            dependencies: ["MuseCoreLoRA"],
            path: "MuseCore/Tests/MuseCoreLoRATests"
        ),

        // ===== RSI 自反思 / 自调节 =====
        .target(
            name: "MuseCoreRSI",
            dependencies: ["MuseCoreLoRA"],
            path: "MuseCore/Sources/MuseCoreRSI"
        ),
        .testTarget(
            name: "MuseCoreRSITests",
            dependencies: ["MuseCoreRSI"],
            path: "MuseCore/Tests/MuseCoreRSITests"
        ),

        // ===== 路由聚合(Plugin 中心) =====
        .target(
            name: "MuseCorePlugin",
            dependencies: ["MuseCoreLoRA", "MuseCoreRSI"],
            path: "MuseCore/Sources/MuseCorePlugin"
        ),
        .testTarget(
            name: "MuseCorePluginTests",
            dependencies: ["MuseCorePlugin"],
            path: "MuseCore/Tests/MuseCorePluginTests"
        ),
    ]
)