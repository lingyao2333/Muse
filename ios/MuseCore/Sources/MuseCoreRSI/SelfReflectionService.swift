// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SelfReflectionService.swift — iOS 端自我反思门面服务(Sprint 27.14 骨架)
//
// 镜像 Android :core:plugin:rsi/SelfReflectionService.kt
//
// 公开方法:
//   - runOnce(config) -> RSIConfig
//   - reflect() -> ReflectionResult(只分析不调节,供 Settings UI 显示洞察)
//   - history() -> [AdjustmentRecord]
//
// 触发模式:
//   - manual:用户点击"立即反思"按钮
//   - scheduled:系统 BGTask(每日一次)
//   - threshold:决策数达到 N 条时触发(可选)

import Foundation

public enum ReflectionTrigger: String, Sendable {
    case manual = "MANUAL"
    case scheduled = "SCHEDULED"
    case threshold = "THRESHOLD"
}

public actor SelfReflectionService {

    private let decisionLog: DecisionLog
    private let reflectionEngine: ReflectionEngine
    private let adjustmentPolicy: AdjustmentPolicy

    public init(
        decisionLog: DecisionLog? = nil,
        reflectionEngine: ReflectionEngine? = nil,
        adjustmentPolicy: AdjustmentPolicy? = nil
    ) {
        let log = decisionLog ?? DecisionLog()
        self.decisionLog = log
        self.reflectionEngine = reflectionEngine ?? ReflectionEngine(decisionLog: log)
        self.adjustmentPolicy = adjustmentPolicy ?? AdjustmentPolicy(decisionLog: log)
    }

    /// 触发一次反思(分析 + 调节),返回更新后的 config
    public func runOnce(
        config: RSIConfig,
        trigger: ReflectionTrigger = .manual
    ) async -> RSIConfig {
        await decisionLog.record(
            type: .promoter,
            context: "reflection_triggered_\(trigger.rawValue)",
            outcome: "analyze"
        )

        let result = await reflectionEngine.reflect()
        let (adjusted, record) = await adjustmentPolicy.apply(current: config, result: result)

        if record != nil {
            await decisionLog.record(
                type: .promoter,
                context: "adjustment_completed",
                outcome: "applied",
                kappa: result.overallKappa,
                notes: "pattern=\(result.pattern.rawValue)"
            )
        }

        return adjusted
    }

    /// 只分析不调节(供 UI 展示洞察)
    public func reflect() async -> ReflectionResult {
        await reflectionEngine.reflect()
    }

    /// 调节历史(UI 显示时间线)
    public func history() async -> [AdjustmentRecord] {
        await adjustmentPolicy.history()
    }

    /// 决策日志大小(UI 显示)
    public func decisionLogSize() async -> Int {
        await decisionLog.size()
    }
}