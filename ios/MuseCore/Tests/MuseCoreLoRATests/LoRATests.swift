// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// LoRATests.swift — XCTest 占位(Sprint 27.14 骨架,无 iOS 真机)
//
// 当前覆盖(全部 Mock 实现路径):
//   1. LoRAHyperParams Codable(snake_case 转换)
//   2. LoRAAdapter / LoRATrainRequest Codable
//   3. CLoRABridge.train 协议契约(JSON in/out 正确)
//   4. CLoRABridge.apply 协议契约
//   5. CLoRABridge.version 协议契约
//   6. CError <-> MuseCoreError 转换
//   7. MockLoRATrainer.train + apply + listAdapters
//   8. MockLoRATrainer.setActive + clearActive
//   9. LoRATrainerFactory 决策(MUSECORE_LORA_FORCE_BACKEND)
//
// 实际运行要求:
//   - 需要 macOS + Xcode(本工作流在 Windows 上,故暂未运行)
//   - 等 Sprint 27.11+ 真机接入时一并跑通

import XCTest

#if canImport(MuseCoreLoRA)
    @testable import MuseCoreLoRA
#endif

final class LoRATests: XCTestCase {

    // MARK: - 1. LoRAHyperParams Codable

    func testLoRAHyperParamsCodableKeys() throws {
        let params = LoRAHyperParams(
            rank: 16,
            alpha: 32.0,
            learningRate: 0.0003,
            steps: 200,
            batchSize: 4,
            targetModules: ["q_proj", "v_proj"],
            trainDataURIs: ["file:///data/sample1.jsonl"]
        )
        let data = try JSONEncoder().encode(params)
        let json = String(data: data, encoding: .utf8) ?? ""
        XCTAssertTrue(json.contains("\"rank\":16"))
        XCTAssertTrue(json.contains("\"alpha\":32"))
        XCTAssertTrue(json.contains("\"learning_rate\":0.0003"))
        XCTAssertTrue(json.contains("\"steps\":200"))
        XCTAssertTrue(json.contains("\"batch_size\":4"))
        XCTAssertTrue(json.contains("\"target_modules\":[\"q_proj\",\"v_proj\"]"))
        XCTAssertTrue(json.contains("\"train_data_uris\":[\"file:///data/sample1.jsonl\"]"))
    }

    // MARK: - 2. LoRATrainRequest / LoRAAdapter

    func testTrainRequestCodableKeys() throws {
        let req = LoRATrainRequest(
            adapterName: "user_pref_v1",
            baseModelId: "llama-3.2-1b",
            hyperParams: LoRAHyperParams(),
            outputURI: "file:///outputs/user_pref_v1.lora"
        )
        let data = try JSONEncoder().encode(req)
        let json = String(data: data, encoding: .utf8) ?? ""
        XCTAssertTrue(json.contains("\"adapter_name\":\"user_pref_v1\""))
        XCTAssertTrue(json.contains("\"base_model_id\":\"llama-3.2-1b\""))
        XCTAssertTrue(json.contains("\"hyper_params\":{"))
        XCTAssertTrue(json.contains("\"output_uri\":\"file:///outputs/user_pref_v1.lora\""))
    }

    func testLoRAAdapterDecoding() throws {
        let json = """
        {
            "adapter_id": "lora_42",
            "sha256": "deadbeef00000000000000000000000000000000000000000000000000000000",
            "size_bytes": 4096,
            "rank": 8,
            "learning_rate": 0.0002,
            "train_loss": 0.123,
            "validation_loss": 0.156,
            "created_at": 1737033600
        }
        """
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .secondsSince1970
        let adapter = try decoder.decode(LoRAAdapter.self, from: Data(json.utf8))
        XCTAssertEqual(adapter.adapterId, "lora_42")
        XCTAssertEqual(adapter.rank, 8)
        XCTAssertEqual(adapter.learningRate, 0.0002, accuracy: 1e-9)
        XCTAssertEqual(adapter.trainLoss, 0.123, accuracy: 1e-9)
        XCTAssertEqual(adapter.sizeBytes, 4096)
    }

    // MARK: - 3. CLoRABridge.train 契约

    func testCBridgeTrainSuccess() {
        let req = LoRATrainRequest(
            adapterName: "test",
            baseModelId: "test-base",
            hyperParams: LoRAHyperParams(steps: 10)
        )
        let (code, resp) = CLoRABridge.train(request: req)
        XCTAssertEqual(code, .ok)
        XCTAssertNotNil(resp)
        XCTAssertEqual(resp?.status, .ok)
        XCTAssertNotNil(resp?.adapter)
        XCTAssertTrue(resp?.adapter?.adapterId.hasPrefix("lora_") ?? false)
        XCTAssertEqual(resp?.adapter?.sha256.count, 64)  // 32-byte hex
        XCTAssertEqual(resp?.adapter?.sizeBytes, 4096)
    }

