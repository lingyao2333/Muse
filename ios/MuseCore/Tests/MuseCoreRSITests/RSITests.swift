// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// RSITests.swift — XCTest 占位(Sprint 27.14 骨架,无 iOS 真机)
//
// 覆盖:
//   1. DecisionLog.record + recent + filterByOutcome
//   2. DecisionLog 大小上限(超过 maxCacheSize 自动丢弃最旧)
//   3. ReflectionEngine 5 种模式(ALL_ACCEPT/ALL_REJECT/MIXED/HIGH_VARIANCE/INSUFFICIENT_SAMPLES)
//   4. ReflectionEngine 过滤中性 outcome("analyze" 不参与模式识别)
//   5. AdjustmentPolicy 间隔(24h 内不允许第二次)
//   6. AdjustmentPolicy 边界保护(新值在 min/max 之间)
//   7. AdjustmentPolicy 无变化跳过
//   8. SelfReflectionService.runOnce 端到端

import XCTest

#if canImport(MuseCoreRSI)
    @testable import MuseCoreRSI
#endif

final class RSITests: XCTestCase {

    // MARK: - 1. DecisionLog

    func testDecisionLogRecordAndRecent() async throws {
        let log = DecisionLog(customURL: tempURL("decisions-1.jsonl"))
        await log.record(type: .promoter, context: "ctx1", outcome: "accept", kappa: 0.7)
        await log.record(type: .operator, context: "ctx2", outcome: "reject")
        let recent = await log.recent(10)
        XCTAssertEqual(recent.count, 2)
        XCTAssertEqual(recent.last?.outcome, "reject")
    }

    func testDecisionLogFilterByOutcome() async throws {
        let log = DecisionLog(customURL: tempURL("decisions-2.jsonl"))
        await log.record(type: .promoter, context: "c1", outcome: "accept")
        await log.record(type: .promoter, context: "c2", outcome: "analyze")
        await log.record(type: .promoter, context: "c3", outcome: "reject")
        let filtered = await log.filterByOutcome(["accept", "reject"])
        XCTAssertEqual(filtered.count, 2)
    }

    func testDecisionLogCacheOverflow() async throws {
        let log = DecisionLog(customURL: tempURL("decisions-3.jsonl"))
        // 默认 maxCacheSize=500
        for i in 0..<510 {
            await log.record(type: .system, context: "c\(i)", outcome: "info")
        }
        let size = await log.size()
        XCTAssertEqual(size, 500)
    }

    // MARK: - 2. ReflectionEngine — 样本不足

    func testReflectionInsufficientSamples() async throws {
        let log = DecisionLog(customURL: tempURL("refl-1.jsonl"))
        let engine = ReflectionEngine(decisionLog: log)
        let result = await engine.reflect()
        XCTAssertEqual(result.pattern, .insufficientSamples)
        XCTAssertFalse(result.needsAdjustment)
        XCTAssertEqual(result.sampleCount, 0)
    }

    // MARK: - 3. ReflectionEngine — ALL_ACCEPT

    func testReflectionAllAccept() async throws {
        let log = DecisionLog(customURL: tempURL("refl-2.jsonl"))
        for _ in 0..<15 {
            await log.record(type: .promoter, context: "c", outcome: "accept", kappa: 0.85)
        }
        let engine = ReflectionEngine(decisionLog: log)
        let result = await engine.reflect()
        XCTAssertEqual(result.pattern, .allAccept)
        XCTAssertFalse(result.needsAdjustment)
        XCTAssertEqual(result.sampleCount, 15)
        XCTAssertEqual(result.acceptRate, 1.0, accuracy: 1e-9)
    }

    // MARK: - 4. ReflectionEngine — ALL_REJECT

    func testReflectionAllReject() async throws {
        let log = DecisionLog(customURL: tempURL("refl-3.jsonl"))
        for _ in 0..<15 {
            await log.record(type: .promoter, context: "c", outcome: "reject")
        }
        let engine = ReflectionEngine(decisionLog: log)
        let result = await engine.reflect()
        XCTAssertEqual(result.pattern, .allReject)
        XCTAssertTrue(result.needsAdjustment)
        XCTAssertNotNil(result.suggestedKappa)
    }

    // MARK: - 5. ReflectionEngine — MIXED

    func testReflectionMixed() async throws {
        let log = DecisionLog(customURL: tempURL("refl-4.jsonl"))
        for _ in 0..<6 {
            await log.record(type: .promoter, context: "c", outcome: "accept")
        }
        for _ in 0..<6 {
            await log.record(type: .promoter, context: "c", outcome: "reject")
        }
        let engine = ReflectionEngine(decisionLog: log)
        let result = await engine.reflect()
        XCTAssertEqual(result.pattern, .mixed)
        XCTAssertFalse(result.needsAdjustment)
        XCTAssertEqual(result.sampleCount, 12)
        XCTAssertEqual(result.acceptRate, 0.5, accuracy: 1e-9)
    }

    // MARK: - 6. ReflectionEngine — HIGH_VARIANCE

    func testReflectionHighVariance() async throws {
        let log = DecisionLog(customURL: tempURL("refl-5.jsonl"))
        // 60/40 接近 0.5,variance = 0.24 > 0.20
        for _ in 0..<6 {
            await log.record(type: .promoter, context: "c", outcome: "accept")
        }
        for _ in 0..<4 {
            await log.record(type: .promoter, context: "c", outcome: "reject")
        }
        let engine = ReflectionEngine(decisionLog: log)
        let result = await engine.reflect()
        XCTAssertEqual(result.pattern, .highVariance)
        XCTAssertTrue(result.needsAdjustment)
        XCTAssertNotNil(result.suggestedVariance)
    }

