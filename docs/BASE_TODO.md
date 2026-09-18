# 基座待补齐清单（BASE_TODO）

> **状态**：⚠️ 草稿，待 owner 审核后实施
> **创建**：2026-09-08 Phase E 重新规划阶段
> **关联**：[`MVP_PATH.md`](MVP_PATH.md) Phase E / [`ARCHITECTURE_BOUNDARIES.md`](ARCHITECTURE_BOUNDARIES.md) Muse vs 基座边界

本文档记录 **Muse 端 Phase E 推进过程中发现的基座缺口**——这些缺口必须由 GrandSource 仓 owner 在 Muse 端继续前补齐。

---

## 1. 背景：当前架构真相

经过 Phase B/C/D/E 全流程，**Muse Android 端实际能调通的基座 C-ABI 路径**：

| C-ABI 函数 | 实现 | Muse 端可用？ |
|---|---|---|
| `HongyuanSDK_New` / `Close` / `Version` | ✅ 实现 | ✅ 可用 |
| `HongyuanSDK_Complete` | ✅ 实现（mock echo：返回 `cstrOwned(C.GoString(prompt))`） | ✅ 可用（但仅 echo） |
| `HongyuanSDK_AgentRun` | ✅ 实现（mock echo） | ✅ 可用（但仅 echo） |
| `HongyuanSDK_RunStream` | ⚠️ 实现（`splitForStream` 切块模拟流式） | ✅ 可用（但仅模拟） |
| `HongyuanSDK_MemoryStore/Retrieve/Delete/Edit/BulkStore/Retrieve` | ✅ 实现（Go map 键值对，非向量记忆） | ✅ 可用 |
| `HongyuanSDK_VerifyIntegrity/GetStatus/GetLastError` | ✅ 实现 | ✅ 可用 |
| `HongyuanSDK_HybridComplete` | ✅ 实现（**但要求 dispatcher 已注册，否则必返 error**） | ❌ **当前 100% 报错** |
| `HongyuanSDK_RunWithSandboxMode` | ✅ 实现（但 sandbox 模式实际是占位） | ⚠️ 行为未验证 |
| `HongyuanSDK_RegisterCallback/UnregisterCallback/PumpCallbacks/GetCallbackInfo` | ✅ 实现 | ✅ 可用（但需 C-ABI 端有事件） |

**结论**：

- **基础 CRUD 全部能跑通**（New / Memory / VerifyIntegrity / Status）
- **Complete / AgentRun / RunStream 当前只能 echo**——Muse 端拿不到真模型响应
- **HybridComplete 当前 100% 报错**——dispatcher 从未被注册

---

## 2. 必须补齐的缺口（按优先级）

### 🔴 P0 — 阻塞 Muse Phase E 端到端验证

#### P0-1. 注册 HybridDispatcher（最关键）

**现状**：
```go
// sdkshared/hybrid.go:319-322
d := getHybridDispatcherForSDKdefault()
if d == nil {
    return cstrConst("error: hybrid dispatcher not configured")
}
```
- `getHybridDispatcherForSDKdefault()` 返回 `nil`（全仓搜不到 `RegisterHybridDispatcher` 调用）
- Muse Android 调 `instance.hybridComplete(...)` 必返 `error: hybrid dispatcher not configured`

**需要做**：
1. **Muse 端**：在 `MuseApp.onCreate()` 里：
   ```kotlin
   HongyuanSDK.registerHybridDispatcher(
       handle = sdkHandle,
       dispatcher = HybridDispatcher(
           cache = null,
           local = MuseLocalProvider(...),  // 端侧 llama.cpp 推理
           remote = RemoteProvider(baseURL = "https://muse-cloud.com")
       )
   )
   ```
2. **基座端**：`HongyuanSDK` Kotlin 绑定加 `registerHybridDispatcher(handle, dispatcher)` 方法

