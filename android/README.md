# Android 端 — Muse (灵犀)

纯 Android 原生实现。**不使用 Flutter / React Native / 任何跨平台框架**。

> **截至 2026-09-23**(Sprint 42 BYO 撤销后):
> - **M3.5**(2026-09-09 完成):生物认证 + lifecycle 锁定 — 默认 NOBIO 模式 + Settings 开关启用 BIO strict biometric + AppLifecycleObserver ON_STOP 30s grace period 自动 lock + ChatScreen 顶部 LockedCard 提示解锁 + BiometricGate.prompt 触发 BiometricPrompt。24/24 单元测试全过
> - **M4 双侧完成**(2026-09-09 云 + 2026-09-17 端):muse-cloud v40.7.0 + `:feature:sync` libsodium-jna + `:core:plugin/cloud` CloudConfig/CloudSyncManager/CloudAuditLog + GranularConsent 默认 off
> - **Sprint 27 Plugin SPI + Local RSI**(2026-09-16):`:core:plugin` 13 契约层文件 + 116 测试用例 + Ed25519 androidTest 真机验证
> - **Sprint 27 P0 + 27.7**(2026-09-17/18):`JnaHongyuanAutoTuneClient` + `JnaHongyuanCognitiveOrchestratorClient` + `JnaHongyuanPluginEntryClient` + 黄金契约 100%(77/77)+ 真 JNA 46/46
> - **Sprint 27.10+27.12+27.13**(2026-09-16):Cloud push 隐私优先 + SelfReflection + DecisionLog + AdjustmentPolicy
> - **Sprint 27.14+27.15**(2026-09-16):iOS CoreML LoRA cgo 骨架(同 commit 双 sprint,16 swift 文件 / 1862 行)
> - **Sprint 28.1 PluginManager**(2026-09-18):aar v45.32-sprint28.1 + PluginManager 单例 + RegisterExternal API
> - **Sprint 36-38+**(2026-09-21):Plugin SPI 10 callback + CapabilityDispatcher 抽象 + 双层 integrity 防御(emulator 10/10 PASS + JVM 243/243 + C-ABI 黄金契约 77/77)
> - **Sprint 39**(2026-09-22):生产 MuseHostApi(host_net 最后一公里)+ Release 打包链路(R8 + signingConfig);16 unit + R8 release 签名
> - **Sprint 40**(2026-09-22):PluginManager → PluginTaskDispatcher delegate wiring + 生产 keystore(`muse-release-production.jks` RSA 4096 至 2056)+ verify-release-store.ps1;5 unit + signingConfig
> - **Sprint 41 AI 模型设置页**(2026-09-23):`:core:local/LocalModelManager` + `:core:remote/ApiKeyStore`(AES-256-GCM Keystore)+ `:core:remote/PrivacySettingsStore`(DataStore ByoConfig)+ `MuseRemoteProvider` BYO 重写 + `:feature:settings/.../model/ModelSettingsScreen` + 接缝修复(ChatScreen drawer "设置" 改 `onOpenSettings` → SettingsScreen,原本误跳 Login)+ MuseApp 启动加载硬编码 `qwen3.8-1.5b-q4_k_m.gguf` 改 `localModelManager.resolveModelPath()` + ModelSettingsInstrumentedTest 7/7 PASS + 真后端 `https://115.191.42.13/` 全链路走通截图(`screenshots/sprint41-25..29.png`)
> - **Sprint 42 BYO 撤销 + Muse 透明代理 MuseCloud**(2026-09-23):owner 反馈"用户使用时无感知" + "为什么有 mock 业务";BYO 三个输入字段(BaseURL/模型名/API Key)完全删除;`MuseRemoteProvider` 占位调 `https://115.191.42.13/api/v1/chat/completions` 用 Bearer access_token(`MuseCloudTokenSource` 接口隔离 `:core:remote` ↔ `:feature:sync`);删除 ApiKeyStore + PrivacySettingsStore + 23 mockk case + mockk/mockwebserver/mockk-agent dep;emulator 真机截图(`screenshots/sprint42b-{01..03}.png`)
> - **Sprint 55 云端推理档整体退役**(2026-09-29):owner 决策 MuseCloud 不再绑定/转发 LLM;删 `:core:remote` 模块 + `MuseHybridDispatcher` remote 档 + `CloudPathBackend` / `InferencePath.CLOUD_PATH` + AI 模型页云端分区/云端开关 + `InferenceRequest.cloudEnabled` + PersonaEngine `switchTo(cloudEnabled)`;调度链简化 cache → local 两 provider,应用内不存在推理 HTTP 通道;MuseCloud 保留账号鉴权/cifr 同步/推送角色
>
> **累计**:20 module + 445 JVM + 55 instrumented = **500 测试 / 0 fail**;193M debug APK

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
| 基座 | `hongyuan-sdk.aar` **30 MB**(sha256 `59b7636d…91fa`) | **v45.32-sprint28.1**,78 C-ABI exports,内嵌 arm64-v8a 9.7M + x86_64 20.2M |
| JNA | 5.14.0 AAR | 来自 `E:/dev/downloads/jna-5.14.0.aar` |