    // MARK: - 7. ReflectionEngine — 过滤中性 outcome

    func testReflectionFiltersNonDecisionOutcomes() async throws {
        let log = DecisionLog(customURL: tempURL("refl-6.jsonl"))
        // 15 条 "analyze"(中性) + 5 条 "accept"(< 10 阈值 → INSUFFICIENT)
        for _ in 0..<15 {
            await log.record(type: .promoter, context: "c", outcome: "analyze")
        }
        for _ in 0..<5 {
            await log.record(type: .promoter, context: "c", outcome: "accept")
        }
        let engine = ReflectionEngine(decisionLog: log)
        let result = await engine.reflect()
        // 即便总记录 20,过滤后只有 5 < 10,仍是 INSUFFICIENT_SAMPLES
        XCTAssertEqual(result.pattern, .insufficientSamples)
        XCTAssertEqual(result.sampleCount, 5)
    }

    // MARK: - 8. AdjustmentPolicy — 间隔保护

    func testAdjustmentPolicy24HourGap() async throws {
        let log = DecisionLog(customURL: tempURL("adj-1.jsonl"))
        let policy = AdjustmentPolicy(decisionLog: log)

        let result = ReflectionResult(
            pattern: .allReject,
            overallKappa: 0.3,
            sampleCount: 20,
            acceptRate: 0.1,
            rejectRate: 0.9,
            variance: 0.09,
            needsAdjustment: true,
            suggestedKappa: 0.4,
            suggestedVariance: nil,
            suggestion: "放宽 kappa"
        )
        let cfg = RSIConfig()
        let (cfg1, record1) = await policy.apply(current: cfg, result: result)
        XCTAssertNotNil(record1)
        XCTAssertLessThan(cfg1.kappaPromoteThreshold, cfg.kappaPromoteThreshold)

        // 第二次紧接 → 应被跳过
        let (cfg2, record2) = await policy.apply(current: cfg1, result: result)
        XCTAssertNil(record2)
        XCTAssertEqual(cfg1.kappaPromoteThreshold, cfg2.kappaPromoteThreshold)
    }

    // MARK: - 9. AdjustmentPolicy — 边界保护

    func testAdjustmentPolicyBoundaryClamp() async throws {
        let log = DecisionLog(customURL: tempURL("adj-2.jsonl"))
        let policy = AdjustmentPolicy(decisionLog: log)

        // 极端建议:kappa 调到 0.0(会被夹到下限 0.3)
        let result = ReflectionResult(
            pattern: .allReject,
            overallKappa: 0.1,
            sampleCount: 20,
            acceptRate: 0.0,
            rejectRate: 1.0,
            variance: 0.0,
            needsAdjustment: true,
            suggestedKappa: 0.0,
            suggestedVariance: 1.0,
            suggestion: "极端建议"
        )
        let cfg = RSIConfig()
        let (cfg1, _) = await policy.apply(current: cfg, result: result)
        XCTAssertGreaterThanOrEqual(cfg1.kappaPromoteThreshold, 0.3)
        XCTAssertLessThanOrEqual(cfg1.kappaVarianceThreshold, 0.30)
    }

    // MARK: - 10. AdjustmentPolicy — 无变化跳过

    func testAdjustmentPolicyNoChange() async throws {
        let log = DecisionLog(customURL: tempURL("adj-3.jsonl"))
        let policy = AdjustmentPolicy(decisionLog: log)

        // needsAdjustment=false,直接返回
        let result = ReflectionResult(
            pattern: .mixed,
            overallKappa: 0.5,
            sampleCount: 20,
            acceptRate: 0.5,
            rejectRate: 0.5,
            variance: 0.25,
            needsAdjustment: false,
            suggestedKappa: nil,
            suggestedVariance: nil,
            suggestion: "维持"
        )
        let cfg = RSIConfig()
        let (cfg1, record) = await policy.apply(current: cfg, result: result)
        XCTAssertNil(record)
        XCTAssertEqual(cfg.kappaPromoteThreshold, cfg1.kappaPromoteThreshold)
    }

    // MARK: - 11. SelfReflectionService — 端到端

    func testSelfReflectionServiceRunOnce() async throws {
        let log = DecisionLog(customURL: tempURL("svc-1.jsonl"))
        for _ in 0..<15 {
            await log.record(type: .promoter, context: "c", outcome: "reject")
        }
        let service = SelfReflectionService(decisionLog: log)
        let cfg = RSIConfig()
        let updated = await service.runOnce(config: cfg, trigger: .manual)
        XCTAssertLessThan(updated.kappaPromoteThreshold, cfg.kappaPromoteThreshold)
    }

    func testSelfReflectionServiceReflectOnly() async throws {
        let log = DecisionLog(customURL: tempURL("svc-2.jsonl"))
        for _ in 0..<15 {
            await log.record(type: .promoter, context: "c", outcome: "accept")
        }
        let service = SelfReflectionService(decisionLog: log)
        let result = await service.reflect()
        XCTAssertEqual(result.pattern, .allAccept)
    }

    // MARK: - 工具

    private func tempURL(_ name: String) -> URL {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("MuseRSITests", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent(name)
    }
}