**验证**：Muse 端 FastPathBackend.infer() 调 hybridComplete 不再返 error。

**工作量**：基座侧 1 个新 C-ABI 函数 + 1 个 Kotlin 包装（半日）

---

#### P0-2. 实现 LocalProvider 接口

**现状**：
- `LocalProvider` 是 `HybridProvider` 接口的实例化位置（`hybrid.go:77-81`）
- 整个 GrandSource 仓**零 LocalProvider 实现**（搜不到 `struct ... LocalProvider` 或 `func (l *...) Complete(...)`）
- 唯一提到 `LocalProvider` 的代码是注释和 `core/sandbox/types.go:24` 的占位引用

**需要做**（在 Muse Android 端）：
1. 新建 `core/local/MuseLocalProvider.kt` 实现 `HybridProvider` 接口：
   ```kotlin
   class MuseLocalProvider(private val llama: LlamaCppRuntime) : HybridProvider {
       override fun name() = "muse-local-llama.cpp"
       override fun available() = llama.isModelLoaded()
       override fun complete(ctx: Context, req: HybridRequest): HybridResponse {
           // 1. ChatML prompt 组装
           // 2. llama.complete(prompt)
           // 3. 自动写记忆（persona:user.message 命名空间）
           // 4. 返回 HybridResponse(output, source="local", latencyMs, fromLocal=true)
       }
   }
   ```
2. 集成 `llama.cpp Android NDK`：
   - 编译 `.so`（arm64-v8a）
   - JNI 桥（`extern "C"` 函数）
   - Kotlin 包装

**工作量**：2-3 天（含 NDK 编译链验证）

---

### 🟡 P1 — Muse 端推理质量

#### P1-1. Complete / AgentRun 接入真模型

**现状**（`mobile.go:266-272`）：
```go
//export HongyuanSDK_Complete
func HongyuanSDK_Complete(handle C.uint64_t, prompt *C.char) *C.char {
    if err := checkSecurity(context.Background()); err != nil {
        return cstrConst("error: environment compromised")
    }
    return cstrOwned(C.GoString(prompt))   // ← 直接 echo prompt
}
```
- **不是 mock——是真的空实现**（v40 简化）
- Phase E 时 Muse FastPathBackend 调用 → 返回 echo

**需要做**：
- **方案 A（推荐）**：FastPathBackend 改用 `hybridComplete` 而非 `complete`——`hybridComplete` 已支持三层调度（cache/local/remote），Muse 只需实现 LocalProvider
- **方案 B**：扩展 `HongyuanSDK_Complete` 直接调 LocalProvider（破坏 HybridDispatcher 设计）

**结论**：方案 A 更好。P0-1 完成即可解决。

---

#### P1-2. RunStream 真流式响应

**现状**（`init_runtime.go:122-152`）：
- `RunStream` 用 `splitForStream` 切块输入字符串模拟流式
- Muse 端 ChatScreen 期望真 token-by-token 流（Phase D 实装）

**需要做**：
- 真正的流式推理需要 LocalProvider 返回 `Flow<String>` 或类似
- C-ABI 端需扩展（如 `HongyuanSDK_RunStreamNextChunk`）——当前 `RunStream` 只返回整个 chunk 字符串，不支持增量

**工作量**：基座侧 1-2 天（涉及回调机制重构）

---

### 🟢 P2 — Muse 端推理上下文（与 Phase B/C 已完成部分相关）

#### P2-1. MemoryStore 实际持久化（当前是 Go map）

**现状**：
- `mobile.go` 中 `HongyuanSDK_MemoryStore` 实际写入进程级 `sync.Map`
- Muse 进程重启 → 所有记忆丢失
- **这违反 SPEC §11 M2 DoD "杀进程 + 重启后记忆仍在"**——除非用 Muse 端 Room + SQLCipher（已实现）

