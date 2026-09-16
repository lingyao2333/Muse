// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// CLoRABridge.swift — iOS Swift 调用 C ABI 的薄包装
//
// 用 @_silgen_name 绑定到 MuseLoRABridge.cpp 中的导出符号
// (因为我们的头文件是 extern "C",Swift 直接用 C 调用约定)
//
// 缓冲:
//   - 训练响应通常 < 1 KB,但为安全起见用 8 KB 缓冲
//   - list 返回可能含多条;若超长返回 MUSECORE_ERR_CAPACITY(-3),
//     调用方应分页
//
// 设计要点:
//   - 不在 Swift 端复制 C-ABI 函数声明多次(避免 @_silgen_name 冲突)
//   - 用 String.withCString + UnsafeMutablePointer<CChar> 调一次
//   - 把结果字符串返回给上层 JSONDecoder 解析

import Foundation

public enum CLoRABridge {

    /// 响应缓冲大小(8 KB 足够 Mock;真实 MLUpdateTask result 需要更大,
    /// 等 Sprint 27.11+ 实装后调到 64 KB)
    public static let bufferSize: Int = 8 * 1024

    /// C ABI 错误码
    public enum CError: Int32, Equatable {
        case ok = 0
        case invalidInput = -1
        case notFound = -2
        case capacity = -3
        case internalError = -4
        case unsupported = -5
        case privacyDenied = -6

        public init(raw: Int32) {
            self = CError(rawValue: raw) ?? .internalError
        }
    }

    // MARK: - Swift 调用入口

    /// 训练 LoRA(Mock 实现路径)
    public static func train(request: LoRATrainRequest) -> (CError, LoRATrainResponse?) {
        let encoder = JSONEncoder()
        encoder.outputFormatting = []
        let reqData: Data
        do {
            reqData = try encoder.encode(request)
        } catch {
            return (.invalidInput, nil)
        }
        guard let reqStr = String(data: reqData, encoding: .utf8) else {
            return (.invalidInput, nil)
        }
        let (code, raw) = invokeTrain(reqStr)
        if code != .ok {
            return (code, nil)
        }
        guard let data = raw.data(using: .utf8),
              let resp = try? JSONDecoder().decode(LoRATrainResponse.self, from: data) else {
            return (.internalError, nil)
        }
        return (.ok, resp)
    }

    /// 应用 LoRA
    public static func apply(adapterId: String, baseModelId: String) -> CError {
        let body = "{\"adapter_id\":\"\(escape(adapterId))\",\"base_model_id\":\"\(escape(baseModelId))\"}"
        return invokeApply(body)
    }

    /// 列表
    public static func list() -> (CError, [LoRAAdapter]) {
        let (code, raw) = invokeList()
        guard code == .ok else { return (code, []) }
        struct ListResp: Decodable {
            let adapters: [LoRAAdapter]
        }
        guard let data = raw.data(using: .utf8),
              let resp = try? JSONDecoder().decode(ListResp.self, from: data) else {
            return (.internalError, [])
        }
        return (.ok, resp.adapters)
    }

    /// 版本
    public static func version() -> String {
        let (_, raw) = invokeVersion()
        return raw
    }

    // MARK: - C ABI 绑定(每个 C 函数只绑定一次)

    /// 字符串 → C 字符串 → C 函数 → 返回 (code, body)
    private static func invokeTrain(_ s: String) -> (CError, String) {
        return s.withCString { ptr -> (CError, String) in
            var buffer = [CChar](repeating: 0, count: bufferSize)
            let code = muse_lora_train(ptr, &buffer, Int32(bufferSize))
            return (CError(raw: code), String(cString: buffer))
        }
    }

    private static func invokeApply(_ s: String) -> CError {
        return s.withCString { ptr -> CError in
            var buffer = [CChar](repeating: 0, count: bufferSize)
            let code = muse_lora_apply(ptr, &buffer, Int32(bufferSize))
            return CError(raw: code)
        }
    }

    private static func invokeList() -> (CError, String) {
        var buffer = [CChar](repeating: 0, count: bufferSize)
        let code = muse_lora_list(&buffer, Int32(bufferSize))
        return (CError(raw: code), String(cString: buffer))
    }

    private static func invokeVersion() -> (CError, String) {
        var buffer = [CChar](repeating: 0, count: 256)
        let code = muse_lora_version(&buffer, Int32(buffer.count))
        return (CError(raw: code), String(cString: buffer))
    }

    // MARK: - C ABI 符号绑定(每个名字只出现一次)

    @_silgen_name("muse_lora_train")
    private static func muse_lora_train(
        _ req: UnsafePointer<CChar>,
        _ out: UnsafeMutablePointer<CChar>,
        _ cap: Int32
    ) -> Int32

    @_silgen_name("muse_lora_apply")
    private static func muse_lora_apply(
        _ req: UnsafePointer<CChar>,
        _ out: UnsafeMutablePointer<CChar>,
        _ cap: Int32
    ) -> Int32

    @_silgen_name("muse_lora_list")
    private static func muse_lora_list(
        _ out: UnsafeMutablePointer<CChar>,
        _ cap: Int32
    ) -> Int32

    @_silgen_name("muse_lora_version")
    private static func muse_lora_version(
        _ out: UnsafeMutablePointer<CChar>,
        _ cap: Int32
    ) -> Int32

    // MARK: - JSON 转义(用户输入可能含引号)

    private static func escape(_ s: String) -> String {
        s.replacingOccurrences(of: "\\", with: "\\\\")
         .replacingOccurrences(of: "\"", with: "\\\"")
    }
}