// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ReflectionEngine.swift — iOS 端自我反思引擎(Sprint 27.14 骨架)
//
// 镜像 Android :core:plugin:rsi/ReflectionEngine.kt
//
// 关键 fix(来自 Android 端的 bug):
//   - 只对**决策型 outcome**(promote / accept / apply / reject / skip)进行模式识别
//   - "analyze" / "system" 等中性事件不参与
//
// 5 种模式:
//   1. ALL_ACCEPT    — 用户几乎全部接受推荐
//   2. ALL_REJECT    — 用户几乎全部拒绝
//   3. MIXED         — 接受/拒绝交织
//   4. HIGH_VARIANCE — 反馈方差大,模式不稳
//   5. INSUFFICIENT_SAMPLES — 数据不足

import Foundation

public enum ReflectionPattern: String, Codable, Sendable {
    case allAccept = "ALL_ACCEPT"
    case allReject = "ALL_REJECT"
    case mixed = "MIXED"
    case highVariance = "HIGH_VARIANCE"
    case insufficientSamples = "INSUFFICIENT_SAMPLES"
}

public struct ReflectionResult: Codable, Equatable, Sendable {
    public let pattern: ReflectionPattern
    public let overallKappa: Double
    public let sampleCount: Int
    public let acceptRate: Double
    public let rejectRate: Double
    public let variance: Double
    public let needsAdjustment: Bool
    public let suggestedKappa: Double?
    public let suggestedVariance: Double?
    public let suggestion: String

    public init(
        pattern: ReflectionPattern,
        overallKappa: Double,
        sampleCount: Int,
        acceptRate: Double,
        rejectRate: Double,
        variance: Double,
        needsAdjustment: Bool,
        suggestedKappa: Double?,
        suggestedVariance: Double?,
        suggestion: String
    ) {
        self.pattern = pattern
        self.overallKappa = overallKappa
        self.sampleCount = sampleCount
        self.acceptRate = acceptRate
        self.rejectRate = rejectRate
        self.variance = variance
        self.needsAdjustment = needsAdjustment
        self.suggestedKappa = suggestedKappa
        self.suggestedVariance = suggestedVariance
        self.suggestion = suggestion
    }
}

public actor ReflectionEngine {

    private let decisionLog: DecisionLog
    private let recentN: Int

    /// 决策 outcome(其余 outcome 是中性事件,不参与模式识别)
    private static let decisionOutcomes: Set<String> = [
        "promote", "accept", "apply", "reject", "skip",
    ]

    public init(decisionLog: DecisionLog, recentN: Int = 100) {
        self.decisionLog = decisionLog
        self.recentN = recentN
    }

    public func reflect() -> ReflectionResult {
        let allEntries = await decisionLog.recent(recentN)
        let entries = allEntries.filter {
            Self.decisionOutcomes.contains($0.outcome)
        }

        guard entries.count >= 10 else {
            return ReflectionResult(
                pattern: .insufficientSamples,
                overallKappa: 0.5,
                sampleCount: entries.count,
                acceptRate: 0.5,
                rejectRate: 0.5,
                variance: 0,
                needsAdjustment: false,
                suggestedKappa: nil,
                suggestedVariance: nil,
                suggestion: "样本不足 (\(entries.count) < 10),暂不调节"
            )
        }

        // accept = (accept/apply/promote); reject = (reject/skip)
        let acceptCount = entries.filter {
            ["accept", "apply", "promote"].contains($0.outcome)
        }.count
        let rejectCount = entries.filter {
            ["reject", "skip"].contains($0.outcome)
        }.count
        let acceptRate = Double(acceptCount) / Double(entries.count)
        let rejectRate = Double(rejectCount) / Double(entries.count)

        // kappa:基于 acceptRate 推一个简单 sigmoid
        let overallKappa = 0.5 + (acceptRate - 0.5) * 0.8
        let variance = acceptRate * (1 - acceptRate)

        // 模式识别
        let pattern: ReflectionPattern
        let needsAdjustment: Bool
        var suggestedKappa: Double? = nil
        var suggestedVariance: Double? = nil
        var suggestion: String

        if acceptRate >= 0.85 {
            pattern = .allAccept
            needsAdjustment = false
            suggestion = "用户普遍接受,阈值已合适,无需调节"
        } else if rejectRate >= 0.85 {
            pattern = .allReject
            needsAdjustment = true
            suggestedKappa = max(0.4, overallKappa - 0.05)
            suggestion = "用户普遍拒绝,适度放宽 kappa 阈值"
        } else if variance >= 0.20 {
            pattern = .highVariance
            needsAdjustment = true
            suggestedVariance = min(0.25, variance + 0.02)
            suggestion = "反馈方差大,适度提高方差阈值以稳定"
        } else {
            pattern = .mixed
            needsAdjustment = false
            suggestion = "接受/拒绝交织,维持现状"
        }

        return ReflectionResult(
            pattern: pattern,
            overallKappa: overallKappa,
            sampleCount: entries.count,
            acceptRate: acceptRate,
            rejectRate: rejectRate,
            variance: variance,
            needsAdjustment: needsAdjustment,
            suggestedKappa: suggestedKappa,
            suggestedVariance: suggestedVariance,
            suggestion: suggestion
        )
    }
}