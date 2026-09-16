// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// LoRAAdapter.swift — LoRA 适配器 artifact 镜像
//
// 镜像 Android LoRAInfo + LoRATrainResult
// 主要字段:
//   - adapterId: 唯一 ID(形如 lora_<seq>)
//   - sha256: 内容指纹(hex 64 字符)
//   - sizeBytes: artifact 字节数
//   - rank: 训练时的秩
//   - learningRate: 训练学习率
//   - trainLoss / validationLoss: 训练收敛指标
//   - createdAt: 创建时间戳
//
// Sendable + Equatable:可在 actor 间传递 + 测试断言

import Foundation

public struct LoRAAdapter: Codable, Equatable, Identifiable, Sendable {
    public let adapterId: String
    public let sha256: String
    public let sizeBytes: Int64
    public let rank: Int
    public let learningRate: Double
    public let trainLoss: Double
    public let validationLoss: Double
    public let createdAt: Date

    public var id: String { adapterId }

    public init(
        adapterId: String,
        sha256: String,
        sizeBytes: Int64,
        rank: Int,
        learningRate: Double,
        trainLoss: Double,
        validationLoss: Double,
        createdAt: Date = Date()
    ) {
        self.adapterId = adapterId
        self.sha256 = sha256
        self.sizeBytes = sizeBytes
        self.rank = rank
        self.learningRate = learningRate
        self.trainLoss = trainLoss
        self.validationLoss = validationLoss
        self.createdAt = createdAt
    }
}

extension LoRAAdapter {
    enum CodingKeys: String, CodingKey {
        case adapterId = "adapter_id"
        case sha256
        case sizeBytes = "size_bytes"
        case rank
        case learningRate = "learning_rate"
        case trainLoss = "train_loss"
        case validationLoss = "validation_loss"
        case createdAt = "created_at"
    }
}

/// 训练请求(对齐 LoRATrainRequest)
public struct LoRATrainRequest: Codable, Equatable, Sendable {
    public let adapterName: String
    public let baseModelId: String
    public let hyperParams: LoRAHyperParams
    public let outputURI: String?

    public init(
        adapterName: String,
        baseModelId: String,
        hyperParams: LoRAHyperParams = .init(),
        outputURI: String? = nil
    ) {
        self.adapterName = adapterName
        self.baseModelId = baseModelId
        self.hyperParams = hyperParams
        self.outputURI = outputURI
    }
}

extension LoRATrainRequest {
    enum CodingKeys: String, CodingKey {
        case adapterName = "adapter_name"
        case baseModelId = "base_model_id"
        case hyperParams = "hyper_params"
        case outputURI = "output_uri"
    }
}

/// 训练响应(对齐 LoRATrainResult, 含 status/error)
public struct LoRATrainResponse: Codable, Equatable, Sendable {
    public enum Status: String, Codable, Sendable {
        case ok
        case error
    }

    public let status: Status
    public let adapter: LoRAAdapter?
    public let code: Int?
    public let message: String?

    public init(status: Status, adapter: LoRAAdapter? = nil, code: Int? = nil, message: String? = nil) {
        self.status = status
        self.adapter = adapter
        self.code = code
        self.message = message
    }
}