## 目录结构（截至 2026-09-20,Sprint 25-28.1 全入库）

```
android/
├── settings.gradle.kts            # 顶层 root + 20 个 include(:app + 12 core + 7 feature)
├── build.gradle.kts               # 顶层（声明插件版本）
├── gradle.properties              # E 盘缓存配置
├── gradle/
│   ├── libs.versions.toml         # 集中版本管理
│   └── wrapper/                   # gradle-wrapper.jar + properties
├── gradlew / gradlew.bat          # wrapper 脚本
│
├── app/                           # 主应用(application 插件)
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── res/values/{themes,colors,strings}.xml
│       └── java/com/muse/app/
│           ├── MuseApp.kt         # @HiltAndroidApp
│           ├── MainActivity.kt    # 启动后调 HongyuanSDK.version()
│           ├── SmokeTestE2E.kt
│           ├── AppLifecycleObserver.kt
│           ├── ui/theme/          # Material 3 主题
│           └── ui/nav/            # Compose Navigation + Screen
│
├── core/
│   ├── hongyuan/                  # 基座 AAR + JNA 消费(v45.32-sprint28.1,7 JNA client + 4 instrumented test)
│   │   ├── libs/{hongyuan-sdk.aar, jna-5.14.0.aar, HONGYUAN_AAR_SHA256.txt}
│   │   └── src/main/java/com/hongyuan/sdk/
│   │       ├── HongyuanSDK.kt
│   │       └── v45/
│   │           ├── HongyuanV45Native.kt
│   │           ├── HongyuanV45Factory.kt
│   │           ├── JnaHongyuanAutoTuneClient.kt
│   │           ├── JnaHongyuanCognitiveOrchestratorClient.kt
│   │           ├── JnaHongyuanDualModelClient.kt
│   │           ├── JnaHongyuanDualModelExtrasClient.kt
│   │           ├── JnaHongyuanMemoryBackend.kt
│   │           ├── JnaHongyuanPluginEntryClient.kt
│   │           └── MemoryEntryJson.kt
│   ├── plugin/                    # Sprint 27.1 Plugin SPI 契约层(13 文件 + 116 测试用例 + Ed25519 androidTest)
│   │   └── src/main/java/com/muse/plugin/
│   │       ├── Capability.kt / InferenceCapability.kt / MemoryCapability.kt / ...
│   │       ├── HostAPI.kt
│   │       ├── PluginManifest.kt / PluginException.kt / VersionMatcher.kt
│   │       ├── cloud/{CloudConfig,CloudSyncManager,CloudAuditLog,GranularConsent}.kt
│   │       ├── rsi/{LocalRSIEngine,DecisionLog,AdjustmentPolicy,LoRA*}.kt
│   │       ├── loader/{PluginLoader,AndroidPluginLoader,InMemorySandbox}.kt
│   │       └── verify/{Ed25519Signer,VerifyUtil}.kt
│   ├── protocol/                  # 数据模型(M2 完成 + M4 扩 SyncRecord + Sprint 26 扩 5 data class)
│   │   └── src/main/kotlin/com/muse/protocol/
│   │       ├── Persona.kt / Session.kt / Message.kt / MemoryItem.kt / SyncRecord.kt / HybridResponse.kt
│   │       └── hongyuan/{HongyuanMemoryBackend, HongyuanDualModelClient, HongyuanHybridProvider}.kt
│   ├── memory/                    # Room + SQLCipher + PersonaX25519 + AppLifecycleLock + 3 DAO + 4 entity
│   ├── persona/                   # PersonaEngine + PersonaKeyStore + PersonaState + PersonaX25519
│   ├── inference/                 # Router + FastPathBackend + OrchestrationPathBackend + DualModelAdapter(云端档 2026-09-29 退役)
│   ├── llama/                     # Sprint 27 :core:llama v0.4.0 NDK 集成(muse_llama_jni.cpp + CMakeLists.txt)
│   ├── local/                     # MuseLocalProvider(Kotlin 层 Provider)
│   ├── cache/                     # 鸿元 HybridDispatcher cache Provider(记忆 Top-K 缓存)
│   ├── crypto/                    # M4.5-B Argon2id + BIP39 + SaaSKeyWrapper + Mnemonic + LoginService
│   └── designsystem/              # 13 个 Muse* Compose 组件(MuseButton/MuseCard/MuseChatBubble/MusePersonaCard/...)
│
└── feature/
    ├── chat/                      # ChatScreen + ChatViewModel + MessageBubble + navigation
    ├── persona/                   # PersonaScreen + PersonaViewModel + navigation
    ├── settings/                  # LoginScreen + MnemonicBackup/Restore + SettingsScreen + ViewModel + 33 测试
    ├── sync/                      # libsodium-jna X25519 + AES-GCM + Envelope + Hkdf + Keystore
    ├── contact/                   # 好友档案(豆包/文心/OpenAI + MLKit 估龄)
    ├── splash/                    # 紫青渐变 + Loading + 3s 后跳 Onboarding/Chat
    └── onboarding/                # 首次启动引导(3 步轮播 + 跳过 + 创建/恢复入口)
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
# 产出: app/build/outputs/apk/debug/app-debug.apk (~193 MB,2026-09-17 build)
```