**结论**：Muse 端**不需要**基座记忆持久化——Muse 端 Room + SQLCipher 已经替代了这个角色。但**应该让 Muse 端 MemoryRepository 与基座 Memory API 解耦**——目前 FastPathBackend 调用 `instance.hybridComplete` 不传 memory_keys，会绕过 Muse 端 MemoryRepository。

**需要做**：FastPathBackend 改造——先查 Muse Room 取 top-N 记忆 → 组装 prompt → 调 hybridComplete → 写回 Muse Room。这样**记忆路径完全在 Muse 端**，HybridComplete 只负责推理。

---

### 🟢 P3 — 基座 Hybrid Mode 完整性

#### P3-1. CacheProvider 实际缓存策略

**现状**：`sdkshared/hybrid.go:175-211` 测试用 mock provider，真实 cache 策略缺失
- 缓存命中判定逻辑仅基于 `Hint` 字符串相等
- 没有 LRU / TTL / 大小限制
- 没有持久化（重启后缓存丢失）

**需要做**：
- 实现真实缓存后端（推荐 LevelDB 或 BoltDB）
- 添加 LRU eviction + TTL 配置
- Muse 端 FastPathBackend 加缓存命中检查（避免每次都调 LLM）

**工作量**：1-2 天

---

#### P3-2. RemoteProvider 超时与重试

**现状**：OnlineOnly / OnlineFirst mode 的 fallback 路径无超时与重试配置
- 弱网下 Muse 端会长时间等待
- 失败后无降级路径

**需要做**：
- `RemoteProvider.Complete` 加 context timeout（默认 30s）
- 失败重试（最多 2 次，指数退避）
- 超时后自动 fallback 到 local（如果 mode=offline-first）

**工作量**：基座 0.5 天

---

### ⚪ P4 — 架构演进（远期）

#### P4-1. 多 LocalProvider 路由

- 同一 Muse 设备可能装多个 GGUF 模型（不同 persona 不同模型）
- 需 `LocalProviderRegistry` 按 persona / 上下文选择模型

#### P4-2. 端侧模型热更新

- 当前模型下载后即固定（Muse 用户手动 `ollama pull`）
- 需 Muse 端内置 GGUF 下载器（OkHttp + HuggingFace API）
- 校验 sha256 + 进度回调

#### P4-3. Privacy 边界

- LocalProvider 在 PRIVATE persona 下必须强制本地推理
- 任何 cloud fallback 在 PRIVATE 触发需 raise `PrivacyViolationError`
- 当前基座 HybridDispatcher 没有 persona 概念

---

## 3. 实施顺序（Muse 视角）

| 顺序 | 工作 | 阻塞关系 |
|---|---|---|
| 1 | **Muse 端**：集成 llama.cpp Android NDK（含工具链验证） | 无 |
| 2 | **Muse 端**：写 MuseLocalProvider + 注册到 HybridDispatcher | 依赖 1 |
| 3 | **基座端**：加 `HongyuanSDK.registerHybridDispatcher` C-ABI + Kotlin 包装 | 依赖 2 |
| 4 | **Muse 端**：FastPathBackend 改造（memory 在 Muse Room，推理经 hybridComplete） | 依赖 2,3 |
| 5 | **验证**：端到端对话 → 真模型推理 → 杀进程 → 记忆仍在 | 依赖 4 |

---

## 4. 已完成基座工作（基座侧不需做）

✅ `HongyuanSDK_HybridComplete` JSON 序列化（Phase E 完成）
✅ `HongyuanSDK_HybridComplete` `//export` 标记清理（去掉重复行）
✅ `HybridResponse.kt` Kotlin data class（Muse 端）
✅ Migration 框架（v1→v2 空实现，Phase B.5 完成）

---

## 5. 基座文件清单（按修改优先级）

