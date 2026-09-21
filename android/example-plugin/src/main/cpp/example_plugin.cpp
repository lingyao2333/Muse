// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// example_plugin.cpp — Sprint 28.9+ + Sprint 33+ + Sprint 34+ + Sprint 36+
//
// 产出 libexample_plugin.so(arm64-v8a + x86_64),作为 plugin 作者参考 + emulator test fixture
//
// 双向契约(per docs/Plugin-SPI-Protocol-Spec.md):
//   Muse → Plugin:6 个 C-ABI 符号(muse_plugin_entry / 5 个 Plugin_*)
//   Plugin → Muse:HostAPI host_* C 回调
//     - Sprint 33+ 加 host_log + host_secure_store stub
//     - Sprint 34+ 加 host_schedule stub(异步任务派发 + callback)
//     - Sprint 36+ 加 host_now + host_uuid + host_metrics stub(时间戳/UUID/度量)
//
// 注:example_plugin 暴露 host_* stub 仅用于 emulator round-trip 测试
// (验证 plugin 端能调 host_* 函数,JNA 反射式 dispatch)。真实生产 plugin 应:
//   - 不实现 host_*(由 Muse 端导出)
//   - 通过 host_handle(handle from Plugin_Init) 调用 host_log/host_secure_store/host_schedule/host_now/host_uuid/host_metrics 等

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

// ====== Sprint 33+ + 34+ host_* stub impl(记录 plugin → Muse call)======
//
// 注:这些是 SPRINT 33+ / 34+ 测桩实现。真实生产 plugin 不实现 host_*
// (由 Muse 端导出,plugin 通过 Plugin_Init 拿到的 host_handle 调用)。
// 这里实现 stub 让 link 成功 + 让测试可验证 plugin 端调用了哪些 callback。

static char g_host_log_buffer[4096] = {0};
static int g_host_log_count = 0;
static char g_host_secure_store_keys[10][256] = {{0}};
static int g_host_secure_store_count = 0;

// ====== Sprint 34+ host_schedule callback typedef ======
typedef void (*host_schedule_callback_t)(
    void* user_data,
    const char* result_json, int result_json_len
);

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

// ====== Sprint 34+ host_schedule stub ======
//
// 注:这个 stub 主要用于"Kotlin 直接调 host_schedule 路径"的测试
// (Native.register 让 Kotlin 调用 dispatch 到 C stub,stub 同步 invoke callback)。
//
// Plugin → Muse 路径(Plugin 调 host_schedule)会被 Native.register 拦截
// 改 dispatch 到 Kotlin TrackingHostAPIImpl 的 host_schedule override(它记录
// + 同步 invoke callback)。所以这个 C stub 在 plugin→Muse 路径上是 dead code,
// 但保留以便"Kotlin 直调"路径可测 + 让符号 link 成功。
static int64_t g_next_schedule_id = 1;  // 自增 schedule_id(从 1 开始)
static int g_host_schedule_call_count = 0;  // Sprint 34+:host_schedule 被调次数
static int g_last_host_schedule_delay_ms = 0;  // Sprint 34+:最近一次 delay_ms
static int g_last_host_schedule_callback_invoke_count = 0;  // Sprint 34+:最近 invoke 次数

extern "C" __attribute__((visibility("default")))
int64_t host_schedule(int64_t host_handle, int delay_ms,
                      const char* task_json, int task_json_len,
                      void* user_data,
                      host_schedule_callback_t callback) {
    g_host_schedule_call_count++;
    g_last_host_schedule_delay_ms = delay_ms;
    LOGI("host_schedule stub (C direct path): handle=%ld delay_ms=%d task_len=%d callback=%p count=%d",
         host_handle, delay_ms, task_json_len, (void*)callback,
         g_host_schedule_call_count);

    // 同步 invoke callback(如果非 null)— 模拟 Muse worker thread 完成 task
    if (callback != nullptr) {
        g_last_host_schedule_callback_invoke_count++;
        const char* result = "{\"status\":\"completed\",\"schedule_id\":0}";
        callback(user_data, result, (int)strlen(result));
    }

    int64_t sid = g_next_schedule_id++;
    LOGI("host_schedule stub returning schedule_id=%ld", sid);
    return sid;
}

