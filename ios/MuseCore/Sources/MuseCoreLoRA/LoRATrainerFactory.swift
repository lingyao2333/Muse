// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// LoRATrainerFactory.swift — LoRA Trainer 工厂(决定 Mock / CoreML 实现路径)
//
// 决策规则:
//   1. 默认 Mock(无真机验证前)
//   2. 当且仅当:
//        - canImport(CoreML) && !targetEnvironment(simulator) && os(iOS)
//        - 且 ProcessInfo.processInfo.environment["MUSECORE_USE_COREML"] == "1"
//      时返回 CoreML 实现
//   3. 后续可根据 MUSECORE_LORA_FORCE_BACKEND=mock|coreml 覆盖
//
// 对应 Android 端:
//   - LoRAService.kt 的 Plugin(name="lora_service", version="1.0")
//   - 通过 PluginManifest.capabilities 决定路由

import Foundation

public enum LoRATrainerBackend: String, Sendable {
    case mock
    case coreml
}

public enum LoRATrainerFactory {

    /// 默认 backend 解析逻辑
    public static func resolveBackend() -> LoRATrainerBackend {
        if let override = ProcessInfo.processInfo.environment["MUSECORE_LORA_FORCE_BACKEND"] {
            return LoRATrainerBackend(rawValue: override) ?? .mock
        }
        #if canImport(CoreML) && !targetEnvironment(simulator) && os(iOS)
        if ProcessInfo.processInfo.environment["MUSECORE_USE_COREML"] == "1" {
            return .coreml
        }
        #endif
        return .mock
    }

    /// 创建默认 Trainer
    public static func makeTraining() -> any LoRATrainingCapability {
        switch resolveBackend() {
        case .mock:
            return MockLoRATrainer()
        case .coreml:
            return CoreMLLoRATrainer()
        }
    }

    /// 创建 Apply Trainer
    public static func makeApply() -> any LoRAApplyCapability {
        switch resolveBackend() {
        case .mock:
            return MockLoRATrainer()
        case .coreml:
            return CoreMLLoRATrainer()
        }
    }
}