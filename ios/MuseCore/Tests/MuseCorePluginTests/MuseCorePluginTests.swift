// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseCorePluginTests.swift — 路由聚合测试

import XCTest

#if canImport(MuseCorePlugin)
    @testable import MuseCorePlugin
    @testable import MuseCoreLoRA
    @testable import MuseCoreRSI
#endif

final class MuseCorePluginTests: XCTestCase {

    func testDefaultCapabilitiesRegistered() {
        let caps = MuseCorePluginManager.shared.capabilities()
        let names = caps.map { $0.capability }
        XCTAssertTrue(names.contains(.loraTraining))
        XCTAssertTrue(names.contains(.loraApply))
        XCTAssertTrue(names.contains(.rsiV1))
    }

    func testCapabilityLookup() {
        let entry = MuseCorePluginManager.shared.capability("lora_training")
        XCTAssertNotNil(entry)
        XCTAssertEqual(entry?.capability, .loraTraining)
        XCTAssertEqual(entry?.version, "1.0")
    }

    func testCapabilityLookupUnknown() {
        let entry = MuseCorePluginManager.shared.capability("nonexistent")
        XCTAssertNil(entry)
    }

    func testCustomLoRATrainerInjection() async throws {
        // 注入 Mock 实现,然后训练一个 adapter,验证 router 走通了
        let trainer = MockLoRATrainer()
        MuseCorePluginManager.shared.setLoRATrainer(trainer)

        let req = LoRATrainRequest(adapterName: "test", baseModelId: "base")
        let resp = try await MuseCorePluginManager.shared.loraTrainer.train(request: req)
        XCTAssertEqual(resp.status, .ok)
    }
}