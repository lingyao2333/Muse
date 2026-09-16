// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// AdjustmentPolicy.swift — iOS 端自我调节策略(安全阈值)
//
// 镜像 Android :core:plugin:rsi/AdjustmentPolicy.kt
//
// 关键安全约束:
//   1. 每次调节幅度受限(±0.05)
//   2. 24h 最小间隔
//   3. 总阈值上下限
//   4. 无变化时跳过
//
// Swift 实现:
//   - 用 actor 自带隔离(NOT NSLock — 不易出错)
//   - `lastAdjustmentAt` 用 Date() 时间戳

import Foundation

public struct RSIAdjustmentLimits: Sendable {
    public let minKappaThreshold: Double
    public let maxKappaThreshold: Double
    public let minVarianceThreshold: Double
    public let maxVarianceThreshold: Double
    public let maxKappaAdjustment: Double
    public let maxVarianceAdjustment: Double
    public let minAdjustmentIntervalMs: Int64

    public static let `default` = RSIAdjustmentLimits(
        minKappaThreshold: 0.3,
        maxKappaThreshold: 0.9,
        minVarianceThreshold: 0.05,
        maxVarianceThreshold: 0.30,
        maxKappaAdjustment: 0.05,
        maxVarianceAdjustment: 0.02,
        minAdjustmentIntervalMs: 24 * 60 * 60 * 1000
    )
}

public struct RSIConfig: Codable, Equatable, Sendable {
    public var kappaPromoteThreshold: Double
    public var kappaVarianceThreshold: Double
    public var cloudEnabled: Bool

    public init(
        kappaPromoteThreshold: Double = 0.65,
        kappaVarianceThreshold: Double = 0.15,
        cloudEnabled: Bool = false
    ) {
        self.kappaPromoteThreshold = kappaPromoteThreshold
        self.kappaVarianceThreshold = kappaVarianceThreshold
        self.cloudEnabled = cloudEnabled
    }
}

public struct AdjustmentRecord: Codable, Equatable, Sendable {
    public let timestamp: Date
    public let pattern: ReflectionPattern
    public let beforeKappa: Double
    public let afterKappa: Double
    public let beforeVariance: Double
    public let afterVariance: Double
    public let reason: String
}

public actor AdjustmentPolicy {

    private let limits: RSIAdjustmentLimits
    private let decisionLog: DecisionLog
    private var lastAdjustmentAt: Date?
    private var history: [AdjustmentRecord] = []

    public init(
        limits: RSIAdjustmentLimits = .default,
        decisionLog: DecisionLog
    ) {
        self.limits = limits
        self.decisionLog = decisionLog
    }

    /// 应用一次调节
    /// - Returns: (更新后的 config, 可空的 record)
    public func apply(
        current: RSIConfig,
        result: ReflectionResult
    ) async -> (RSIConfig, AdjustmentRecord?) {
        // 1) 间隔检查
        if let last = lastAdjustmentAt,
           Date().timeIntervalSince(last) * 1000 < Double(limits.minAdjustmentIntervalMs) {
            await decisionLog.record(
                type: .promoter,
                context: "adjustment_skipped_too_soon",
                outcome: "skip",
                notes: "上次调节距今不足 24h"
            )
            return (current, nil)
        }

        // 2) 如果不需要调节,直接返回
        if !result.needsAdjustment {
            await decisionLog.record(
                type: .promoter,
                context: "reflection_\(result.pattern.rawValue)",
                outcome: "no_adjustment_needed",
                notes: result.suggestion
            )
            return (current, nil)
        }

        // 3) 计算新阈值
        let beforeKappa = current.kappaPromoteThreshold
        let beforeVariance = current.kappaVarianceThreshold

        let newKappa: Double = {
            guard let suggested = result.suggestedKappa else { return beforeKappa }
            let delta = suggested - beforeKappa
            let clamped = max(-limits.maxKappaAdjustment, min(limits.maxKappaAdjustment, delta))
            return min(limits.maxKappaThreshold, max(limits.minKappaThreshold, beforeKappa + clamped))
        }()

        let newVariance: Double = {
            guard let suggested = result.suggestedVariance else { return beforeVariance }
            let delta = suggested - beforeVariance
            let clamped = max(-limits.maxVarianceAdjustment, min(limits.maxVarianceAdjustment, delta))
            return min(limits.maxVarianceThreshold, max(limits.minVarianceThreshold, beforeVariance + clamped))
        }()

        // 4) 检查是否真有变化
        if newKappa == beforeKappa && newVariance == beforeVariance {
            await decisionLog.record(
                type: .promoter,
                context: "adjustment_no_change",
                outcome: "skip",
                notes: "调整后无变化(已在边界)"
            )
            return (current, nil)
        }

        // 5) 应用
        let adjusted = RSIConfig(
            kappaPromoteThreshold: newKappa,
            kappaVarianceThreshold: newVariance,
            cloudEnabled: current.cloudEnabled
        )
        lastAdjustmentAt = Date()

        let record = AdjustmentRecord(
            timestamp: lastAdjustmentAt!,
            pattern: result.pattern,
            beforeKappa: beforeKappa,
            afterKappa: newKappa,
            beforeVariance: beforeVariance,
            afterVariance: newVariance,
            reason: result.suggestion
        )
        history.append(record)

        await decisionLog.record(
            type: .promoter,
            context: "adjustment_applied",
            outcome: "applied",
            kappa: result.overallKappa,
            notes: "pattern=\(result.pattern.rawValue)"
        )

        return (adjusted, record)
    }

    public func history() -> [AdjustmentRecord] { history }

    /// 测试用 — 重置 lastAdjustmentAt
    public func resetForTest() {
        lastAdjustmentAt = nil
        history.removeAll()
    }
}