// ====== Sprint 36+ host_now / host_uuid / host_metrics C stubs ======
//
// 仿 Sprint 34+ host_schedule 模式:
//   - Plugin 内部 Capability_Invoke 触发 host_*(handle) → 调 Muse 端
//   - C stub 记录被调次数 + last args(便于测试验证)
//   - Test-only C-ABI getter 暴露计数给 Kotlin emulator test
//
// 注:同 host_log / host_secure_store / host_schedule 一样,这是
// emulator round-trip 验证桩。真实生产 plugin 不实现 host_*
// (由 Muse 端导出,plugin 通过 host_handle 调用)。

static int g_host_now_call_count = 0;
static int g_host_uuid_call_count = 0;
static int g_host_metrics_call_count = 0;

extern "C" __attribute__((visibility("default")))
int64_t host_now(int64_t host_handle) {
    g_host_now_call_count++;
    LOGI("host_now stub: handle=%ld count=%d", host_handle, g_host_now_call_count);
    // 模拟 Muse 端 System.nanoTime() — 返回固定 sentinel(测试只验证被调,不验证数值)
    return static_cast<int64_t>(0x1234567890ABCDEFLL);
}

extern "C" __attribute__((visibility("default")))
int host_uuid(int64_t host_handle, char* buf_out, int buf_len) {
    g_host_uuid_call_count++;
    LOGI("host_uuid stub: handle=%ld count=%d buf_len=%d", host_handle, g_host_uuid_call_count, buf_len);
    // 模拟 Muse 端 UUID.randomUUID().toString()
    static const char* fake_uuid = "12345678-1234-1234-1234-1234567890ab";
    int len = static_cast<int>(strlen(fake_uuid));
    if (buf_out != nullptr && len <= buf_len) {
        memcpy(buf_out, fake_uuid, len);
        return len;
    }
    return len;  // 不够大时只返回长度
}

extern "C" __attribute__((visibility("default")))
void host_metrics(
    int64_t host_handle,
    const char* name, int name_len,
    double value,
    int kv_count,
    const char** /*kv_keys*/, const int* /*kv_keys_lens*/,
    const char** /*kv_values*/, const int* /*kv_values_lens*/) {
    g_host_metrics_call_count++;
    char name_buf[128] = {0};
    if (name != nullptr && name_len > 0 && name_len < (int)sizeof(name_buf)) {
        memcpy(name_buf, name, name_len);
        name_buf[name_len] = '\0';
    }
    LOGI("host_metrics stub: handle=%ld name='%s' value=%f kv_count=%d count=%d",
         host_handle, name_buf, value, kv_count, g_host_metrics_call_count);
}

// ====== Sprint 34+ Test-only C-ABI getters ======
//
// 原因:JNA Native.register 拦截 C→Kotlin dispatch 的机制基于 PLT/GOT 拦截。
// 但 Plugin→host_* 的调用是 intra-library call(都在 example_plugin.so 内),
// 不走 PLT,JNA 没法拦截 — C stub 总是被直接调用。
//
// 为让 Kotlin 测试能验证"plugin→Muse dispatch 真的发生了",我们暴露 C 端计数:
//   - get_host_log_count() → g_host_log_count
//   - get_host_secure_store_count() → g_host_secure_store_count
//   - get_host_schedule_count() → g_host_schedule_call_count
//   - get_next_schedule_id() → g_next_schedule_id(下一个要分配的 schedule_id)
//   - get_last_host_schedule_delay_ms() → 最近一次 host_schedule 的 delay_ms
//   - get_host_now_count() → g_host_now_call_count
//   - get_host_uuid_count() → g_host_uuid_call_count
//   - get_host_metrics_count() → g_host_metrics_call_count
//
// 注:这些 getter 仅用于 emulator instrumented test。生产 plugin 不需要它们。

extern "C" __attribute__((visibility("default")))
int get_host_log_count(void) { return g_host_log_count; }

extern "C" __attribute__((visibility("default")))
int get_host_secure_store_count(void) { return g_host_secure_store_count; }

extern "C" __attribute__((visibility("default")))
int get_host_schedule_count(void) { return g_host_schedule_call_count; }

extern "C" __attribute__((visibility("default")))
int64_t get_next_schedule_id(void) { return g_next_schedule_id; }

extern "C" __attribute__((visibility("default")))
int get_last_host_schedule_delay_ms(void) { return g_last_host_schedule_delay_ms; }

