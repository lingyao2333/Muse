# Android 端 — Muse (灵犀)

纯 Android 原生实现。**不使用 Flutter / React Native / 任何跨平台框架**。

> **M3.5 状态**(2026-09-09 完成):生物认证 + lifecycle 锁定 — 默认 NOBIO 模式 + Settings 开关启用 BIO strict biometric + AppLifecycleObserver ON_STOP 30s grace period 自动 lock + ChatScreen 顶部 LockedCard 提示解锁 + BiometricGate.prompt 触发 BiometricPrompt。**24/24 单元测试全过**(原 M3 17 + M3.5 新增 7)。详见 [`../CHANGELOG.md`](../CHANGELOG.md) §[M3.5]。

## 技术栈（实际锁定）

| 组件 | 版本 | 备注 |
|---|---|---|
| AGP | 8.7.3 | compileSdk 35 |
| Kotlin | 2.0.21 | K2 编译器（默认） |
| Compose Compiler | 随 Kotlin 捆绑 | `org.jetbrains.kotlin.plugin.compose` |
| Compose BOM | 2024.12.01 | M3 |
| Hilt | 2.52 | K2 兼容最低 |
| KSP | 2.0.21-1.0.27 | 必须与 Kotlin 版本对齐 |
| Gradle | 8.10 | wrapper 自动下载（腾讯镜像） |
| Java | 17 | Temurin |
| compileSdk | 35 | AGP 8.7 默认 |
| minSdk | 26 | Android 8.0+ |
| targetSdk | 35 | 与 compileSdk 对齐 |
| 基座 | `hongyuan-sdk.aar` 4.39 MB | 来自 `../GrandSource/dist/` |
| JNA | 5.14.0 AAR | 来自 `E:/dev/downloads/jna-5.14.0.aar` |

## 目录结构（实际）

```
android/
├── settings.gradle.kts            # 顶层 root + 9 个 include
├── build.gradle.kts               # 顶层（声明插件版本）
├── gradle.properties              # E 盘缓存配置
├── gradle/
│   ├── libs.versions.toml         # 集中版本管理
│   └── wrapper/                   # gradle-wrapper.jar + properties
├── gradlew / gradlew.bat          # wrapper 脚本
│
├── app/                           # 主应用(application 插件)
│   ├── build.gradle.kts
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── res/values/{themes,colors,strings}.xml
│       └── java/com/muse/app/
│           ├── MuseApp.kt         # @HiltAndroidApp
│           ├── MainActivity.kt    # 启动后调 HongyuanSDK.version()
│           └── ui/theme/          # Material 3 主题
│
├── core/
│   ├── hongyuan/                  # 基座 AAR + JNA 消费
│   │   ├── libs/{hongyuan-sdk.aar, jna-5.14.0.aar}
│   │   └── src/main/java/com/hongyuan/sdk/HongyuanSDK.kt
│   ├── protocol/                  # 数据模型(Phase B 准备好,已实装)
│   │   └── src/main/kotlin/com/muse/protocol/
│   │       ├── Persona.kt
│   │       ├── Session.kt
│   │       ├── Message.kt
│   │       ├── MemoryItem.kt
│   │       └── SyncRecord.kt
│   ├── memory/                    # 占位 — Phase B 填实
│   ├── persona/                   # 占位 — Phase C 填实
│   └── inference/                 # 占位 — Phase C 填实
│
└── feature/
    ├── chat/                      # 占位 — Phase D 填实
    ├── persona/                   # 占位 — Phase D 填实
    └── settings/                  # 占位 — Phase D 填实
```

## 构建与运行

### 前置条件（E 盘环境，已验证）

```bash
# Java 17
JAVA_HOME=E:\dev\jdk-17

# Android SDK 35
ANDROID_HOME=E:\dev\android-sdk

# Gradle 用户缓存（防止 C 盘膨胀）
GRADLE_USER_HOME=E:\dev\.gradle-home
ANDROID_USER_HOME=E:\dev\.android
```

### 构建 Debug APK

```bash
cd E:\mm-project\ai-project\Muse\android
export JAVA_HOME=E:\dev\jdk-17
export PATH=$JAVA_HOME\bin:$PATH
export GRADLE_USER_HOME=E:\dev\.gradle-home
export ANDROID_HOME=E:\dev\android-sdk
export ANDROID_USER_HOME=E:\dev\.android

./gradlew.bat :app:assembleDebug
# 产出: app/build/outputs/apk/debug/app-debug.apk (~28 MB)
```

### 安装到设备

```bash
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n com.muse.app.debug/com.muse.app.MainActivity
```

### M1 验证清单

