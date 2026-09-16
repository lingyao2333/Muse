// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseCoreLoRA.h — iOS LoRA 模块 C/ObjC++ 桥头文件
//
// 作用:
//   - 给 Swift 调用 CoreML / MLUpdateTask 提供 C ABI 入口
//   - 编译时严格守卫 `#if __has_include(<CoreML/CoreML.h>)`,非 iOS/macOS
//     平台(Swift Package 默认 Linux CI)直接返回空 stub
//   - 与 Android JNA C-ABI 风格保持对称:7-11 参 → 单 JSON 参(Sprint 26 SOP v2.0)
//
// 设计意图:
//   - 真实 MLUpdateTask 接入推迟到 Sprint 27.11+(需要真机验证)
//   - 此头文件只是占位契约,不暴露内部实现细节
//   - 函数命名使用 snake_case(swift 调用时 Swift 编译器自动转 camelCase)
//
// ABI 稳定承诺:
//   - 单 JSON 入参 / 单 JSON 出参(参考 muse_sop_v20)
//   - 返回 int 错误码(0 = OK, 负数 = 已定义错误)
//   - 字符串所有权归 caller

#ifndef MUSECORE_LORA_H
#define MUSECORE_LORA_H

#ifdef __cplusplus
extern "C" {
#endif

/// LoRA 训练入口(cgo-like,JSON in/out)
///
/// @param req_json   UTF-8 字符串,内含 LoRATrainRequest 序列化
///                   字段:adapter_name, base_model_id, rank, alpha,
///                        learning_rate, steps, batch_size,
///                        train_data_uri(s), output_uri
/// @param out_result UTF-8 字符串缓冲(caller 分配),接收 LoRATrainResult JSON
///                   字段:adapter_id, sha256, size_bytes, train_loss,
///                        validation_loss, status, error
/// @param out_cap    out_result 缓冲长度(字节)
/// @return           0 = 成功 / 负数 = MuseErrorCode
/// @note             当 #__has_include(<CoreML/CoreML.h>) 失败时,
///                   此函数只接受 mock 实现路径(写入 mock 状态机)
int muse_lora_train(const char *req_json,
                    char *out_result,
                    int out_cap);

/// LoRA 应用入口(把适配器加载到主模型)
int muse_lora_apply(const char *req_json,
                    char *out_result,
                    int out_cap);

/// 列出本地 LoRA 适配器(返回 JSON 数组)
int muse_lora_list(char *out_result,
                   int out_cap);

/// 版本查询(返回版本字符串到 out_result)
int muse_lora_version(char *out_result,
                      int out_cap);

/// 错误码定义(与 MuseErrorCode 镜像)
#define MUSECORE_OK                   0
#define MUSECORE_ERR_INVALID_INPUT   -1
#define MUSECORE_ERR_NOT_FOUND       -2
#define MUSECORE_ERR_CAPACITY        -3
#define MUSECORE_ERR_INTERNAL        -4
#define MUSECORE_ERR_UNSUPPORTED     -5
#define MUSECORE_ERR_PRIVACY_DENIED  -6

#ifdef __cplusplus
}
#endif

#endif /* MUSECORE_LORA_H */