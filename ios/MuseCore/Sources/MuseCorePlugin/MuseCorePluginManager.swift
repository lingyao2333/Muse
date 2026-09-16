// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseCorePluginManager.swift — iOS Plugin 路由中心(骨架)
//
// 镜像 Android :core:plugin:PluginManager.kt
//
// 责任:
//   - 注册所有 Capability 实现(LoRA / RSI / Cloud / Memory / Decide / Inference 等)
//   - 按 capability name 路由到对应实现
//   - 单例访问(.shared),全局可达
//
// Sprint 27.14 范围:
//   - 接入 LoRATraining + LoRAApply
//   - 接入 SelfReflectionService
//   - 其他 Capability 占位(Memory/Decide/Inference 待 iOS 客户端启动后再补)
//
// 与 Android 端的差异:
//   - Android 端 PluginManager 用 ServiceLoader 风格(动态加载 .so / .aar 里的 plugin)
//   - iOS 端当前用静态注入(SPM 编译时链接),后续可走 dylib 动态加载

import Foundation
import MuseCoreLoRA
import MuseCoreRSI

/// Capability name 常量(与 Android PluginManifest.capabilities 一致)
public enum PluginCapability: String, Sendable {
    case inference = "inference"
    case memoryStore = "memory_store"
    case decide = "decide"
    case kappa = "kappa"
    case rsiV1 = "rsi_v1"
    case loraTraining = "lora_training"
    case loraApply = "lora_apply"
    case cloudSync = "cloud_sync"
}

/// 单个 Capability 描述
public struct PluginCapabilityEntry: Sendable {
    public let capability: PluginCapability
    public let version: String
    public let providerName: String

    public init(capability: PluginCapability, version: String, providerName: String) {
        self.capability = capability
        self.version = version
        self.providerName = providerName
    }
}

/// Muse 插件管理(单例)
public final class MuseCorePluginManager: @unchecked Sendable {

    public static let shared = MuseCorePluginManager()

    /// 已注册 capability(线程安全)
    private let lock = NSLock()
    private var _capabilities: [PluginCapability: PluginCapabilityEntry] = [:]

    /// LoRA trainer(actor,异步调用)
    public private(set) var loraTrainer: any LoRATrainingCapability

    /// LoRA apply(actor,异步调用)
    public private(set) var loraApplier: any LoRAApplyCapability

    /// Self-reflection service(actor)
    public private(set) var selfReflection: SelfReflectionService

    private init() {
        // 默认 Mock 路径
        self.loraTrainer = LoRATrainerFactory.makeTraining()
        self.loraApplier = LoRATrainerFactory.makeApply()
        self.selfReflection = SelfReflectionService()

        registerDefaults()
    }

    /// 注入自定义实现(测试 / 远程 plugin)
    public func setLoRATrainer(_ trainer: any LoRATrainingCapability) {
        lock.lock(); defer { lock.unlock() }
        self.loraTrainer = trainer
        _capabilities[.loraTraining] = PluginCapabilityEntry(
            capability: .loraTraining,
            version: "1.0",
            providerName: "custom"
        )
    }

    public func setLoRAApplier(_ applier: any LoRAApplyCapability) {
        lock.lock(); defer { lock.unlock() }
        self.loraApplier = applier
        _capabilities[.loraApply] = PluginCapabilityEntry(
            capability: .loraApply,
            version: "1.0",
            providerName: "custom"
        )
    }

    /// 列出所有 capability
    public func capabilities() -> [PluginCapabilityEntry] {
        lock.lock(); defer { lock.unlock() }
        return Array(_capabilities.values).sorted { $0.capability.rawValue < $1.capability.rawValue }
    }

    /// 按 name 查询
    public func capability(_ name: String) -> PluginCapabilityEntry? {
        lock.lock(); defer { lock.unlock() }
        guard let cap = PluginCapability(rawValue: name) else { return nil }
        return _capabilities[cap]
    }

    private func registerDefaults() {
        lock.lock(); defer { lock.unlock() }
        let backend = LoRATrainerFactory.resolveBackend()
        let backendName = backend == .coreml ? "coreml" : "mock"

        _capabilities[.loraTraining] = PluginCapabilityEntry(
            capability: .loraTraining,
            version: "1.0",
            providerName: "lora_service-\(backendName)"
        )
        _capabilities[.loraApply] = PluginCapabilityEntry(
            capability: .loraApply,
            version: "1.0",
            providerName: "lora_service-\(backendName)"
        )
        _capabilities[.rsiV1] = PluginCapabilityEntry(
            capability: .rsiV1,
            version: "1.0",
            providerName: "self_reflection_service"
        )
    }
}