- [ ] 启动应用 → 显示 "灵犀 Muse" 标题
- [ ] 短暂 loading 后 → 显示 "基座 version: hongyuan-sdk-40.2.0"
- [ ] 显示 "M1 安卓骨架已就绪 ✓"
- [ ] logcat 无 UnsatisfiedLinkError（libhongyuan-sdk.so + libjnidispatch.so 加载成功）
- [ ] APK 内确认三个 native libs 存在：`unzip -l app-debug.apk | grep lib/arm64-v8a`

## M1 + M2-Phase-B 已实装 + 待办

| 模块 | M1 状态 | M2 Phase B | M2 Phase C | M2 Phase D | **M2 Phase F (llama.cpp 集成)** | 下一步 |
|---|---|---|---|---|---|---|
| `app/` | ✅ Compose 壳 + Hilt + 显示 version | ✅ 启动屏 v2 + ViewModel + 注入 Repository | ✅ 启动屏 v3 + 人格切换 + 路由演示 | ✅ **启动屏 v4 + Navigation 双 Tab (Chat / Personas)** | ✅ **集成 MuseLocalProvider(优先本地推理)** | Phase F 11 MuseApp.onCreate 启动 llama |
| `core/hongyuan/` | ✅ 接 AAR + JNA 直连 | (无变化) | (无变化) | (无变化) | (无变化) | M2 Phase E 接基座 HybridComplete 重编 |
| `core/protocol/` | ✅ 5 个 data class | (无变化) | (无变化) | (无变化) | (无变化) | (M2 完成) |
| `core/memory/` | ⏳ 占位 | ✅ **Room + SQLCipher + Repository 实装** | (无变化) | (无变化) | (无变化) | M3 ✅ **Keystore AES-256-GCM + EncryptedFile + SecureRandom 32 字节**(彻底消除 hard-coded FALLBACK_PASSPHRASE) |
| `core/persona/` | ⏳ 占位 | (无变化) | ✅ **PersonaEngine + PersonaState 实装** | (无变化) | (无变化) | (M2 完成) |
| `core/inference/` | ⏳ 占位 | (无变化) | ✅ **三路路由 + Backend 接口 + Router 实装** | (无变化) | ✅ **FastPathBackend 集成 MuseLocalProvider** | (M2 完成) |
| **`core/llama/`** | ❌ 无 | ❌ 无 | ❌ 无 | ❌ 无 | ✅ **llama.cpp v0.4.0 NDK 集成 + MuseLlamaRuntime JNI 桥** | Phase F 11 模型下载 |
| **`core/local/`** | ❌ 无 | ❌ 无 | ❌ 无 | ❌ 无 | ✅ **MuseLocalProvider (Kotlin 层 Provider)** | (M2 完成) |
| `feature/chat/` | ⏳ 占位 | (无变化) | (无变化) | ✅ **ChatViewModel + ChatScreen + MessageBubble 实装** | (无变化) | Phase E 接真模型流式 |
| `feature/persona/` | ⏳ 占位 | (无变化) | (无变化) | ✅ **PersonaViewModel + PersonaScreen 实装** | (无变化) | Phase D+ 加 DataStore 持久化"上次活跃 persona" |
| `feature/settings/` | ⏳ 占位 | (无变化) | (无变化) | ✅ **SettingsViewModel + SettingsScreen 占位实装** | (无变化) | M3 加 Keystore 重置 / M4 加云端同步开关 |

## Phase F 关键产物（llama.cpp v0.4.0 集成）

| 文件 | 大小 | 说明 |
|---|---|---|
| `libllama.so`（APK 内） | **44.7 MB** | llama.cpp v0.4.0 主库 |
| `libllama-common.so`（APK 内） | **74.3 MB** | llama.cpp 公共库 |
| `libggml-base.so`（APK 内） | 6.7 MB | ggml 基础 |
| `libggml-cpu-*.so`（APK 内） | 6.5 MB × 6 | ARM64 各 ABI 变体 |
| `libmuse_llama.so`（APK 内） | **194 KB** | Muse 自己的 JNI 桥（4 个 JNI 函数） |
| **APK 大小（debug）** | **220 MB** | 6 个 ARM64 CPU ABI 变体是主要体积；release 优化（单 ABI + 符号 strip）可压到 ~70 MB |

## 平台集成（Phase 后续）

- Accessibility Service（自动化 / 跨应用操作，M3+）
- Shizuku（特权 API，M3+）
- ~~llama.cpp Android（本地推理，Phase E）~~ → **Phase F 完成**(llama.cpp v0.4.0 + MuseLocalProvider + FastPathBackend 集成)
- WorkManager + Foreground Service（人格培育后台任务，M3+）
- BiometricPrompt（解锁隐私人格，**M3 框架就位,M3.5+ 强制**）

