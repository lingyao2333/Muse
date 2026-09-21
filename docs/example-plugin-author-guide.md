# example_plugin Plugin 作者指南

> **版本**: v1.0 (Sprint 29+, 2026-09-20)
> **目的**: 帮 plugin 作者快速理解 `android/example-plugin/` 模块的设计意图 + Sprint 30+ emulator round-trip 验证路径
> **配套文档**:
> - [`Plugin-SPI-Protocol-Spec.md`](./Plugin-SPI-Protocol-Spec.md) — 完整 C-ABI 契约 + JSON schemas
> - [`Plugin-SPI-Architecture.md`](./Plugin-SPI-Architecture.md) — 5 平台 Loader 架构

---

## 目录

- [0. 这是什么](#0-这是什么)
- [1. 目录结构](#1-目录结构)
- [2. C-ABI 6 符号速查](#2-c-abi-6-符号速查)
- [3. 本地构建验证](#3-本地构建验证)
- [4. emulator round-trip 验证 (Sprint 30+)](#4-emulator-round-trip-验证-sprint-30)
- [5. 如何基于 example_plugin 写你自己的 plugin](#5-如何基于-example_plugin-写你自己的-plugin)
- [6. 常见问题](#6-常见问题)

---

## 0. 这是什么

`android/example-plugin/` 是 Muse 项目内嵌的 **参考 plugin + test fixture**:

- **参考实现** — 给 plugin 作者看「Muse 期望的 C-ABI 长什么样」的最小可工作样例
- **test fixture** — 让 Muse 端 `:core:plugin` 测试可以 dlopen 真实 `.so` 而非 mock

构建产物: `libexample_plugin.so`(arm64-v8a + x86_64 双 ABI,~7KB stripped)

---

## 1. 目录结构

```
android/example-plugin/
├── build.gradle.kts                       # CMake externalNativeBuild 配置
├── consumer-rules.pro
├── src/
│   ├── main/
│   │   ├── AndroidManifest.xml            # 空 manifest(declare namespace 已足够)
│   │   ├── cpp/
│   │   │   ├── CMakeLists.txt             # shared lib + visibility 配置
│   │   │   ├── example_plugin.cpp         # 6 个 C-ABI 符号实现
│   │   │   └── exports.map                # linker version-script
│   │   └── java/com/muse/exampleplugin/
│   │       ├── PluginSPI.kt               # JNA interface 声明 6 C-ABI 符号(Sprint 29+)
│   │       └── PluginElfVerifier.kt       # 纯 JVM ELF 解析器(Sprint 29+)
│   └── androidTest/java/.../
│       └── ExamplePluginDlopenTest.kt     # instrumented test(Sprint 28.9+)
└── src/test/java/.../
    └── Sprint29ElfVerifierTest.kt         # unit test(纯 JVM,验证 ELF 结构)
```

---

## 2. C-ABI 6 符号速查

完整 schema 见 [`Plugin-SPI-Protocol-Spec.md §2`](./Plugin-SPI-Protocol-Spec.md#2-c-abi-函数参考)。

| 符号 | 签名 | 必须返回 |
|---|---|---|
| `muse_plugin_entry` | `void* muse_plugin_entry(void)` | opaque plugin handle(非 NULL) |
| `Plugin_Manifest` | `const char* Plugin_Manifest(void* handle)` | 静态字符串(JSON manifest) |
| `Plugin_Capabilities` | `const char* Plugin_Capabilities(void* handle)` | 静态字符串(JSON array) |
| `Plugin_Init` | `int Plugin_Init(void* handle, void* host_api_handle)` | 0 = 成功 |
| `Plugin_Shutdown` | `int Plugin_Shutdown(void* handle)` | 0 = 成功 |
| `Capability_Invoke` | `const char* Capability_Invoke(void*, const char* cap_name, const char* input_json)` | output JSON,或 NULL |

**关键**:
- 字符串用 **UTF-8 编码**(JNI/JNA 默认)
- 返回的字符串由 JNA/Pointer 自动 copy,plugin **不要 free**
- `void*` opaque handle 是 plugin 内部状态指针(Muse 不会解引用)

---

## 3. 本地构建验证

### 3.1 编译(arm64-v8a + x86_64 双 ABI)

```bash
cd android
./gradlew :example-plugin:assembleDebug
```

产物路径:
```
build/intermediates/cxx/Release/5l3t5c2e/obj/arm64-v8a/libexample_plugin.so
build/intermediates/cxx/Release/5l3t5c2e/obj/x86_64/libexample_plugin.so
```

### 3.2 验证 6 个符号已导出(llvm-readelf)

```bash
$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-readelf.exe \
    --dyn-syms \
    android/example-plugin/build/intermediates/cxx/Release/5l3t5c2e/obj/arm64-v8a/libexample_plugin.so
```

期望输出(arm64-v8a):
```
7: 0000000000001f20    48 FUNC    GLOBAL DEFAULT    13 muse_plugin_entry
8: 0000000000001f50    52 FUNC    GLOBAL DEFAULT    13 Plugin_Manifest
9: 0000000000001f84    52 FUNC    GLOBAL DEFAULT    13 Plugin_Capabilities
10: 0000000000001fb8   160 FUNC    GLOBAL DEFAULT    13 Plugin_Init
11: 0000000000002058    84 FUNC    GLOBAL DEFAULT    13 Plugin_Shutdown
12: 00000000000020ac   300 FUNC    GLOBAL DEFAULT    13 Capability_Invoke
13: 00000000000021d8    52 FUNC    GLOBAL DEFAULT    13 JNI_OnLoad
```

### 3.3 JVM unit test 验证 ELF 结构

```bash
./gradlew :example-plugin:testDebugUnitTest
```

`Sprint29ElfVerifierTest` 验证:
- ELF magic + ELF64 + little-endian
- `.dynsym` section 含 6 个 C-ABI 符号 + `JNI_OnLoad`
- 所有 6 个符号 visibility = `STB_GLOBAL`(st_info & 0x3 == 1)
- `e_type = ET_DYN`(shared object)

---

## 4. emulator round-trip 验证 (Sprint 30+)

emulator 上验证完整 dlopen + 6 符号 round-trip:

```bash
# 启动 emulator(Android Studio AVD 或 mcp android-emulator plugin)
$ANDROID_HOME/emulator/emulator.exe -avd Pixel_6_API_34 -no-snapshot-load

# 构建 instrumented test apk(.so 自动装入 apk jniLibs/)
./gradlew :example-plugin:assembleDebugAndroidTest
# 产物:build/outputs/apk/androidTest/debug/example-plugin-debug-androidTest.apk

# 安装到 emulator(已包含 arm64-v8a + x86_64 .so)
adb install -r android/example-plugin/build/outputs/apk/androidTest/debug/example-plugin-debug-androidTest.apk

# 跑 instrumented test(4 个 test case 覆盖核心契约)
adb shell am instrument -w \
    -e class com.muse.exampleplugin.RoundTripInstrumentedTest \
    com.muse.exampleplugin.test/androidx.test.runner.AndroidJUnitRunner
```

### 4.1 验证项(Sprint 30+)

| 测试 | 验证 |
|---|---|
| `system_loadLibrary_does_not_throw` | Android Runtime dlopen example_plugin.so 成功 |
| `lib_so_file_exists_in_native_lib_dir` | .so 在 apk nativeLibraryDir(装入验证) |
| `lib_so_size_reasonable` | .so 大小 > 5KB < 1MB(避免空文件) |
| `lib_so_contains_all_6_cabi_symbols` | ELF .dynsym 含 6 C-ABI 符号 + JNI_OnLoad |

### 4.2 Sprint 31+ 扩展:JNA Native.load 调 6 C-ABI symbol

Sprint 30+ 当前限制:`androidTestImplementation` 加 JNA aar 路径在 AGP 8.x 处理不一致
(Sprint 30+ 调试发现:`fileTree("libs") { include("*.aar") }` + `*.jar` 转换都失败)。
Sprint 31+ 实装方法:在 :example-plugin 显式加 JNA 5.14.0 依赖,实现完整 round-trip:

```kotlin
val lib: PluginSPI = Native.load("example_plugin", PluginSPI::class.java)
val handle: Pointer = lib.muse_plugin_entry()
val manifest: String = lib.Plugin_Manifest(handle)
check(manifest!!.contains("\"name\":\"example-plugin\""))
val initRc: Int = lib.Plugin_Init(handle, Pointer.NULL)
assertEquals(0, initRc)
val inferOut: String? = lib.Capability_Invoke(handle, "infer", "{\"id\":\"r1\"}")
check(inferOut!!.contains("example-plugin echo"))
```

PluginSPI.kt 当前用 stub `Any` 类型(避免 Sprint 30+ JNA dep 编译错);
Sprint 31+ 实装时替换为:
```kotlin
import com.sun.jna.Library
import com.sun.jna.Pointer
interface PluginSPI : Library {
    fun muse_plugin_entry(): Pointer
    fun Plugin_Manifest(handle: Pointer?): String?
    // ...
}
```

---

## 5. 如何基于 example_plugin 写你自己的 plugin

### 5.1 最小步骤

1. **复制目录骨架** — 拷贝 `android/example-plugin/` 到你的项目
2. **改 `example_plugin.cpp`** — 实现你的业务逻辑:
   - `muse_plugin_entry`:返回你 plugin 的 state 指针
   - `Plugin_Manifest`:返回你的 plugin manifest JSON
   - `Plugin_Capabilities`:返回你声明的 capability 名数组
   - `Capability_Invoke`:实现你的 capability dispatch
3. **改 `exports.map`** — 6 个 C-ABI 符号必须保持名字不变(Muse 端反射式 resolve)
4. **改 `build.gradle.kts`** — 镜像 example-plugin 的 NDK + CMake 配置
5. **签名** — 用 Ed25519 私钥签名你的 `.so`:
   ```bash
   ./sign_artifact.sh libyourplugin.so  # per docs/Plugin-SPI-Protocol-Spec.md §5.4
   ```
6. **发布** — 写 `manifest.json` 描述你的 plugin,Muse 通过 `AndroidPluginLoader` 加载

### 5.2 Capability_Invoke dispatch 模板

```cpp
const char* Capability_Invoke(void* handle, const char* cap_name, const char* input_json) {
    if (!handle || !cap_name) return nullptr;

    if (strcmp(cap_name, "infer") == 0) {
        // 1. 解析 input_json(JSON parse,用 cJSON / nlohmann::json 等)
        // 2. 准备 inference 输入
        // 3. 调你的模型 / SDK
        // 4. 序列化 output JSON 并返回
        // 5. 若需要 Muse 安全存储,调 host_secure_store
        // 6. 若需要打日志,调 host_log
        return "{\"id\":\"...\",\"model\":\"...\",\"content\":\"...\"}";
    }
    // ... 其他 capability
    return nullptr;
}
```

### 5.3 调 Muse HostAPI(双向通信)

plugin 可调 `host_log` / `host_secure_store` / `host_net` 等:

```cpp
// Plugin_Init 时 Muse 给你 host_handle
int Plugin_Init(void* handle, void* host_api_handle) {
    // 缓存 host_handle 用于后续 callback
    g_state.host_handle = host_api_handle;

    // 调 host_log 记录初始化
    host_log(g_state.host_handle, 1 /*INFO*/,
             "Plugin initialized", 17,
             0, nullptr, nullptr, nullptr, nullptr);
    return 0;
}
```

完整 HostAPI C-ABI 见 [`Plugin-SPI-Protocol-Spec.md §3`](./Plugin-SPI-Protocol-Spec.md#3-hostapi-callback-参考)。

---

## 6. 常见问题

### 6.1 `--export-all-symbols` 链接失败

**症状**:
```
ld.lld: error: unknown argument '--export-all-symbols'
```

**原因**: Android NDK r26 用 `lld` linker,不支持 GNU ld 的 `--export-all-symbols`。

**修复**: 用 `--version-script=exports.map` 显式声明导出符号(见 example-plugin 的 CMakeLists.txt)。

### 6.2 emulator 上 System.loadLibrary 失败

**症状**:
```
java.lang.UnsatisfiedLinkError: dlopen failed: library "example_plugin" not found
```

**原因**: .so 没装到 emulator 的 `/data/app/.../lib/` 目录。

**修复**:
- 确认 `:example-plugin:assembleDebug` 成功(产物在 `merged_native_libs/.../out/lib/<abi>/`)
- 确认 instrumented test apk 包含 `.so`:
  ```bash
  unzip -l app-debug-androidTest.apk | grep example_plugin
  ```
- 确认 `AndroidManifest.xml` 有 `<uses-sdk android:minSdkVersion="33"/>`(Sprint 28.9+)

### 6.3 反射式 dlopen 找不到符号

**症状**: `dlopen` 成功但 `Capability_Invoke` 返 NULL / Plugin_Manifest JSON parse 失败。

**排查步骤**:
1. `llvm-readelf --dyn-syms libexample_plugin.so` 验证 6 符号可见
2. 检查 `visibility=DEFAULT`(默认导出),不是 `visibility=HIDDEN`
3. 检查 `C_VISIBILITY_PRESET default` + `CXX_VISIBILITY_PRESET default`(见 CMakeLists.txt)
4. 如果用 `extern "C"` 包裹 C++ 函数,确认无 name mangling
5. Android JNA 反射查符号 vs Linux dlopen:Android 用 `dlsym(handle, "name")` 直接匹配

---

## 维护

| Sprint | 内容 |
|---|---|
| 28.9+ | 初版 — 6 C-ABI stub 实现 + NDK build |
| 29+ | 本指南 + ELF verifier + PluginSPI.kt JNA interface |
| 30+ (TODO) | emulator instrumented round-trip(JNI 调用全部 6 符号 + 验证返回值) |
| 30+ (TODO) | plugin→Muse callback(example_plugin 调 host_log / secureStore / net) |

变更请同步更新 [`Plugin-SPI-Protocol-Spec.md`](./Plugin-SPI-Protocol-Spec.md)(如果改 C-ABI 契约)。