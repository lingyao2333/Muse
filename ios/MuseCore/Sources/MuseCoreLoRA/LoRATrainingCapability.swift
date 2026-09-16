// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// LoRATrainingCapability.swift — iOS LoRA 训练 Capability Swift 协议
//
// 镜像 Android `LoRATrainingCapability` 接口。
// 设计要点:
//   - async/await + throws(Swift Concurrency)
//   - 单一职责:训练 / 应用 / 列表 三组方法
//   - Sendable:可在 actor 间传递
//   - 默认实现走 C-ABI(Mock,等真机切换为 CoreML 实现)
//
// 命名:
//   - 协议方法 `train` / `apply` / `listAdapters`(避免和 Swift 关键字 conflict)
//   - 错误用 MuseCoreError(本地定义,见 MuseCoreError.swift)

import Foundation

/// LoRA 训练能力契约
public protocol LoRATrainingCapability: Sendable {
    /// 训练一个新的 LoRA 适配器
    func train(request: LoRATrainRequest) async throws -> LoRATrainResponse

    /// 把已有适配器应用到主模型
    /// - Parameters:
    ///   - adapterId: 已训练好的适配器 ID
    ///   - baseModelId: 要应用到的目标模型
    func apply(adapterId: String, baseModelId: String) async throws

    /// 列出本地所有 LoRA 适配器
    func listAdapters() async throws -> [LoRAAdapter]
}

/// LoRA 应用能力契约(独立协议,Android 端同样独立)
public protocol LoRAApplyCapability: Sendable {
    /// 当前激活的适配器 ID(可空)
    var activeAdapterId: String? { get async }

    /// 把指定适配器设为激活(卸载旧激活)
    func setActive(adapterId: String) async throws

    /// 卸载当前激活(主模型回到 base)
    func clearActive() async throws
}

/// 默认错误类型(本模块)
public enum MuseCoreError: Error, Equatable, Sendable {
    case invalidInput(String)
    case notFound(String)
    case capacity(String)
    case internalError(String)
    case unsupported(String)
    case privacyDenied(String)

    /// 从 C ABI 错误码转 Swift 错误
    public static func fromCErrorCode(_ code: Int32, message: String? = nil) -> MuseCoreError {
        switch code {
        case -1: return .invalidInput(message ?? "invalid input")
        case -2: return .notFound(message ?? "not found")
        case -3: return .capacity(message ?? "capacity exceeded")
        case -4: return .internalError(message ?? "internal error")
        case -5: return .unsupported(message ?? "unsupported")
        case -6: return .privacyDenied(message ?? "privacy denied")
        default: return .internalError("unknown code \(code)")
        }
    }
}