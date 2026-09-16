// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseLoRABridge.cpp — iOS LoRA cgo 桥接实现(默认 Mock,CoreML 在 #if 后门)
//
// 编译规则:
//   - iOS/macOS 默认编译此文件;Linux/Windows SPM 编译因 __has_include 失败跳过
//   - CoreML/MLUpdateTask 真实实装推迟到 Sprint 27.11+(需真机验证)
//
// 当前行为:
//   - 入参 JSON 解析(无依赖 stdlib cJSON → 自己写最小解析器)
//   - Mock 状态机返回(模拟训练耗时 + sha256)
//   - 不发起任何外部 IO,纯计算

#include "include/MuseCoreLoRA.h"

#include <atomic>
#include <chrono>
#include <cstring>
#include <random>
#include <string>
#include <thread>
#include <vector>

// =====================================================================
// 最小 JSON 字段提取工具(std=c++17,无第三方依赖)
// =====================================================================

namespace {

/// 在 JSON 字符串中按 key 查找 string 字段值(返回 std::string,找不到返回空)
std::string json_string_field(const std::string &json, const std::string &key) {
    std::string needle = "\"" + key + "\":";
    auto pos = json.find(needle);
    if (pos == std::string::npos) return {};
    pos += needle.size();
    while (pos < json.size() && (json[pos] == ' ' || json[pos] == '\t')) pos++;
    if (pos >= json.size() || json[pos] != '"') return {};
    pos++;
    std::string out;
    while (pos < json.size() && json[pos] != '"') {
        if (json[pos] == '\\' && pos + 1 < json.size()) {
            out.push_back(json[pos + 1]);
            pos += 2;
        } else {
            out.push_back(json[pos++]);
        }
    }
    return out;
}

/// 在 JSON 字符串中按 key 查找 number 字段值(找不到返回 0.0)
double json_number_field(const std::string &json, const std::string &key, double def = 0.0) {
    std::string needle = "\"" + key + "\":";
    auto pos = json.find(needle);
    if (pos == std::string::npos) return def;
    pos += needle.size();
    while (pos < json.size() && (json[pos] == ' ' || json[pos] == '\t')) pos++;
    std::string num;
    while (pos < json.size() &&
           (std::isdigit(static_cast<unsigned char>(json[pos])) ||
            json[pos] == '.' || json[pos] == '-' || json[pos] == 'e' || json[pos] == '+')) {
        num.push_back(json[pos++]);
    }
    if (num.empty()) return def;
    try { return std::stod(num); } catch (...) { return def; }
}

/// 全局 mock 状态:每次 train 后递增 adapter_id
std::atomic<uint64_t> g_mock_adapter_seq{1};

/// 模拟训练耗时(steps 数 × 1ms,但最少 10ms)
void mock_train_sleep(int steps) {
    int ms = std::max(10, steps / 100);
    std::this_thread::sleep_for(std::chrono::milliseconds(ms));
}

/// Mock sha256:32 字节 hex(基于 input 字符串 + counter)
std::string mock_sha256(const std::string &input, uint64_t seq) {
    std::seed_seq seed{seq, static_cast<uint64_t>(std::hash<std::string>{}(input))};
    std::mt19937_64 gen(seed);
    std::string hex;
    static const char *kHex = "0123456789abcdef";
    for (int i = 0; i < 32; i++) {
        uint8_t b = static_cast<uint8_t>(gen() & 0xFF);
        hex.push_back(kHex[(b >> 4) & 0xF]);
        hex.push_back(kHex[b & 0xF]);
    }
    return hex;
}

/// 写入错误响应到 out_result
void write_error(char *out, int cap, int code, const std::string &msg) {
    std::string body = std::string("{\"status\":\"error\",\"code\":") +
                       std::to_string(code) +
                       ",\"message\":\"" + msg + "\"}";
    if (out && cap > 0) {
        std::strncpy(out, body.c_str(), static_cast<size_t>(cap) - 1);
        out[cap - 1] = '\0';
    }
}

/// 写入成功响应到 out_result
void write_ok(char *out, int cap, const std::string &body) {
    if (out && cap > 0) {
        std::strncpy(out, body.c_str(), static_cast<size_t>(cap) - 1);
        out[cap - 1] = '\0';
    }
}

}  // namespace

// =====================================================================
// C ABI 实现
// =====================================================================