### 安装到设备

```bash
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n com.muse.app.debug/com.muse.app.MainActivity
```

### M1 验证清单(2026-09-17 已验)

- [x] 启动应用 → 显示 "灵犀 Muse" 标题
- [x] 短暂 loading 后 → 显示 "基座 version: hongyuan-sdk-45.32-sprint28.1"
- [x] 显示 "M1 安卓骨架已就绪 ✓"
- [x] logcat 无 UnsatisfiedLinkError(`libhongyuan-sdk.so` v45.32-sprint28.1 + `libjnidispatch.so` JNA 5.14.0 加载成功)
- [x] APK 内确认三个 native libs 存在:`unzip -l app-debug.apk | grep lib/arm64-v8a`

## M1-M5 + Sprint 27+28.1 模块状态（截至 2026-09-20）

| 模块 | 当前状态 | 关键产物 |
|---|---|---|
| `app/` | ✅ | `@HiltAndroidApp MuseApp` + MainActivity + `SmokeTestE2E` + AppLifecycleObserver + Compose Navigation + 主题 |
| `core/hongyuan/` | ✅ Sprint 28.1 | AAR v45.32-sprint28.1 + 7 JNA client + 4 instrumented test(emulator 真 JNA 46/46)+ 黄金契约 77/77 |
| `core/plugin/` | ✅ Sprint 27.1-28.1 | 13 契约层文件 + 116 测试用例 + Ed25519 androidTest + PluginManager 单例 + RegisterExternal API |
| `core/protocol/` | ✅ M2 + Sprint 26 | 6 data class + 3 Hongyuan interface(70 字段/接口契约) |
| `core/memory/` | ✅ M2 + M3.5 | Room + SQLCipher + PersonaX25519 + AppLifecycleLock + 3 DAO + 4 entity + Keystore AES-256-GCM |
| `core/persona/` | ✅ M2 | PersonaEngine + PersonaKeyStore + PersonaState + PersonaX25519 |
| `core/inference/` | ✅ M2 + Sprint 26 G 项 | 两路路由(云端档 2026-09-29 退役)+ DualModelAdapter + FastPathBackend 集成 MuseLocalProvider |
| `core/llama/` | ✅ M2-Phase-F | llama.cpp v0.4.0 NDK + muse_llama_jni.cpp + CMakeLists.txt + MuseLlamaRuntime |
| `core/local/` | ✅ M2-Phase-F | MuseLocalProvider(Kotlin 层 Provider) |
| `core/cache/` | ✅ M | 鸿元 HybridDispatcher cache Provider(记忆 Top-K 缓存) |
| `core/crypto/` | ✅ M4.5-B | Argon2id + BIP39 + SaaSKeyWrapper + Mnemonic + LoginService + AuthSessionStore |
| `core/designsystem/` | ✅ M3 | 13 个 Muse* Compose 组件(MuseButton / MuseCard / MuseChatBubble / MusePersonaCard / MuseNeonGlow 等) |
| `feature/chat/` | ✅ M2-Phase-D | ChatScreen + ChatViewModel + MessageBubble + navigation |
| `feature/persona/` | ✅ M2-Phase-D | PersonaScreen + PersonaViewModel + navigation |
| `feature/settings/` | ✅ M3 + M4 + Sprint 27 P0 | LoginScreen + MnemonicBackup/Restore + SettingsScreen + ViewModel + 33 测试用例全过 |
| `feature/sync/` | ✅ M4 端 | libsodium-jna X25519 + AES-GCM + Envelope + Hkdf + Keystore + SyncArbiter + SyncScheduler |
| `feature/contact/` | ✅ M5 | 好友档案(豆包/文心/OpenAI + MLKit 估龄)+ ConsentDialog |
| `feature/splash/` | ✅ M1 | 紫青渐变 + Loading + 3s 后跳 Onboarding/Chat |
| `feature/onboarding/` | ✅ M1 | 首次启动引导(3 步轮播 + 跳过 + 创建/恢复入口) |

