// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// example_plugin.cpp — Sprint 28.9+ + Sprint 33+
//
// 产出 libexample_plugin.so(arm64-v8a + x86_64),作为 plugin 作者参考 + emulator test fixture
//
// 双向契约(per docs/Plugin-SPI-Protocol-Spec.md):
//   Muse → Plugin:6 个 C-ABI 符号(muse_plugin_entry / 5 个 Plugin_*)
//   Plugin → Muse:HostAPI host_* C 回调(Sprint 33+ 加 host_log stub)
//
// 注:Sprint 33+ example_plugin 暴露 host_log stub 仅用于 emulator round-trip 测试
// (验证 plugin 端能调 host_* 函数,JNA 反射式 dispatch)。真实生产 plugin 应:
//   - 不实现 host_*(由 Muse 端导出)
//   - 通过 host_handle(handle from Plugin_Init) 调用 host_log/host_secure_store/host_net 等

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

// ====== Sprint 33+ host_* stub impl(记录 plugin → Muse call)======
//
// 注:这些是 SPRINT 33+ 测桩实现。真实生产 plugin 不实现 host_*
// (由 Muse 端导出,plugin 通过 Plugin_Init 拿到的 host_handle 调用)。
// 这里实现 stub 让 link 成功 + 让测试可验证 plugin 端调用了哪些 callback。

static char g_host_log_buffer[4096] = {0};
static int g_host_log_count = 0;
static char g_host_secure_store_keys[10][256] = {{0}};
static int g_host_secure_store_count = 0;

// host_log stub:记录 message 到 g_host_log_buffer(Sprint 33+ 简化版,忽略 kv pairs)
extern "C" __attribute__((visibility("default")))
void host_log(int64_t host_handle, int level, const char* msg, int msg_len,
              int kv_count, const char** /*kv_keys*/, const int* /*kv_keys_lens*/,
              const char** /*kv_values*/, const int* /*kv_values_lens*/) {
    if (msg == nullptr || msg_len <= 0) return;
    int copy_len = msg_len < (int)sizeof(g_host_log_buffer) - 1
        ? msg_len : (int)sizeof(g_host_log_buffer) - 1;
    memcpy(g_host_log_buffer, msg, copy_len);
    g_host_log_buffer[copy_len] = '\0';
    g_host_log_count++;
    LOGI("host_log stub: handle=%ld level=%d msg='%s' (count=%d)",
         host_handle, level, g_host_log_buffer, g_host_log_count);
}

// host_secure_store stub:记录 key 到数组
extern "C" __attribute__((visibility("default")))
int host_secure_store(int64_t host_handle, const char* key, int key_len,
                      const uint8_t* value, int value_len) {
    if (key == nullptr || key_len <= 0) return 0;
    if (g_host_secure_store_count >= 10) return 0;
    int copy_len = key_len < 255 ? key_len : 255;
    memcpy(g_host_secure_store_keys[g_host_secure_store_count], key, copy_len);
    g_host_secure_store_keys[g_host_secure_store_count][copy_len] = '\0';
    g_host_secure_store_count++;
    LOGI("host_secure_store stub: handle=%ld key='%s' (count=%d)",
         host_handle, g_host_secure_store_keys[g_host_secure_store_count - 1],
         g_host_secure_store_count);
    return 1;
}

// ====== C-ABI 1: muse_plugin_entry ======
extern "C" __attribute__((visibility("default")))
void* muse_plugin_entry(void) {
    LOGI("muse_plugin_entry called — returning opaque handle");
    return &g_state;
}

// ====== C-ABI 2: Plugin_Manifest ======
extern "C" __attribute__((visibility("default")))
const char* Plugin_Manifest(void* handle) {
    LOGI("Plugin_Manifest called, handle=%p", handle);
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
extern "C" __attribute__((visibility("default")))
const char* Plugin_Capabilities(void* handle) {
    LOGI("Plugin_Capabilities called, handle=%p", handle);
    static const char* caps = "[\"infer\",\"decide\",\"kappa_compute\"]";
    return caps;
}

// ====== C-ABI 4: Plugin_Init ======
//
// Sprint 33+ 在 Init 时调 host_log 验证 plugin → Muse callback dispatch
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

    // Sprint 33+ 触发 host_log 验证 plugin → Muse callback
    if (host_api_handle != 0) {
        const char* msg = "example-plugin initialized successfully";
        int msg_len = (int)strlen(msg);
            host_log(
                reinterpret_cast<int64_t>(host_api_handle),  // host_handle(void* → int64_t 必须 reinterpret_cast)
                1,                                            // INFO level
                msg,
                msg_len,
                0,                                            // kv_count = 0(简化版忽略 kv pairs)
                nullptr, nullptr,
                nullptr, nullptr
            );
    }

    LOGI("Plugin_Init: state=%p initialized, host_handle=%lu",
        state, state->host_api_handle);
    return 0;  // success
}

// ====== C-ABI 5: Plugin_Shutdown ======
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
// Sprint 33+ 在 Capability_Invoke 时调 host_secure_store 验证 plugin → Muse callback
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
        // Sprint 33+:把 input_json 作为 secure store key 保存(演示 plugin → Muse 持久化)
        if (input_json != nullptr && state->host_api_handle != 0) {
            const char* key = "last_inference_input";
            int key_len = (int)strlen(key);
            int value_len = (int)strlen(input_json);
            host_secure_store(
                static_cast<int64_t>(state->host_api_handle),  // uint64_t → int64_t 整数转换用 static_cast
                key, key_len,
                reinterpret_cast<const uint8_t*>(input_json), value_len
            );
        }
        return "{\"id\":\"example-infer-1\",\"model\":\"echo\","
               "\"content\":\"example-plugin echo: hello from native .so\"}";
    }

    if (strcmp(cap_name, "decide") == 0) {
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
extern "C" __attribute__((visibility("default")))
jint JNI_OnLoad(JavaVM* vm, void* /*reserved*/) {
    LOGI("JNI_OnLoad called, JavaVM=%p", vm);
    return JNI_VERSION_1_6;
}