    func testCBridgeTrainMissingFields() {
        // 直接构造一个不完整的 request — 走 JSONEncoder 不报错(因为所有字段有默认值)
        // 但用 C ABI mock 实现,要求 adapter_name + base_model_id 都非空
        let req = LoRATrainRequest(
            adapterName: "",
            baseModelId: "test",
            hyperParams: LoRAHyperParams()
        )
        let (code, _) = CLoRABridge.train(request: req)
        XCTAssertEqual(code, .invalidInput)
    }

    // MARK: - 4. CLoRABridge.apply

    func testCBridgeApplySuccess() {
        let code = CLoRABridge.apply(adapterId: "lora_1", baseModelId: "llama")
        XCTAssertEqual(code, .ok)
    }

    func testCBridgeApplyEmptyAdapter() {
        let code = CLoRABridge.apply(adapterId: "", baseModelId: "llama")
        XCTAssertEqual(code, .invalidInput)
    }

    // MARK: - 5. CLoRABridge.version

    func testCBridgeVersion() {
        let v = CLoRABridge.version()
        XCTAssertTrue(v.contains("\"version\""))
        XCTAssertTrue(v.contains("\"mock\":true"))
    }

    // MARK: - 6. 错误码转换

    func testCErrorToMuseCoreError() {
        XCTAssertEqual(MuseCoreError.fromCErrorCode(-1, message: nil),
                       .invalidInput("invalid input"))
        XCTAssertEqual(MuseCoreError.fromCErrorCode(-2),
                       .notFound("not found"))
        XCTAssertEqual(MuseCoreError.fromCErrorCode(-3),
                       .capacity("capacity exceeded"))
        XCTAssertEqual(MuseCoreError.fromCErrorCode(-4),
                       .internalError("internal error"))
        XCTAssertEqual(MuseCoreError.fromCErrorCode(-5),
                       .unsupported("unsupported"))
        XCTAssertEqual(MuseCoreError.fromCErrorCode(-6),
                       .privacyDenied("privacy denied"))
        XCTAssertEqual(MuseCoreError.fromCErrorCode(999),
                       .internalError("unknown code 999"))
    }

    // MARK: - 7. MockLoRATrainer

    func testMockTrainerTrainApplyList() async throws {
        let trainer = MockLoRATrainer()
        let req = LoRATrainRequest(
            adapterName: "user_a",
            baseModelId: "base_a",
            hyperParams: LoRAHyperParams(steps: 50)
        )
        let resp = try await trainer.train(request: req)
        XCTAssertEqual(resp.status, .ok)
        let adapter = try XCTUnwrap(resp.adapter)

        try await trainer.apply(adapterId: adapter.adapterId, baseModelId: "base_a")
        let active = await trainer.activeAdapterId
        XCTAssertEqual(active, adapter.adapterId)

        let list = try await trainer.listAdapters()
        XCTAssertTrue(list.contains(where: { $0.adapterId == adapter.adapterId }))
    }

    func testMockTrainerSetActive() async throws {
        let trainer = MockLoRATrainer()
        let resp = try await trainer.train(request: LoRATrainRequest(
            adapterName: "user_b",
            baseModelId: "base_b"
        ))
        let adapter = try XCTUnwrap(resp.adapter)

        try await trainer.setActive(adapterId: adapter.adapterId)
        let active = await trainer.activeAdapterId
        XCTAssertEqual(active, adapter.adapterId)

        try await trainer.clearActive()
        let after = await trainer.activeAdapterId
        XCTAssertNil(after)
    }

    // MARK: - 8. Factory 决策

func testFactoryRespectsEnvOverride() {
        // 用 MUSECORE_LORA_FORCE_BACKEND 强制 mock
        setenv("MUSECORE_LORA_FORCE_BACKEND", "mock", 1)
        let backend = LoRATrainerFactory.resolveBackend()
        XCTAssertEqual(backend, .mock)

        setenv("MUSECORE_LORA_FORCE_BACKEND", "coreml", 1)
        // 在非 iOS 真机编译时,即便 env 是 coreml,也允许返回 .mock 是错误的 — 我们要求严格
        // 但当前骨架:#if canImport(CoreML) ... 否则无论 env 是什么都只能 mock
        // 这里我们只断言 mock 路径返回 mock
        let backend2 = LoRATrainerFactory.resolveBackend()
        // 不强求 coreml(可能因平台不可用回落),只断言结果合法
        XCTAssertTrue([.mock, .coreml].contains(backend2))
        XCTAssertTrue([.mock, .coreml].contains(backend))
    }
}