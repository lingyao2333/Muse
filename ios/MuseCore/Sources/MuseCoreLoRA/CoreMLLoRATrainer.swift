// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// CoreMLLoRATrainer.swift — iOS CoreML MLUpdateTask 包装(骨架,等真机验证)
//
// 当前状态: **Sprint 27.14 骨架,未启用**。
//
// 真机启用路径(Sprint 27.11+ 计划):
//   1. 在 Xcode 中以 macOS Catalyst 或真机 iOS 编译
//   2. MLUpdateContext 准备 task:
//        - MLModelConfiguration()
//        - MLArrayBatchProvider(输入)
//        - MLUpdateProgressHandlers
//   3. 通过 mlmodelc 编译自定义模型(mlmodel → coremltools → mlmodelc)
//   4. LoRA 适配器以 mlprogram 形式存储,作为 MLParameter 更新
//
// 实现要点(参考 Apple 官方文档):
//   - URL(fileURLWithPath: modelPath).model
//   - MLUpdateContext(task: .createMLModel, modelURL: ...)
//   - context.update(MLBatchProvider, progressHandlers: ...)
//   - completionHandler 返回 MLUpdateContext
//
// 编译守卫:
//   - 整个文件用 `#if canImport(CoreML) && !targetEnvironment(simulator) && os(iOS)`
//   - 真实真机实现时再补全内部代码;当前保留 stub 函数签名 + TODO

import Foundation

#if canImport(CoreML) && !targetEnvironment(simulator) && os(iOS)
    import CoreML
#endif

/// CoreML 训练器(骨架)
public actor CoreMLLoRATrainer: LoRATrainingCapability, LoRAApplyCapability {

    public init() {}

    private var _activeAdapterId: String?

    public var activeAdapterId: String? {
        get async { _activeAdapterId }
    }

    public func train(request: LoRATrainRequest) async throws -> LoRATrainResponse {
        #if canImport(CoreML) && !targetEnvironment(simulator) && os(iOS)
        // TODO(Sprint 27.11+): MLUpdateContext 接入
        //   - MLModelConfiguration()
        //   - MLArrayBatchProvider([featureProvider])
        //   - context.update(...) + progress handlers
        // 当前直接抛 unsupported(没有真机验证之前不会到达这里)
        throw MuseCoreError.unsupported("CoreML MLUpdateTask not yet wired — Sprint 27.11+")
        #else
        throw MuseCoreError.unsupported("CoreML unavailable on this platform")
        #endif
    }

    public func apply(adapterId: String, baseModelId: String) async throws {
        #if canImport(CoreML) && !targetEnvironment(simulator) && os(iOS)
        throw MuseCoreError.unsupported("CoreML apply not yet wired — Sprint 27.11+")
        #else
        throw MuseCoreError.unsupported("CoreML unavailable on this platform")
        #endif
    }

    public func listAdapters() async throws -> [LoRAAdapter] {
        throw MuseCoreError.unsupported("CoreML list not yet wired — Sprint 27.11+")
    }

    public func setActive(adapterId: String) async throws {
        #if canImport(CoreML) && !targetEnvironment(simulator) && os(iOS)
        throw MuseCoreError.unsupported("CoreML setActive not yet wired")
        #else
        throw MuseCoreError.unsupported("CoreML unavailable on this platform")
        #endif
    }

    public func clearActive() async throws {
        _activeAdapterId = nil
    }
}