// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// example_plugin.cpp — Sprint 28.9+ example plugin
//
// 产出 libexample-plugin.so(arm64-v8a + x86_64)
// 导出 6 个 C-ABI 符号(per docs/Plugin-SPI-Protocol-Spec.md §2):
//   - muse_plugin_entry()
//   - Plugin_Manifest(handle) → JSON
//   - Plugin_Capabilities(handle) → JSON array
//   - Plugin_Init(handle, host_api_handle) → 0
//   - Plugin_Shutdown(handle) → 0
//   - Capability_Invoke(handle, cap_name, input_json) → output JSON
//
// 设计:stub 实现,所有 capability 返回 canned response
// 用途:
//   1. emulator instrumented test 验证 dlopen + 符号解析 + Capability_Invoke round-trip
//   2. 作为 plugin 作者参考实现(对照 Plugin SPI Protocol Spec §5.1 C 示例)
//
// 注:本 plugin 不依赖鸿元 SDK — 它是独立 mock-like 实现,验证 Muse 端契约。

#include <jni.h>
#include <android/log.h>
#include <cstdint>
#include <cstring>
#include <cstdlib>

#define LOG_TAG "ExamplePlugin"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

// ====== Plugin State(单实例)======

// Plugin 内部状态(handle 实际指向这个)
struct ExamplePluginState {
    int initialized;
    int call_count;
    uint64_t host_api_handle;
};

static ExamplePluginState g_state = {0, 0, 0};

// ====== C-ABI 1: muse_plugin_entry ======
//
// 返回 opaque plugin handle (Sprint 28.2 解析)
// Muse 端调: Function.invoke(entryFunc) → Long

extern "C" __attribute__((visibility("default")))
void* muse_plugin_entry(void) {
    LOGI("muse_plugin_entry called — returning opaque handle");
    return &g_state;
}

// ====== C-ABI 2: Plugin_Manifest ======
//
// 返回 manifest JSON(Muse 反序列化进 PluginManifest)
// 字段对齐 sdkshared.PluginManifest + Muse PluginManifest.kt

extern "C" __attribute__((visibility("default")))
const char* Plugin_Manifest(void* handle) {
    LOGI("Plugin_Manifest called, handle=%p", handle);
    // 返回静态字符串(JNA/Pointer 自动 copy,plugin 不需要 free)
    static const char* manifest =
        "{"
        "\"name\":\"example-plugin\","
        "\"version\":\"1.0.0\","
        "\"min_host_version\":\"1.0.0\","
        "\"git_commit\":\"abcdef1234567890\","
        "\"build_time\":\"2026-09-20T15:00:00Z\","
        "\"artifact\":{"
            "\"filename\":\"libexample-plugin.so\","
            "\"sha256\":\"0000000000000000000000000000000000000000000000000000000000000000\","
            "\"ed25519_sig\":\"0000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000\","
            "\"ed25519_pubkey\":\"0000000000000000000000000000000000000000000000000000000000000000\","
            "\"size_bytes\":4096,"
            "\"platform\":\"android-arm64\""
        "},"
        "\"capabilities\":[\"infer\",\"decide\",\"kappa_compute\"]"
        "}";
    return manifest;
}

// ====== C-ABI 3: Plugin_Capabilities ======
//
// 返回 capabilities JSON array

extern "C" __attribute__((visibility("default")))
const char* Plugin_Capabilities(void* handle) {
    LOGI("Plugin_Capabilities called, handle=%p", handle);
    static const char* caps = "[\"infer\",\"decide\",\"kappa_compute\"]";
    return caps;
}

// ====== C-ABI 4: Plugin_Init ======
//
// 初始化 plugin + 缓存 host_handle(plugin 后续 callback 用)
// 返回 0 = 成功,非 0 = 失败

extern "C" __attribute__((visibility("default")))
int Plugin_Init(void* handle, void* host_api_handle) {
    LOGI("Plugin_Init called, handle=%p, host_api_handle=%p", handle, host_api_handle);

    ExamplePluginState* state = static_cast<ExamplePluginState*>(handle);
    if (state == nullptr) {
        LOGW("Plugin_Init: null handle");
        return 1;  // error
    }

    state->initialized = 1;
    state->call_count = 0;
    state->host_api_handle = reinterpret_cast<uint64_t>(host_api_handle);

    LOGI("Plugin_Init: state=%p initialized, host_handle=%lu",
        state, state->host_api_handle);
    return 0;  // success
}

// ====== C-ABI 5: Plugin_Shutdown ======
//
// 关闭 plugin + 清理状态
// 返回 0 = 成功

extern "C" __attribute__((visibility("default")))
int Plugin_Shutdown(void* handle) {
    LOGI("Plugin_Shutdown called, handle=%p", handle);

    ExamplePluginState* state = static_cast<ExamplePluginState*>(handle);
    if (state == nullptr) {
        return 1;  // error
    }

    state->initialized = 0;
    return 0;  // success
}

// ====== C-ABI 6: Capability_Invoke ======
//
// 统一 dispatch(Muse 调用 plugin 的能力入口)
// @param handle plugin handle
// @param cap_name capability 名(必须 ∈ Plugin_Manifest.capabilities)
// @param input_json JSON(Muse 序列化,plugin 反序列化)
// @return output JSON(plugin 序列化,Muse 反序列化);NULL = 失败

// 简化版:strstr 查找 cap_name,返回对应 canned response
extern "C" __attribute__((visibility("default")))
const char* Capability_Invoke(void* handle, const char* cap_name, const char* input_json) {
    LOGI("Capability_Invoke: handle=%p, cap=%s, input.len=%zu",
        handle, cap_name ? cap_name : "(null)",
        input_json ? strlen(input_json) : 0);

    if (handle == nullptr || cap_name == nullptr) {
        return nullptr;
    }

    ExamplePluginState* state = static_cast<ExamplePluginState*>(handle);
    state->call_count++;

    if (strcmp(cap_name, "infer") == 0) {
        // 返回 canned inference 响应(Muse 反序列化为 InferenceResponse)
        return "{\"id\":\"example-infer-1\",\"model\":\"echo\","
               "\"content\":\"example-plugin echo: hello from native .so\"}";
    }

    if (strcmp(cap_name, "decide") == 0) {
        // Canned decision(Muse 反序列化为 DecisionResponse)
        return "{\"shouldDelegate\":false,\"strategy\":\"LOCAL_FIRST\","
               "\"confidence\":0.95,\"reason\":\"example-plugin stub\"}";
    }

    if (strcmp(cap_name, "kappa_compute") == 0) {
        return "{\"sessionId\":\"sess-example\",\"overall\":0.85,"
               "\"perAxis\":{\"accuracy\":0.9,\"latency\":0.8}}";
    }

    LOGW("Capability_Invoke: unknown cap_name '%s'", cap_name);
    return nullptr;  // 不支持的 capability
}

// ====== JNI 入口(Android dlopen 验证)======
//
// 一些 plugin loader(尤其 iOS)在 dlopen 时调 JNI_OnLoad 做初始化
// 这里 stub 实现,只 log,让 dlopen 路径验证通过

extern "C" __attribute__((visibility("default")))
jint JNI_OnLoad(JavaVM* vm, void* /*reserved*/) {
    LOGI("JNI_OnLoad called, JavaVM=%p", vm);
    return JNI_VERSION_1_6;
}