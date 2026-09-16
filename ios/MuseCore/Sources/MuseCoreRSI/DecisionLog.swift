// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// DecisionLog.swift — iOS 端本地决策日志(Sprint 27.14 骨架)
//
// 镜像 Android :core:plugin:rsi/DecisionLog.kt
// 主要功能:
//   - append-only JSON Lines 文件(每行一条记录)
//   - record(type, context, outcome, kappa?, notes?)
//   - recent(n):读最后 N 条
//   - filterByOutcome(Set<String>):按 outcome 过滤
//
// 落盘位置(参考 Android 端):
//   - iOS: ~/Library/Application Support/Muse/rsi/decisions.jsonl
//   - 通过 FileManager.default.urls(for: .applicationSupportDirectory)
//
// 安全约束:
//   - **仅本地**,绝不上云
//   - 上层 CloudSyncController 应明确禁止这种 DataType

import Foundation

/// 决策类型(对齐 Android DecisionType)
public enum DecisionType: String, Codable, Sendable {
    case promoter
    case operator
    case trainer
    case user
    case system
}

/// 单条决策记录
public struct DecisionEntry: Codable, Equatable, Sendable {
    public let timestamp: Date
    public let type: DecisionType
    public let context: String
    public let outcome: String
    public let kappa: Double?
    public let notes: String?

    public init(
        type: DecisionType,
        context: String,
        outcome: String,
        kappa: Double? = nil,
        notes: String? = nil,
        timestamp: Date = Date()
    ) {
        self.timestamp = timestamp
        self.type = type
        self.context = context
        self.outcome = outcome
        self.kappa = kappa
        self.notes = notes
    }
}

public actor DecisionLog {

    private let fileURL: URL
    private var cache: [DecisionEntry] = []
    private let maxCacheSize: Int = 500

    /// - Parameter customURL: 测试或 app sandbox 注入自定义路径
    public init(customURL: URL? = nil) {
        if let url = customURL {
            self.fileURL = url
        } else {
            let base = FileManager.default.urls(
                for: .applicationSupportDirectory, in: .userDomainMask
            ).first ?? FileManager.default.temporaryDirectory
            let dir = base.appendingPathComponent("Muse/rsi", isDirectory: true)
            try? FileManager.default.createDirectory(
                at: dir, withIntermediateDirectories: true
            )
            self.fileURL = dir.appendingPathComponent("decisions.jsonl")
        }
    }

    public func record(
        type: DecisionType,
        context: String,
        outcome: String,
        kappa: Double? = nil,
        notes: String? = nil
    ) {
        let entry = DecisionEntry(
            type: type,
            context: context,
            outcome: outcome,
            kappa: kappa,
            notes: notes
        )
        cache.append(entry)
        if cache.count > maxCacheSize {
            cache.removeFirst(cache.count - maxCacheSize)
        }
        appendToFile(entry)
    }

    public func recent(_ n: Int) -> [DecisionEntry] {
        guard n > 0 else { return [] }
        return Array(cache.suffix(n))
    }

    public func filterByOutcome(_ allowed: Set<String>) -> [DecisionEntry] {
        cache.filter { allowed.contains($0.outcome) }
    }

    public func size() -> Int { cache.count }

    /// 重置(测试用)
    public func reset() {
        cache.removeAll()
        try? FileManager.default.removeItem(at: fileURL)
    }

    // MARK: - 内部文件 IO

    private func appendToFile(_ entry: DecisionEntry) {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .secondsSince1970
        encoder.outputFormatting = []
        guard let data = try? encoder.encode(entry),
              var line = String(data: data, encoding: .utf8) else { return }
        line.append("\n")
        guard let bytes = line.data(using: .utf8) else { return }
        if !FileManager.default.fileExists(atPath: fileURL.path) {
            FileManager.default.createFile(atPath: fileURL.path, contents: nil)
        }
        if let handle = try? FileHandle(forWritingTo: fileURL) {
            defer { try? handle.close() }
            try? handle.seekToEnd()
            try? handle.write(contentsOf: bytes)
        }
    }
}