extern "C" __attribute__((visibility("default")))
int get_last_host_schedule_callback_invoke_count(void) { return g_last_host_schedule_callback_invoke_count; }

extern "C" __attribute__((visibility("default")))
int get_host_now_count(void) { return g_host_now_call_count; }

extern "C" __attribute__((visibility("default")))
int get_host_uuid_count(void) { return g_host_uuid_call_count; }

extern "C" __attribute__((visibility("default")))
int get_host_metrics_count(void) { return g_host_metrics_call_count; }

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

    // Sprint 36+:host_now / host_uuid / host_metrics 触发验证
    // (Plugin → Muse 异步 reverse round-trip — 仿 Sprint 34+ host_schedule 模式)
    if (strcmp(cap_name, "now_demo") == 0) {
        if (state->host_api_handle != 0) {
            int64_t now_ns = host_now(
                static_cast<int64_t>(state->host_api_handle)
            );
            char buf[64];
            snprintf(buf, sizeof(buf),
                "{\"nowNs\":%lld}", (long long)now_ns);
            static char result_buf[64];
            strncpy(result_buf, buf, sizeof(result_buf) - 1);
            result_buf[sizeof(result_buf) - 1] = '\0';
            return result_buf;
        }
        return "{\"nowNs\":-1}";
    }

    if (strcmp(cap_name, "uuid_demo") == 0) {
        if (state->host_api_handle != 0) {
            char uuid_buf[64] = {0};
            int written = host_uuid(
                static_cast<int64_t>(state->host_api_handle),
                uuid_buf, sizeof(uuid_buf) - 1
            );
            char buf[128];
            snprintf(buf, sizeof(buf),
                "{\"uuid\":\"%s\",\"len\":%d}", uuid_buf, written);
            static char result_buf[128];
            strncpy(result_buf, buf, sizeof(result_buf) - 1);
            result_buf[sizeof(result_buf) - 1] = '\0';
            return result_buf;
        }
        return "{\"uuid\":\"\",\"len\":-1}";
    }

    if (strcmp(cap_name, "metrics_demo") == 0) {
        if (state->host_api_handle != 0) {
            const char* name = "inference_latency_ms";
            int name_len = (int)strlen(name);
            host_metrics(
                static_cast<int64_t>(state->host_api_handle),
                name, name_len,
                123.45,
                0,                  // kv_count = 0(简化)
                nullptr, nullptr,
                nullptr, nullptr
            );
            return "{\"status\":\"recorded\"}";
        }
        return "{\"status\":\"no_handle\"}";
    }

    // Sprint 34+ host_schedule 触发:plugin 主动提交一个异步任务给 Muse
    // (Plugin → Muse 异步派发验证;Muse 端 host_schedule override 会记录
    // + 同步 invoke callback — 实际生产 Muse 用 kotlinx.coroutines 真异步)。
    if (strcmp(cap_name, "schedule_demo") == 0) {
        if (state->host_api_handle != 0) {
            const char* task_json =
                "{\"taskId\":\"schedule-demo-1\",\"type\":\"custom\","
                "\"priority\":\"normal\",\"payload\":{\"demo\":true},"
                "\"deadlineMs\":5000,\"retryOnError\":false}";
            int task_json_len = (int)strlen(task_json);
            int64_t schedule_id = host_schedule(
                static_cast<int64_t>(state->host_api_handle),
                50,                                    // delay_ms = 50
                task_json, task_json_len,
                nullptr,                               // user_data
                nullptr                                // callback(NULL — plugin 不传
                                                      // — 由 Muse 端 Kotlin override
                                                      // 记录此调用)
            );
            char buf[128];
            snprintf(buf, sizeof(buf),
                "{\"schedule_id\":%lld,\"status\":\"submitted\"}",
                (long long)schedule_id);
            LOGI("Capability_Invoke('schedule_demo'): submitted schedule_id=%lld",
                 (long long)schedule_id);
            // 返回 static buffer 因为 callback 可能 invoke 在 Capability_Invoke 返回后
            // (虽然本 stub 是 sync,但保险起见用 static)
            static char result_buf[128];
            strncpy(result_buf, buf, sizeof(result_buf) - 1);
            result_buf[sizeof(result_buf) - 1] = '\0';
            return result_buf;
        }
        return "{\"schedule_id\":-1,\"status\":\"no_handle\"}";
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