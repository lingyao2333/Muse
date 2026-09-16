// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// LoRAHyperParams.swift — LoRA 训练超参(镜像 Android LoRAHyperParams)
//
// 字段一一对应(类型映射):
//   Android Int      → Swift Int
//   Android Long     → Swift Int64
//   Android Float    → Swift Double
//   Android String   → Swift String
//   Android Boolean  → Swift Bool
//
// 设计要点:
//   - Codable:序列化为 snake_case JSON(与 C-ABI 一致)
//   - Equatable:便于 unit test 断言

import Foundation

public struct LoRAHyperParams: Codable, Equatable, Sendable {
    /// 低秩矩阵的秩(常用 4/8/16/32)
    public let rank: Int

    /// 缩放系数 alpha(rank 越大,alpha 同步放大)
    public let alpha: Double

    /// 学习率(常用 1e-4 ~ 5e-4)
    public let learningRate: Double

    /// 训练总步数
    public let steps: Int

    /// 批大小
    public let batchSize: Int

    /// 目标模块(可空;默认 ["q_proj","v_proj"])
    public let targetModules: [String]

    /// 数据集 URI(s)(SAF / iCloud / 本地 file://)
    public let trainDataURIs: [String]

    public init(
        rank: Int = 8,
        alpha: Double = 16.0,
        learningRate: Double = 0.0002,
        steps: Int = 100,
        batchSize: Int = 1,
        targetModules: [String] = ["q_proj", "v_proj"],
        trainDataURIs: [String] = []
    ) {
        self.rank = rank
        self.alpha = alpha
        self.learningRate = learningRate
        self.steps = steps
        self.batchSize = batchSize
        self.targetModules = targetModules
        self.trainDataURIs = trainDataURIs
    }
}

extension LoRAHyperParams {
    /// snake_case JSON 编码 key(对齐 C-ABI 字段名)
    enum CodingKeys: String, CodingKey {
        case rank
        case alpha
        case learningRate = "learning_rate"
        case steps
        case batchSize = "batch_size"
        case targetModules = "target_modules"
        case trainDataURIs = "train_data_uris"
    }
}