int muse_lora_train(const char *req_json, char *out_result, int out_cap) {
    if (!req_json || !out_result || out_cap <= 0) {
        write_error(out_result, out_cap, MUSECORE_ERR_INVALID_INPUT, "null argument");
        return MUSECORE_ERR_INVALID_INPUT;
    }

    std::string json(req_json);
    std::string adapter_name = json_string_field(json, "adapter_name");
    std::string base_model = json_string_field(json, "base_model_id");
    if (adapter_name.empty() || base_model.empty()) {
        write_error(out_result, out_cap, MUSECORE_ERR_INVALID_INPUT,
                    "missing adapter_name or base_model_id");
        return MUSECORE_ERR_INVALID_INPUT;
    }

    int rank = static_cast<int>(json_number_field(json, "rank", 8.0));
    int steps = static_cast<int>(json_number_field(json, "steps", 100.0));
    double lr = json_number_field(json, "learning_rate", 0.0002);

    // 真实路径(占位):iOS CoreML MLUpdateTask
    //   MLUpdateContext / MLModelConfiguration / MLArrayBatchProvider
    //   留待 Sprint 27.11+ 实装(需要 macOS + 真机调试)
    //
    // 当前默认走 Mock
    mock_train_sleep(steps);

    uint64_t seq = g_mock_adapter_seq.fetch_add(1);
    std::string adapter_id = std::string("lora_") + std::to_string(seq);
    std::string sha = mock_sha256(adapter_name + base_model, seq);
    // 模拟最终 loss(单调递减)
    double final_loss = std::max(0.05, 1.5 / (1.0 + steps / 50.0));
    double val_loss = final_loss + 0.05;

    std::string body = std::string("{") +
        "\"status\":\"ok\"," +
        "\"adapter_id\":\"" + adapter_id + "\"," +
        "\"sha256\":\"" + sha + "\"," +
        "\"size_bytes\":4096," +
        "\"rank\":" + std::to_string(rank) + "," +
        "\"learning_rate\":" + std::to_string(lr) + "," +
        "\"train_loss\":" + std::to_string(final_loss) + "," +
        "\"validation_loss\":" + std::to_string(val_loss) + "," +
        "\"steps_completed\":" + std::to_string(steps) +
        "}";
    write_ok(out_result, out_cap, body);
    return MUSECORE_OK;
}

int muse_lora_apply(const char *req_json, char *out_result, int out_cap) {
    if (!req_json || !out_result || out_cap <= 0) {
        write_error(out_result, out_cap, MUSECORE_ERR_INVALID_INPUT, "null argument");
        return MUSECORE_ERR_INVALID_INPUT;
    }
    std::string json(req_json);
    std::string adapter_id = json_string_field(json, "adapter_id");
    if (adapter_id.empty()) {
        write_error(out_result, out_cap, MUSECORE_ERR_INVALID_INPUT, "missing adapter_id");
        return MUSECORE_ERR_INVALID_INPUT;
    }
    // Mock:apply 一定成功(把 adapter 标记为 active)
    std::string body = std::string("{\"status\":\"ok\",\"adapter_id\":\"") +
                       adapter_id + "\",\"applied\":true}";
    write_ok(out_result, out_cap, body);
    return MUSECORE_OK;
}

int muse_lora_list(char *out_result, int out_cap) {
    if (!out_result || out_cap <= 0) {
        return MUSECORE_ERR_INVALID_INPUT;
    }
    // Mock:返回当前 mock sequence 已生成的 adapters(只列最后 10 个)
    uint64_t seq = g_mock_adapter_seq.load();
    std::string body = "{\"status\":\"ok\",\"adapters\":[";
    int shown = 0;
    for (uint64_t i = std::max<uint64_t>(1, seq - 10); i < seq; i++) {
        if (shown++ > 0) body += ",";
        body += "{\"adapter_id\":\"lora_" + std::to_string(i) + "\"," +
                "\"sha256\":\"" + mock_sha256("adapter_" + std::to_string(i), i) + "\"," +
                "\"size_bytes\":4096}";
    }
    body += "]}";
    write_ok(out_result, out_cap, body);
    return MUSECORE_OK;
}

int muse_lora_version(char *out_result, int out_cap) {
    if (!out_result || out_cap <= 0) return MUSECORE_ERR_INVALID_INPUT;
    std::string body = std::string("{\"status\":\"ok\",\"version\":\"") +
                       MUSECORE_LORA_VERSION + "\",\"mock\":true}";
    write_ok(out_result, out_cap, body);
    return MUSECORE_OK;
}