| 文件 | 行数估计 | 优先级 | 备注 |
|---|---|---|---|
| `sdkshared/mobile.go` | +30 行 | P0-1 | 加 `HongyuanSDK_RegisterHybridDispatcher` C-ABI |
| `bindings/c/hongyuan_types.h` | +5 行 | P0-1 | C header 同步 |
| `bindings/kotlin/HongyuanSDK.kt` | +25 行 | P0-1 | Kotlin 包装 |
| `sdkshared/hybrid.go` | +50 行 | P3-1 | 真实 cache 实现 |
| `sdkshared/hybrid.go` | +30 行 | P3-2 | RemoteProvider 重试+超时 |
| `sdkshared/hybrid.go` | +100 行 | P1-2 | 真流式接口（Flow 适配） |
| `sdkshared/hybrid.go` | +50 行 | P4-1 | MultiLocalProvider |
| `core/sandbox/types.go` | +200 行 | P0-2 | LocalProvider 默认实现示例 |

---

## 6. 验收标准

基座补齐后，**Muse 端必须能跑通**：

```
✅ Phase E 端到端验证：
  - FastPathBackend.infer() 返回真实模型响应（非 echo）
  - 杀进程 + 重启 → Room 记忆仍在
  - PRIVATE persona 强制本地推理
  - cloudEnabled=true 时 PRIVATE 切换被拒绝
✅ Phase F 16 个自动化测试保持通过
```

---

## 7. 联系人 / 待审核

- **Muse 端 owner**：M2-F 已完成（16/16 测试通过）
- **基座端 owner**：本文档待审核后实施 P0/P1
- **Phase E 真正端到端验证**：依赖基座 P0-1 + Muse P0-2 完成

---

## 附录 A：验证脚本（Muse 端写完后可跑）

```bash
# 1. 启动 Muse APK
adb shell am start -n com.muse.app.debug/com.muse.app.MainActivity

# 2. 触发一次完整对话
adb shell input text "你好,我叫张三"
adb shell input keyevent KEYCODE_ENTER

# 3. 验证日志(应看到真模型响应,非 "Echo[1]: xxx")
adb logcat -s MuseApp:* FastPathBackend:* | grep -v "Echo\["

# 4. 验证杀进程 + 重启后记忆仍在
adb shell am force-stop com.muse.app.debug
adb shell am start -n com.muse.app.debug/com.muse.app.MainActivity
adb shell input text "我叫什么名字?"
adb shell input keyevent KEYCODE_ENTER
adb logcat -s FastPathBackend:* | grep "张三"
```

---

## 附录 B：基座架构图（修订版）

```
┌─────────────────────────────────────────────────────────────┐
│ Muse Android (Kotlin / Compose)                              │
│   ┌─────────────────────────────────────────────┐          │
│   │ MuseLocalProvider (implements LocalProvider)  │          │
│   │   ↓ JNI                                     │          │
│   │ llama.cpp (.so)                              │          │
│   │   ↓                                          │          │
│   │ Qwen3.8-27B-DFlash2 GGUF (1+ GB)            │          │
│   └─────────────────────────────────────────────┘          │
└─────────────────────────────────┬───────────────────────────┘
                                  │ JNA (HongyuanSDK JNI)
┌─────────────────────────────────▼───────────────────────────┐
│ GrandSource .so (libhongyuan-sdk.so)                        │
│   HongyuanSDK_HybridComplete ──→ HybridDispatcher.dispatch() │
│                                  ├─→ CacheProvider (mock)     │
│                                  ├─→ LocalProvider ← Muse 实现│
│                                  └─→ RemoteProvider → Online  │
└─────────────────────────────────────────────────────────────┘
```

**关键路径**：Muse 端实现 LocalProvider 接口 → 注册到基座 HybridDispatcher → FastPathBackend 调 `hybridComplete` → 基座自动路由到 LocalProvider → llama.cpp 推理。

**这就是 SPEC §10 的"三路推理路由"的真实落地**——不需要 Muse 端集成任何 HTTP 调用，也不需要 Muse 用户装 Ollama。