## Phase F 关键产物（llama.cpp v0.4.0 集成 — 2026-09-17 实测）

| 文件 | 大小 | 说明 |
|---|---|---|
| `libhongyuan-sdk.so`（APK 内） | arm64-v8a 9.7M / x86_64 20.2M | Sprint 28.1 aar 内嵌 |
| `libjnidispatch.so`（APK 内） | ~1 MB | JNA 5.14.0 native |
| `libmuse_llama.so`（APK 内） | **194 KB** | Muse 自己的 JNI 桥(4 个 JNI 函数) |
| `libllama.so` + `libllama-common.so` + `libggml-*.so`（APK 内） | ~120 MB 估算 | llama.cpp v0.4.0 + ggml CPU 后端(Sprint 25 估值,实测可能被 release 优化压缩) |
| **APK 大小（debug）** | **193 MB**(2026-09-17 build) | 内含 6 ARM64 ABI 变体 + libhongyuan-sdk + libmuse_llama + Compose 全套;release 优化(单 ABI + 符号 strip)可压到 ~70 MB |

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
- [x] `:app:assembleDebug` — BUILD SUCCESSFUL,APK **193 MB**(2026-09-17 build)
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
  2. 解析 filesDir/models/ 下的聊天模型(选中 > 默认 Qwen3.5-0.8B > 最大的 .gguf;
     语音包与 mmproj 投影器会被排除)
     ├─ 存在(>100MB) → museLocal.loadModel(...)  → 加载 ~508 MiB GGUF 到手机内存
     └─ 不存在 → logcat 警告"please push GGUF model to:<path>"
  3. logcat 状态:
     ├─ 成功:"✓ Model loaded — FastPathBackend will use local inference"
     └─ 失败:"✗ Model load failed — falls back to base hybridComplete"
```

## Phase F 用户验证步骤(真机/模拟器)

```bash
# 1. 装 APK
adb install -r app\build\outputs\apk\debug\app-debug.apk

