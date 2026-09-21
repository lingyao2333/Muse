# Plugin SPI Protocol Specification

> **Version**: v1.2 (Sprint 28.6+, 2026-09-20)
> **Audience**: Plugin authors building `.so` / `.dylib` / `.dll` that integrate with Muse Android
> **Status**: C-ABI Sprint 28.2-28.5 stable,hostSchedule Sprint 28.7+ planned
> **配套文档**:
> - [`Plugin-SPI-Architecture.md`](./Plugin-SPI-Architecture.md) — 高层架构 + 5 平台 Loader 思路
> - [`Muse-鸿元-双向联调-CABI-SOP.md`](./Muse-鸿元-双向联调-CABI-SOP.md) — 双向联调流程
> - [`Muse-测试策略-2026-09-15.md`](./Muse-测试策略-2026-09-15.md) — Muse 测试分层

---

## 目录

- [0. 摘要](#0-摘要)
- [1. Plugin Lifecycle](#1-plugin-lifecycle)
- [2. C-ABI 函数参考](#2-c-abi-函数参考)
- [3. HostAPI Callback 参考](#3-hostapi-callback-参考)
- [4. JSON Schemas](#4-json-schemas)
- [5. Code 示例](#5-code-示例)
- [6. 加载与沙箱](#6-加载与沙箱)
- [7. Pitfalls](#7-pitfalls)

---

## 0. 摘要

Plugin SPI 定义**外部 plugin**(动态库 `.so` / `.dylib` / `.dll`)与 Muse Android 端之间的 C-ABI 契约。

| 层级 | 位置 | 内容 |
|---|---|---|
| **Plugin SPI** | 本文档 | C-ABI 函数 + JSON schemas + lifecycle |
| **HostAPI** | §3 | Muse 注入给 plugin 的反向调用接口(log/secure/net/...) |
| **Architecture** | [`Plugin-SPI-Architecture.md`](./Plugin-SPI-Architecture.md) | 5 平台 Loader / 沙箱 / Capability 路由 |

**关键认知**:
- Plugin 必须导出 **5 个 C 函数 + 1 个 entry 符号**
- 通信协议用 **JSON 字符串**(kotlinx-serialization)
- 能力路由统一入口 `Capability_Invoke(handle, cap_name, input_json) → output_json`
- HostAPI 通过 `host_handle` 暴露 9+1 个 callback(plugin → Muse)

---

## 1. Plugin Lifecycle

```
┌─────────────────────────────────────────────────────────┐
│  Muse App Process                                         │
│  ┌─────────────────┐                                   │
│  │ PluginManager    │ (Sprint 28.1 单例 + fallback)      │
│  └─────────────────┘                                   │
│          │                                              │
│          ▼ dlopen + 解析 muse_plugin_entry             │
│  ┌─────────────────┐                                   │
│  │ RealJnaSdkBridge │ dlopen + symbol resolve + dispatch │
│  └─────────────────┘                                   │
│          │                                              │
│          ▼ Plugin_Init(handle, host_handle)             │
│  ┌─────────────────┐                                   │
│  │ Plugin (.so)     │ <- 你写的 plugin                    │
│  │   state          │   - manifest/capabilities 缓存    │
│  │   host_api       │   - 收到 host_handle                │
│  └─────────────────┘                                   │
│          │                                              │
│          ▼ (Muse 业务调用 plugin 能力)                 │
│  ┌─────────────────┐                                   │
│  │ Capability_Invoke│("infer", json) → Capability("decide", json) │
│  └─────────────────┘                                   │
│          │                                              │
│          ▼ (Plugin 需要 Muse 资源时 callback)         │
│  ┌─────────────────┐                                   │
│  │ host_log()       │ ← 你将调用 Muse 的安全/网络/log    │
│  │ host_secure_*()  │                                     │
│  │ host_net()       │                                     │
│  └─────────────────┘                                   │
└─────────────────────────────────────────────────────────┘
```

### 1.1 关键时序

```
Time ─────────────────────────────────────────────────►

App boot
  │
  └─► PluginManager.init(manifest, artifact_path)
       │
       ├─► verify(manifest, path)        ← sha256 + ed25519 + pinned pubkey
       ├─► swap(manifest, path)           ← atomic rename to active/
       ├─► sandbox_test()                 ← 子进程 / InMemory 烟测
       │
       └─► activate(manifest, finalPath, hostApi?)
            │
            ├─► [Sprint 28.2] System.load(finalPath)       ← Android dlopen
            ├─► resolve muse_plugin_entry symbol            ← plugin handle
            ├─► invoke entry → plugin_handle               ← opaque
            ├─► [Sprint 28.3] resolve 5 Plugin_* C-ABI symbols
            ├─► [Sprint 28.4] allocate host_handle          ← if hostApi != null
            ├─► Plugin_Init(plugin_handle, host_handle)     ← returns 0 = success
            │
            └─► ready! Muse can now dispatch capabilities

App run
  │
  └─► (any time) Capability_Invoke(plugin_handle, "infer", input_json)
   │
   └─► (plugin → Muse) host_log(host_handle, ...)
                        host_secure_store(host_handle, ...)
                        host_net(host_handle, ...)

App shutdown / plugin reload
  │
  └─► Plugin_Shutdown(plugin_handle)
       │
       └─► [Sprint 28.4] release host_handle
```

### 1.2 失败语义

| 阶段 | 失败原因 | Plugin SPI 反应 |
|---|---|---|
| verify | sha256 mismatch | throw `PLUGIN_SIGNATURE_INVALID`,abort |
| verify | ed25519 sig invalid | throw `PLUGIN_SIGNATURE_INVALID`,abort |
| swap | 同 version 不同 hash | backup 老版本 to rollback/ |
| sandbox test | smoke test failed | uninstall,throw `LOGEVENT_FAIL` |
| dlopen | `System.load` throws UnsatisfiedLinkError | log warning,继续(`factory fallback` to mock) |
| entry symbol | `muse_plugin_entry` missing | `contract = null`,fallback mock |
| C-ABI 符号 | 任一 5 个符号缺失 | throw `PLUGIN_ARTIFACT_CORRUPTED`,abort |
| Plugin_Init | return != 0 | throw `INTERNAL_ERROR`,abort |
| Capability_Invoke | plugin exception | throw `INTERNAL_ERROR`(plugin SPI 流程继续) |

---

## 2. C-ABI 函数参考

Plugin 必须导出以下 6 个符号:

### 2.1 `muse_plugin_entry` (Entry Symbol)

```c
/**
 * Plugin 入口符号 — 每次 Muse 需要创建 plugin instance 时调
 *
 * @return opaque plugin handle(传回 Plugin_Init / Plugin_Shutdown / Capability_Invoke)
 *         返回 NULL = 失败
 */
void* muse_plugin_entry(void);
```

**Sprint 28.2 解析**:Spring 28.4 fallback symbol 为 `HongyuanSDK_GetPluginEntry`(鸿元 SDK 默认导出)。

### 2.2 `Plugin_Manifest`

```c
/**
 * 返回 manifest JSON — plugin 元数据(对齐 PluginManifest data class)
 *
 * @param handle plugin handle(from muse_plugin_entry)
 * @return const char* JSON string(Muse 负责释放)
 *         或 NULL = 失败
 *
 * 返回的 JSON schema:
 * {
 *   "name": "my-plugin",                  // string, [a-z][a-z0-9-]{2,32}
 *   "version": "1.0.0",                  // string, semver MAJOR.MINOR.PATCH
 *   "min_host_version": "1.0.0",         // Muse 最低兼容版本
 *   "max_host_version": null,            // 可选,最高兼容版本(null = 无限)
 *   "git_commit": "abc1234",             // 必填,可追溯
 *   "build_time": "2026-09-20T10:00:00Z",// ISO 8601
 *   "artifact": {                         // 必填
 *     "filename": "libmyplugin.so",
 *     "sha256": "abc...64hex",
 *     "ed25519_sig": "sig...128hex",
 *     "ed25519_pubkey": "pub...64hex",
 *     "size_bytes": 12345678,
 *     "platform": "android-arm64"         // per Platform enum
 *   },
 *   "capabilities": ["infer", "decide"]  // 该 plugin 声明的能力名
 * }
 */
const char* Plugin_Manifest(void* handle);
```

### 2.3 `Plugin_Capabilities`

```c
/**
 * 返回 capabilities JSON array(快速查询优化,不需要解析 Plugin_Manifest)
 *
 * @param handle plugin handle
 * @return const char* JSON array, e.g. `["infer", "decide", "kappa_compute"]`
 *         或 NULL = 失败
 */
const char* Plugin_Capabilities(void* handle);
```

### 2.4 `Plugin_Init`

```c
/**
 * 初始化 plugin — 在 capability dispatch 开始前调一次
 *
 * @param handle plugin handle(from muse_plugin_entry)
 * @param host_api_handle opaque HostAPI handle(0 = HostAPI 未注入)
 *                        plugin 用它调 host_log / host_secure_* / host_net / host_metrics / host_now / host_uuid / host_persona_info
 * @return 0 = 成功,非 0 = 错误码
 *
 * 注:Plugin 应在 Init 时缓存 host_api_handle 用于后续 callback。
 *     Init 失败应释放所有分配的资源,不能 leak。
 */
int Plugin_Init(void* handle, void* host_api_handle);
```

### 2.5 `Plugin_Shutdown`

```c
/**
 * 关闭 plugin — 在 plugin 卸载或 app 退出前调一次
 *
 * @param handle plugin handle
 * @return 0 = 成功,非 0 = 错误码
 *
 * 注:Shutdown 后 plugin 状态视为不可用。
 *     host_api_handle 同步失效(plugin 不应再 callback)。
 */
int Plugin_Shutdown(void* handle);
```

### 2.6 `Capability_Invoke`

```c
/**
 * 统一 capability dispatch — Muse 业务调用 plugin 能力的主要入口
 *
 * @param handle plugin handle
 * @param cap_name capability 名(如 "infer" / "decide" / "memory_store" 等)
 *                        必须是 Plugin_Manifest.capabilities 声明的能力之一
 * @param input_json 输入 JSON(Muse 序列化,plugin 反序列化)
 *                   schema per cap_name(见 §4)
 * @return const char* 输出 JSON(plugin 序列化,Muse 反序列化)
 *                    或 NULL = 失败
 *
 * 注:
 *   - plugin 应在 < 100ms 内返回(超过则 Muse 端 timeout)
 *   - 长任务用 host_schedule(Sprint 28.7+)异步执行
 *   - plugin 抛异常时返回 NULL(不要 crash)
 */
const char* Capability_Invoke(void* handle, const char* cap_name, const char* input_json);
```

---

## 3. HostAPI Callback 参考

Plugin → Muse 的反向调用接口。Plugin 在 `Plugin_Init` 时收到 `host_handle`,之后用此 handle 调以下 callback。

### 3.1 `host_log` (level=0/1/2/3 = DEBUG/INFO/WARN/ERROR)

```c
/**
 * 结构化日志
 *
 * @param host_handle (Plugin_Init 时拿到的)
 * @param level 0=DEBUG, 1=INFO, 2=WARN, 3=ERROR
 * @param msg UTF-8 字符串
 * @param msg_len
 * @param kv_count kv pair 数(0 表示无)
 * @param kv_keys array of UTF-8 string ptrs(kv_count 长)
 * @param kv_keys_lens array of int(kv_count 长)
 * @param kv_values array of UTF-8 string ptrs(kv_count 长)
 * @param kv_values_lens array of int(kv_count 长)
 */
void host_log(
    int64_t host_handle,
    int level,
    const char* msg, int msg_len,
    int kv_count,
    const char** kv_keys, const int* kv_keys_lens,
    const char** kv_values, const int* kv_values_lens
);
```

### 3.2 `host_secure_store` / `host_secure_load` / `host_secure_delete`

```c
/**
 * 加密存储(Sprint 28.4 落地)
 *
 * store:写入 key→value 加密条目,返回 1=成功,0=失败
 * load:读取 key 对应 value,返回 1=找到 / 0=未找到,值写入 *value_out / *len_out
 * delete:删除 key 条目,返回 1=删除 / 0=未找到
 *
 * 注:plugin 不应存储敏感 PII(以加密 key 形式);私密数据应通过 PRIVATE persona 路径
 */
int host_secure_store(int64_t host_handle, const char* key, int key_len,
                      const uint8_t* value, int value_len);

int host_secure_load(int64_t host_handle, const char* key, int key_len,
                     uint8_t* value_out, int* len_out);

int host_secure_delete(int64_t host_handle, const char* key, int key_len);
```

### 3.3 `host_now` / `host_uuid` / `host_metrics` / `host_persona_info`

```c
/**
 * 时间戳(unix nano)
 */
int64_t host_now(int64_t host_handle);

/**
 * UUID v4 字符串 — 写入 buf_out,返回写入长度(buf_len 不够大时不写入,只返 length)
 */
int host_uuid(int64_t host_handle, char* buf_out, int buf_len);

/**
 * 度量上报 — kv pairs 同 host_log
 */
void host_metrics(
    int64_t host_handle,
    const char* name, int name_len,
    double value,
    int kv_count,
    const char** kv_keys, const int* kv_keys_lens,
    const char** kv_values, const int* kv_values_lens
);

/**
 * 当前 persona 信息(只读)
 * persona_id_buf / persona_name_buf 写入字符串
 * 返回总写入字节数
 */
int host_persona_info(
    int64_t host_handle,
    char* persona_id_buf, int id_len,
    char* persona_name_buf, int name_len
);
```

### 3.4 `host_net` (Sprint 28.5 落地)

```c
/**
 * 受限网络访问 — Muse 端强制 NetPolicy 校验
 *
 * @param policy_json / policy_len NetPolicy JSON(见 §4.1)
 * @param req_json / req_len NetRequest JSON(见 §4.2)
 * @param response_buf / response_buf_len NetResponse JSON 输出 buffer
 *                        不够大时不写入,只返回字节数
 * @return 写入字节数(or 0 = error)
 *
 * policy 不允许 host → SecurityException → return 0
 * 网络 timeout / connection error → return 0(plugin 应检查 return value)
 */
int host_net(
    int64_t host_handle,
    const char* policy_json, int policy_len,
    const char* req_json, int req_len,
    char* response_buf, int response_buf_len
);
```

### 3.5 `host_schedule` (Sprint 28.7+ 计划,Sprint 34+ 完整化)

```c
/**
 * 调度异步任务(Sprint 34+ 完整实装;Plugin → Muse 异步派发)
 *
 * 用 JNA callback registration 实现 plugin C function pointer 的回调:
 *   1. Plugin 构造 task descriptor(JSON) + 提供 callback function pointer
 *   2. 调 host_schedule(handle, delay_ms, task_json, callback, user_data)
 *   3. Muse 端用 kotlinx.coroutines 在 worker dispatcher 上执行 task
 *   4. 完成后通过 callback 把 result_json 同步回 plugin
 *
 * @param host_handle     host handle from Plugin_Init
 * @param delay_ms        延迟毫秒(0=立即派发,>0=延迟,负数=错误码)
 * @param task_json       task descriptor(JSON,见 §4.11 ScheduleTask)
 * @param task_json_len   task_json 字节数
 * @param user_data       opaque pointer(callback 时原样回传,plugin 自定义)
 * @param callback        C function pointer(task 完成时由 Muse 同步调用)
 *                        可以为 NULL(仅登记任务,不接收回执)
 * @return schedule_id(>0 成功,后续 cancel 可用)/ 0(error)/ -1(not implemented)
 */
typedef void (*host_schedule_callback_t)(
    void* user_data,
    const char* result_json, int result_json_len
);

int64_t host_schedule(
    int64_t host_handle,
    int delay_ms,
    const char* task_json, int task_json_len,
    void* user_data,
    host_schedule_callback_t callback
);
```

**JNA 双向语义**(Sprint 34+ example_plugin 验证):

- **Plugin(C)→ Muse**:Native.register(HostAPI::class.java, lib) 后,Plugin 调
  `host_schedule(...)` 会被 dispatch 到 Muse 端 Kotlin 实现(用 kotlinx.coroutines
  异步派发,完成后 invoke callback)。

- **Muse(Kotlin 直接)→ Muse stub**:Kotlin 端也可以直接调 `host_schedule(...)`
  (通过同一 HostAPI 接口),此时 JNA dispatch 到 plugin 端 C stub(立即同步 invoke
  callback,无真实异步 — 仅供 emulator round-trip 验证)。

**回调契约**:
- callback 同步调用(plugin 在 host_schedule 返回前不阻塞,但 callback 在某 Muse
  worker thread 上同步触发;不要在 callback 里做长任务 — 应再次提交 host_schedule)
- result_json 是 NUL-terminated C string(JSON,见 §4.12 ScheduleResult)
- result_json_len = strlen(result_json)(如有内嵌 NUL,Muse 应保证不含)
- user_data 原样回传(plugin 用它做 closure / per-call state)

**取消**(Sprint 35+ 计划,当前未实装):
- 返回 schedule_id > 0 表示已登记
- 当前 Muse 不支持取消;plugin 应在自己的 callback 里检查 user_data 是否已 cancel
- 后续 Sprint 加 `host_cancel(int64_t schedule_id)`

**Example plugin stub 行为**(Sprint 34+):
- example_plugin.cpp 提供 C stub:收到 callback 非 NULL 时立即同步 invoke,
  返回自增 schedule_id(从 1 开始)。这是为了 emulator round-trip 验证 —
  真实生产 Muse 端用 kotlinx.coroutines 异步派发。

---

## 4. JSON Schemas

所有 JSON 字段对齐 Muse 端 `kotlinx.serialization` 数据类(Kotlin data class 字段 = JSON key,严格 snake_case)。

### 4.1 NetPolicy

```json
{
  "allowedHosts": ["example.com", "api.test.cn"],
  "allowedSchemes": ["https"],
  "maxBytes": 10485760,
  "timeoutMs": 30000
}
```

| 字段 | 类型 | 必填 | 默认 |
|---|---|---|---|
| `allowedHosts` | string[] | ✅ | [] |
| `allowedSchemes` | string[] | ❌ | `["https"]` |
| `maxBytes` | int (long) | ❌ | 10MB |
| `timeoutMs` | int | ❌ | 30000 |

### 4.2 NetRequest

```json
{
  "method": "GET",
  "url": "https://example.com/path",
  "headers": {"accept": "application/json"},
  "body": null
}
```

| 字段 | 类型 | 必填 |
|---|---|---|
| `method` | string | ✅ |
| `url` | string | ✅ |
| `headers` | object<string,string> | ❌ |
| `body` | int[] (ByteArray as ints) | ❌ |

### 4.3 NetResponse

```json
{
  "statusCode": 200,
  "headers": {"content-type": "application/json"},
  "body": [123, 34, 116, 101, 115, 116, 34, 125]   // ByteArray → int[]
}
```

### 4.4 InferenceRequest

```json
{
  "id": "req-123",
  "model": "qwen3-1.7b-instruct",
  "messages": [
    {"role": "user", "content": "hello", "name": null, "tool_call_id": null}
  ],
  "temperature": 0.7,
  "maxTokens": 2048,
  "stream": false
}
```

### 4.5 InferenceResponse

```json
{
  "id": "req-123",
  "model": "qwen3-1.7b-instruct",
  "content": "world",
  "toolCalls": [],
  "usage": null,
  "stopReason": "end_turn",
  "cached": false
}
```

### 4.6 DecisionRequest

```json
{
  "id": "decide-1",
  "prompt": "summarize",
  "privacyLevel": 80,
  "complexity": 30,
  "latencyBudgetMs": 5000,
  "costBudgetUsd": 0.01
}
```

### 4.7 DecisionResponse

```json
{
  "shouldDelegate": false,
  "strategy": "LOCAL_FIRST",
  "confidence": 0.85,
  "reason": "mock decision",
  "fallbackRule": null,
  "fallbackChain": [],
  "matchedRule": null,
  "intent": null,
  "mode": null
}
```

### 4.8 MemoryEntry

```json
{
  "entryUuid": "uuid-123",
  "namespace": "user:preference:coding_style",
  "content": "Python",
  "mimeType": "text/plain",
  "embedding": null,
  "metadata": {},
  "trustLevel": 50,
  "createdAt": 1726243200000000000
}
```

### 4.9 FeedbackBatch

```json
{
  "sessionId": "sess-1",
  "userId": "u-1",
  "entries": [
    {"type": "accept", "targetId": "t-1", "targetType": "persona", "value": 0.9, "context": {}, "timestamp": 1726243200000}
  ],
  "collectedAt": 1726243200000
}
```

### 4.10 KappaResult

```json
{
  "sessionId": "sess-1",
  "overall": 0.75,
  "perAxis": {"accuracy": 0.8, "latency": 0.7},
  "computedAt": 1726243200000
}
```

### 4.11 RSIResult

```json
{
  "iterationId": "iter-123",
  "artifacts": [],
  "metricsBefore": {},
  "metricsAfter": {},
  "durationMs": 1000,
  "shouldPromote": true
}
```

### 4.12 ScheduleTask (Sprint 34+)

```json
{
  "taskId": "task-uuid-v4",
  "type": "inference_poll | memory_load | metric_compute | custom",
  "priority": "low | normal | high",
  "payload": { /* type-specific data, opaque to Muse dispatcher */ },
  "deadlineMs": 5000,
  "retryOnError": false
}
```

### 4.13 ScheduleResult (Sprint 34+)

```json
{
  "scheduleId": 42,
  "taskId": "task-uuid-v4",
  "status": "completed | failed | cancelled | timeout",
  "result": { /* type-specific, opaque to Muse dispatcher */ },
  "error": null,
  "durationMs": 123
}
```

---

## 5. Code 示例

### 5.1 C 示例(Minimal Plugin)

```c
// file: myplugin.c
#include <stdlib.h>
#include <string.h>
#include <stdio.h>

// ===== Plugin State =====
static void* g_host_handle = NULL;
static char g_last_inference[4096];

// ===== JSON helpers (use a real JSON lib like cJSON) =====
// For brevity, hardcode simple JSON strings here.
// PRODUCTION: use cJSON or similar to avoid injection.

// ===== muse_plugin_entry =====
__attribute__((visibility("default")))
void* muse_plugin_entry(void) {
    static int initialized = 0;
    static char state[256];
    if (!initialized) {
        snprintf(state, sizeof(state), "{\"init_time\":%ld}", (long)time(NULL));
        initialized = 1;
    }
    return state;  // opaque handle = pointer to state
}

// ===== Plugin_Manifest =====
__attribute__((visibility("default")))
const char* Plugin_Manifest(void* handle) {
    return "{\"name\":\"myplugin\",\"version\":\"1.0.0\","
           "\"min_host_version\":\"1.0.0\",\"git_commit\":\"abc1234\","
           "\"build_time\":\"2026-09-20T10:00:00Z\","
           "\"artifact\":{\"filename\":\"libmyplugin.so\",\"sha256\":\"abc...64\","
           "\"ed25519_sig\":\"sig...128\",\"ed25519_pubkey\":\"pub...64\","
           "\"size_bytes\":12345,\"platform\":\"android-arm64\"},"
           "\"capabilities\":[\"infer\",\"decide\"]}";
}

// ===== Plugin_Capabilities =====
__attribute__((visibility("default")))
const char* Plugin_Capabilities(void* handle) {
    return "[\"infer\",\"decide\"]";
}

// ===== Plugin_Init =====
__attribute__((visibility("default")))
int Plugin_Init(void* handle, void* host_api_handle) {
    g_host_handle = host_api_handle;
    if (host_api_handle) {
        // 调 Muse 的 host_log(假设通过 JNA 注册了 host_log symbol)
        host_log((int64_t)host_api_handle, 1 /*INFO*/,
                 "initialized", 12, 0, NULL, NULL, NULL, NULL);
    }
    return 0;
}

// ===== Plugin_Shutdown =====
__attribute__((visibility("default")))
int Plugin_Shutdown(void* handle) {
    g_host_handle = NULL;
    return 0;
}

// ===== Capability_Invoke =====
__attribute__((visibility("default")))
const char* Capability_Invoke(void* handle, const char* cap_name, const char* input_json) {
    if (strcmp(cap_name, "infer") == 0) {
        // Parse input_json to extract model + messages
        // (production: use cJSON)
        // Stub: return "echo: <input>"
        snprintf(g_last_inference, sizeof(g_last_inference),
                 "{\"id\":\"req-1\",\"model\":\"echo\",\"content\":\"echo: %s\"}",
                 input_json);
        return g_last_inference;
    }
    if (strcmp(cap_name, "decide") == 0) {
        return "{\"shouldDelegate\":false,\"strategy\":\"LOCAL_FIRST\",\"confidence\":0.9,\"reason\":\"stub\"}";
    }
    return NULL;  // unsupported capability
}
```

### 5.2 Go 示例(Minimal Plugin via cgo)

```go
// file: myplugin.go
package main

/*
#include <stdlib.h>
#include <string.h>

// C 字符串转 Go 字符串
static char* str_dup(const char* s) {
    if (!s) return NULL;
    return strdup(s);
}
*/
import "C"

import (
    "encoding/json"
    "fmt"
    "sync"
    "unsafe"
)

// ===== Plugin State =====
var (
    mu          sync.Mutex
    hostHandle  unsafe.Pointer
    lastOutput  string
)

// InferenceRequest mirror
type InferenceReq struct {
    ID       string `json:"id"`
    Model    string `json:"model"`
    Messages []struct {
        Role    string `json:"role"`
        Content string `json:"content"`
    } `json:"messages"`
}

// ===== muse_plugin_entry =====
//export muse_plugin_entry
func muse_plugin_entry() unsafe.Pointer {
    mu.Lock()
    defer mu.Unlock()
    // 返回 opaque handle(简单用全局 state pointer)
    return unsafe.Pointer(&state{})
}

// ===== Plugin_Manifest =====
//export Plugin_Manifest
func Plugin_Manifest(handle unsafe.Pointer) *C.char {
    return C.str_dup(C.CString(`{
        "name": "go-plugin",
        "version": "1.0.0",
        "min_host_version": "1.0.0",
        "git_commit": "deadbeef",
        "build_time": "2026-09-20T10:00:00Z",
        "artifact": {
            "filename": "libgoplugin.so",
            "sha256": "REPLACE_ME_SHA256_64CHARS",
            "ed25519_sig": "REPLACE_ME_SIG_128CHARS",
            "ed25519_pubkey": "REPLACE_ME_PUBKEY_64CHARS",
            "size_bytes": 12345,
            "platform": "android-arm64"
        },
        "capabilities": ["infer", "decide", "kappa_compute"]
    }`))
}

// ===== Plugin_Capabilities =====
//export Plugin_Capabilities
func Plugin_Capabilities(handle unsafe.Pointer) *C.char {
    return C.str_dup(C.CString(`["infer","decide","kappa_compute"]`))
}

// ===== Plugin_Init =====
//export Plugin_Init
func Plugin_Init(handle unsafe.Pointer, hostHandle unsafe.Pointer) C.int {
    mu.Lock()
    defer mu.Unlock()
    hostHandle = hostHandle
    // 实际生产中调 host_log
    return 0
}

// ===== Plugin_Shutdown =====
//export Plugin_Shutdown
func Plugin_Shutdown(handle unsafe.Pointer) C.int {
    mu.Lock()
    defer mu.Unlock()
    hostHandle = nil
    return 0
}

// ===== Capability_Invoke =====
//export Capability_Invoke
func Capability_Invoke(handle unsafe.Pointer, capName *C.char, inputJSON *C.char) *C.char {
    name := C.GoString(capName)
    input := C.GoString(inputJSON)

    switch name {
    case "infer":
        var req InferenceReq
        json.Unmarshal([]byte(input), &req)
        resp := fmt.Sprintf(`{"id":"%s","model":"echo","content":"echo: %s"}`,
            req.ID, input)
        mu.Lock()
        lastOutput = resp
        mu.Unlock()
        return C.str_dup(C.CString(resp))
    case "decide":
        return C.str_dup(C.CString(`{"shouldDelegate":false,"strategy":"LOCAL_FIRST","confidence":0.9,"reason":"go-stub"}`))
    default:
        return nil
    }
}

func state() struct{} { return struct{}{} }

func main() {} // required for cgo shared library build
```

### 5.3 Build Script (Linux/Mac)

```bash
# C plugin
gcc -shared -fPIC -O2 -o libmyplugin.so myplugin.c

# Go plugin (with cgo)
go build -buildmode=c-shared -o libgoplugin.so myplugin.go

# Sign with ed25519
./sign_artifact libmyplugin.so myplugin.manifest.json
```

### 5.4 Signing Tool (Python 示例,使用 `cryptography`)

```python
# file: sign_artifact.py
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
import hashlib, json, sys

def sign(priv_key_path: str, so_path: str, output_manifest_path: str):
    priv = Ed25519PrivateKey.from_pem(open(priv_key_path, 'rb').read())
    pub = priv.public_key()

    with open(so_path, 'rb') as f:
        data = f.read()
    sha = hashlib.sha256(data).hexdigest()
    sig = priv.sign(bytes.fromhex(sha)).hex()

    manifest = {
        "name": "myplugin",
        "version": "1.0.0",
        ...
        "artifact": {
            "filename": so_path.split('/')[-1],
            "sha256": sha,
            "ed25519_sig": sig,
            "ed25519_pubkey": pub.public_bytes_raw().hex(),
            "size_bytes": len(data),
            "platform": "android-arm64"
        }
    }
    with open(output_manifest_path, 'w') as f:
        json.dump(manifest, f, indent=2)

if __name__ == '__main__':
    sign(sys.argv[1], sys.argv[2], sys.argv[3])
```

---

## 6. 加载与沙箱

### 6.1 Android 加载路径(Sprint 28.2)

```
AndroidPluginLoader.loadFullFlow(manifest, path):
    1. verify(manifest, path)
       - sha256 + ed25519 + pinned pubkey
    3. swap(manifest, path) → active/<name>-<version>.so
    4. sandbox_test → InMemorySandboxTest (passes for stub)
    5. activate(manifest, finalPath)
       - System.load(finalPath)             [Android dlopen]
       - resolve muse_plugin_entry symbol
       - construct RealJnaSdkBridge → JnaPluginContract
       - contract.callInit(host_handle)
```

### 6.2 Android 沙箱

- Android `System.loadLibrary` 不能 dlclose → 进程退出才回收内存
- 同 .so 多次 dlopen 幂等(`AndroidPluginLoader.loadedPaths` Set 去重)
- 子进程沙箱(Sprint 27.5 计划):通过 Runtime.exec() 启动 smoke_test executable

### 6.3 失败 Fallback

`RealJnaSdkBridgeFactory` 在以下情况 fallback 到 `MockJnaSdkBridge`:

- dlopen 失败(无效路径 / 损坏 .so)
- 入口符号缺失
- 5 个 C-ABI 符号不完整
- HostAPI 注入失败

Plugin SPI 流程**永不 crash Muse**(`Sprint 28.1 PluginManager fallback 语义`)。

---

## 7. Pitfalls

1. **sign target = sha256 raw bytes**(Sprint 28.3 调试发现)
   `Ed25519Signer.sign(content, private)` 签的是 content 本身,但 VerifyUtil 用 `sha256(content)` raw 32 bytes 做 verify。必须 `sign(sha256(content).fromHex(), private)`。

2. **String(byteArray, offset, count, charset) count ≤ length**(Sprint 28.4 调试发现)
   否则 StringIndexOutOfBoundsException。实测 `"latency_ms".length = 10`,不是 11(误算)。

3. **JNA Function invoke 反射调用要 catch Throwable**
   plugin 抛 C 异常时,invoke 可能返任意 Object(null / 0 / 乱码)。catch Throwable + Log.w + 容错,Plugin SPI 流程继续。

4. **byte[] → JSON 默认序列化为整数数组**
   kotlinx-serialization 默认 ByteArraySerializer 用 `[123, 45, ...]` 而非 base64。小数据 OK,大数据考虑 base64 优化。

5. **Process-only entry symbol 不能用于 contract dispatch**
   `Plugin_*` 5 个符号是 entry 内部符号,必须 `library != null && handle != null` 才构造 `JnaPluginContract`。否则 contract=null,fallback mock。

6. **Plugin signature signature data 是 sha256 bytes,不是 hex 字符串**
   VerifyUtil 用 `Ed25519Signer.verify(sha_bytes, sig, pubkey)`,其中 sha_bytes 是 32 bytes raw,不是 64 字符 hex。

7. **Android Log.d 在 unit test 是 no-op**
   调试时需用 `System.err.println` 才能在 build/test-results XML 中看到。

8. **Kotlin 函数名不能含 '.'**(Sprint 28.3 调试发现)
   测试名 'Sprint 28.3' 因 dot 触发 Kotlin 编译器 'Name contains illegal characters',重命名为 'Sprint28_3'(下划线分隔)。

9. **Plugin dlopen 失败不抛异常**(Sprint 28.2 容错)
   `System.load` 抛 UnsatisfiedLinkError 时,`AndroidPluginLoader.activate()` 仅 log 后继续,让 `RealJnaSdkBridgeFactory` 走 fallback 路径。

---

## 8. Sprint 28.6+ Roadmap

| Sprint | 主题 | 状态 |
|---|---|---|
| 28.2 | dlopen + symbol resolve | ✅ |
| 28.3 | Capability_Invoke dispatch | ✅ |
| 28.4 | HostAPI 7 callbacks (log/secureStore/Load/Delete/now/uuid/metrics/personaInfo) | ✅ |
| 28.5 | hostNet JSON marshaling | ✅ |
| 28.6 | **本文档**(Plugin SPI Protocol Spec) | ✅ |
| 28.7+ | hostSchedule callback(待 JNA callback registration) | ⏳ TODO |
| 28.7+ | example_plugin 真实 .so build(Kotlin/JNI native module) | ⏳ TODO |
| 28.7+ | iOS/Linux/desktop Loader 完整实装 | ⏳ TODO |

---

**维护**:本规格随 Sprint 进展更新。每次新增 capability 或 HostAPI 方法时,更新 §2 / §3 / §4 / §5 对应章节。