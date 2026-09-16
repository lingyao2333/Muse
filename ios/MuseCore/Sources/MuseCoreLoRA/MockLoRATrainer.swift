// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MockLoRATrainer.swift — LoRA Capability 的 Mock 实现
//
// 用途:
//   - 默认实现(Sprint 27.14 骨架阶段,所有路径走这里)
//   - 单元测试无需 iOS 真机
//   - 等 Sprint 27.11+ 真机验证后,通过 LoRATrainerFactory 切换到 CoreML
//
// 镜像:Android `LoRAService.kt`(name="lora_service", version="1.0", mock=true)
//
// 行为:
//   - 训练:走 C-ABI(MuseLoRABridge.cpp 的 mock 实现)
//   - 应用:本地 actor 状态记录 active adapter ID
//   - 列表:转调 list,缓存到 actor 内

import Foundation

public actor MockLoRATrainer: LoRATrainingCapability, LoRAApplyCapability {

    public init() {}

    private var cachedAdapters: [LoRAAdapter] = []
    private var _activeAdapterId: String?

    public var activeAdapterId: String? {
        get async { _activeAdapterId }
    }

    public func train(request: LoRATrainRequest) async throws -> LoRATrainResponse {
        let (code, resp) = CLoRABridge.train(request: request)
        if code != .ok {
            throw MuseCoreError.fromCErrorCode(code.rawValue)
        }
        guard let resp else {
            throw MuseCoreError.internalError("empty response")
        }
        if let adapter = resp.adapter {
            cachedAdapters.append(adapter)
            // 限定缓存上限 50(对应 Android LoRARepository maxAdapters)
            if cachedAdapters.count > 50 {
                cachedAdapters.removeFirst(cachedAdapters.count - 50)
            }
        }
        return resp
    }

    public func apply(adapterId: String, baseModelId: String) async throws {
        let code = CLoRABridge.apply(adapterId: adapterId, baseModelId: baseModelId)
        if code != .ok {
            throw MuseCoreError.fromCErrorCode(code.rawValue)
        }
        _activeAdapterId = adapterId
    }

    public func listAdapters() async throws -> [LoRAAdapter] {
        if !cachedAdapters.isEmpty {
            return cachedAdapters
        }
        let (code, list) = CLoRABridge.list()
        if code != .ok {
            throw MuseCoreError.fromCErrorCode(code.rawValue)
        }
        cachedAdapters = list
        return list
    }

    public func setActive(adapterId: String) async throws {
        let code = CLoRABridge.apply(adapterId: adapterId, baseModelId: "default")
        if code != .ok {
            throw MuseCoreError.fromCErrorCode(code.rawValue)
        }
        _activeAdapterId = adapterId
    }

    public func clearActive() async throws {
        _activeAdapterId = nil
    }
}