## 隐私

- ✅ **API Key 与模型权重使用 Android Keystore 加密存储（M3 完成）**
  - `DatabaseKeyProvider` 不再用 hard-coded FALLBACK_PASSPHRASE
  - SQLCipher 32 字节主密钥由 `SecureRandom.nextBytes(32)` 首次启动生成,经 Android Keystore AES-256-GCM 包装,持久化到 `filesDir/keystore/wrapped_passphrase_v1.bin`(EncryptedFile 加密)
  - 主密钥仅驻留内存,`lock()` 时 `fill(0)` 清零
- ✅ **M3 隐私硬约束**:`USE_BIOMETRIC` 权限 + `dataExtractionRules` + `fullBackupContent` 全 exclude database/file/sharedpref/external 域
- `private` 人格数据不写明文 SharedPreferences / DataStore
- 任何上传/同步前由 `code-reviewer` 隐私审查

## M3 验证清单

- [x] `:core:memory:testDebugUnitTest --tests "com.muse.memory.crypto.KeyManagerTest"` — **7/7 PASS** (1.7s)
- [x] `:app:assembleDebug` — BUILD SUCCESSFUL,APK 218 MB
- [x] APK 20 个 dex 文件 `grep -iE "muse-phase-B-hardcoded|hardcoded-key-2026|FALLBACK_PASSPHRASE|muse-hardcoded"` — **零命中**
- [x] APK 内 M3 类(`AndroidKeystoreWrapper` / `DatabaseKeyManager` / `SecureFileStore`) + KeyProviderModule Hilt 工厂已嵌入
- [x] 资源 `res/xml/data_extraction_rules.xml` + `res/xml/backup_rules.xml` 已打包
- [ ] 真机/模拟器 `hexdump filesDir/muse.db | head -c 1024 | grep -c "select\|insert\|user"` == 0(SQLCipher 密文验证 — 需真机部署)

## 已知风险（继承自 GrandSource）

- JNA 5.14.0 在 Android 15 16KB page size 下有兼容问题（jna#1618），升级 5.15+ 待排期
- Hilt + K2 首次构建慢（KSP 处理 2-5 分钟），后续增量快

---

## Phase F 启动流程（MuseApp.onCreate 实际逻辑）

```
onCreate()
  ↓
Hilt 注入 MuseLocalProvider 单例
  ↓
异步线程(IO Dispatcher):
  1. museLocal.init()
     ├─ ggml_backend_load_all()      ← NDK r26 编译的 ggml CPU 后端
     ├─ llama_backend_init()           ← llama.cpp 全局初始化
     └─ 设置 log handler(由 NDK 输出到 logcat MuseApp tag)
  2. 检查 filesDir/models/dflash2-qwen38-27b-Q4_K_M.gguf
     ├─ 存在(>100MB) → museLocal.loadModel(...)  → 加载 1.1 GB GGUF 到手机内存
     └─ 不存在 → logcat 警告"please push GGUF model to:<path>"
  3. logcat 状态:
     ├─ 成功:"✓ Model loaded — FastPathBackend will use local inference"
     └─ 失败:"✗ Model load failed — falls back to base hybridComplete"
```

## Phase F 用户验证步骤(真机/模拟器)

```bash
# 1. 装 APK
adb install -r app\build\outputs\apk\debug\app-debug.apk

# 2. 推模型到设备(1.1 GB;Phase F 推荐 dflash2-qwen38-27b-Q4_K_M)
adb push "E:\ai_model\phone\dflash2-qwen38-27b-Q4_K_M.gguf" \
    /sdcard/Android/data/com.muse.app.debug/files/models/

# 或者手拷(模拟器):
adb shell mkdir -p /sdcard/Android/data/com.muse.app.debug/files/models/
adb push "E:\ai_model\phone\dflash2-qwen38-27b-Q4_K_M.gguf" \
    /sdcard/Android/data/com.muse.app.debug/files/models/

# 3. 重启 app
adb shell am force-stop com.muse.app.debug
adb shell am start -n com.muse.app.debug/com.muse.app.MainActivity

# 4. 验证 llama.cpp 加载
adb logcat -d -s MuseApp:V -s muse_llama:V -s FastPathBackend:V

# 期望输出:
# I/MuseApp: onCreate: MuseApp start (Phase F: llama.cpp integration)
# I/MuseApp: MuseLocalProvider initialized
# I/MuseApp: Loading model: /data/data/com.muse.app.debug/files/models/dflash2-qwen38-27b-Q4_K_M.gguf (1091 MB)
# I/MuseApp: ✓ Model loaded — FastPathBackend will use local inference
```