# 2. 放模型到设备(三条路,任选其一)
#
# 2a. 应用内下载(推荐,2026-10 起可用)
#     设置 → AI 模型 → 下载推荐模型 → 选 "Qwen3.5-0.8B(默认 · 视觉兼容)"
#     直链:https://hf-mirror.com/unsloth/Qwen3.5-0.8B-GGUF/resolve/main/Qwen3.5-0.8B-Q4_K_M.gguf
#     视觉投影器(可选,198 MiB,与主模型同目录自动配对):
#     https://hf-mirror.com/lmstudio-community/Qwen3.5-0.8B-GGUF/resolve/main/mmproj-Qwen3.5-0.8B-BF16.gguf
#
# 2b. 从本机导入(设置 → AI 模型 → 选择文件,SAF,无需网络)
#
# 2c. adb 推送到 app 私有目录(models 在 context.filesDir 下,不是外部存储)
adb push "E:\ai_model\phone\Qwen3.5-0.8B-Q4_K_M.gguf" /data/local/tmp/
adb shell run-as com.muse.app.debug mkdir -p files/models
adb shell "cat /data/local/tmp/Qwen3.5-0.8B-Q4_K_M.gguf | run-as com.muse.app.debug sh -c 'cat > files/models/Qwen3.5-0.8B-Q4_K_M.gguf'"

# 3. 重启 app
adb shell am force-stop com.muse.app.debug
adb shell am start -n com.muse.app.debug/com.muse.app.MainActivity

# 4. 验证 llama.cpp 加载
adb logcat -d -s MuseApp:V -s muse_llama:V -s FastPathBackend:V

# 期望输出:
# I/MuseApp: onCreate: MuseApp start (Phase F: llama.cpp integration)
# I/MuseApp: MuseLocalProvider initialized
# I/MuseApp: Loading model: /data/data/com.muse.app.debug/files/models/Qwen3.5-0.8B-Q4_K_M.gguf (~533 MB)
# I/MuseApp: ✓ Model loaded — FastPathBackend will use local inference
```

---

## Sprint 27+28.1 状态（2026-09-16 → 2026-09-18）

| Sprint | 关键产物 | 验证 |
|---|---|---|
| **27 Plugin SPI + Local RSI** | `:core:plugin` 13 契约层文件(`MusePlugin` + 9 Capability + HostAPI + Ed25519) + LocalRSIEngine + PluginManager 单例 + RegisterExternal API | emulator 真 JNA 46/46 PASS + 黄金契约 100%(77/77)+ 116 测试用例 |
| **27.10+27.12+27.13 Cloud Sync** | `:core:plugin/cloud/` CloudConfig + CloudSyncManager + CloudAuditLog + GranularConsent(默认 off)+ SelfReflection ViewModel + DecisionLog + AdjustmentPolicy | 21+16+9 测试用例 + Settings UI Compose 集成 |
| **27.14+27.15 iOS CoreML LoRA** | `ios/MuseApp/MuseApp.swift`(43 行)+ `ios/MuseCore/{MuseCoreLoRA,MuseCoreRSI,MuseCorePlugin}` 12 文件 1303 行 + 3 测试套 516 行 | iOS 骨架入栈,`Package.swift` 占位,`xcodebuild` 未跑 |
| **27.7 PluginEntry** | `JnaHongyuanPluginEntryClient` + `RealJnaLoadTest` emulator 真 JNA + envelope 返回 `grandsource-default` | 4 instrumented + 7 unit test |
| **27 P0 AutoTune Scheduler** | `JnaHongyuanAutoTuneClient` + `JnaHongyuanCognitiveOrchestratorClient` + `RSISchedulerService` Hilt DI 注入 + 真 C-ABI 端到端 | 8 unit + 2 instrumented emulator PASS |
| **28.1 PluginManager** | aar v45.32-sprint28.1(sha256 `59b7636d…91fa`,78 C-ABI)+ PluginManager 单例 + RegisterExternal + envelope 字段 `type: builtin|external` | 9 unit test(default/external/concurrent)+ envelope test13 不退化 |

### Sprint 28.2+ 6 项遗留

1. Android dlopen 外部 plugin(Sprint 28.2)
2. Linux `plugin.Open` 实装(Sprint 28.2-28.3)
3. Darwin+Windows Loader(Sprint 28.3-28.4)
4. iOS embedded framework dlopen(Sprint 28.4-28.5)
5. `example_plugin` SDK 样例(Sprint 28.3)
6. 删 Deprecated 路径(Sprint 28.5)

详见 [`../CHANGELOG.md`](../CHANGELOG.md) §[Sprint 27-28.1] + [`../docs/Plugin-SPI-Architecture.md`](../docs/Plugin-SPI-Architecture.md)
