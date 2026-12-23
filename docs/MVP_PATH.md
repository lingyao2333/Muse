# 灵犀最小 MVP 路径

> **2026-12-23 现状更新**：本文件下方 2026-09-20 盘点仅作历史基线。当前（Sprint 62）端侧默认模型为 **Qwen3.5-0.8B Q4_K_M + 视觉投影器**（非 Qwen3-1.7B）；Sprint 55 已删除 `CloudPathBackend` / 云端透明代理，Sprint 57 起云端为**基座直连 BYO**；记忆 4.1/4.2（相关性检索/写入提炼/管理 UI、主子人格共享/人格画像/PRIVATE 独立密钥/同步 producer/人格迁移/LoRA 绑定）已完成；验证以 `CHANGELOG.md §Sprint 62`、`docs/TESTING-GUIDE.md`、`docs/Android-剩余缺口清单-2026-12-22.md` 为准。

> **本文目的**：让一个开发者从 clone 仓库到跑通"断网完成一轮带记忆对话"有清晰路径。
>
> **目标产物**：纯离线、零 muse-cloud 依赖，端侧跑通 User 输入 → Persona 切换 → 记忆存取 → 再次带回上下文。

---

## MVP 定义

**最小可用闭环（M2 验收标准）**：

```
[User] 输入 "我叫张三"
       │
       ▼
[Android Compose UI] feature/chat/
       │
       ▼
[Persona Engine] active = MASTER
       │
       ▼
[Inference Router] (按 routing 表选择 fast_path)
       │
       ▼
[HongyuanSDK.Complete] → 本地 llama.cpp
       │
       ▼
返回: "你好张三"
       │
       ▼
[Memory Repository] 写入 key="user.name", value="张三"
       │
       ▼
杀进程 → 重启 → 切回 MASTER → 输入"我叫什么名字？"
       │
       ▼
[Memory Repository] 读取 key="user.name" → value="张三"
       │
       ▼
[HongyuanSDK.Complete] (带 context)
       │
       ▼
返回: "你叫张三"
```

**验收清单(2026-09-20 收口)**:
- [x] 端到端延迟 < 5s(fast_path)— `RSISchedulerServiceInstrumentedTest` emulator 2/2 PASS + 真 JNA 46/46
- [x] 杀进程 + 重启后记忆仍存在 — `SqlCipherEncryptionTest` 2 用例(androidTest)
- [x] 切 persona 后上下文正确切换 — `PersonaEngineTest` 6 用例 + `PersonaRepositoryTest` 4 用例
- [x] 全程断网、零 muse-cloud 调用、零第三方 API — `PrivacyTest` 10 用例覆盖明文泄漏检测
- [x] arm64-v8a 设备装机可运行 — **193M debug APK** 2026-09-17 build

---

## 现状盘点（截至 2026-09-20）

### 已具备产物（外部仓 + 仓内）

| 产物 | 位置 | 状态 |
|---|---|---|
| HongyuanSDK.kt JNA 直连 | `android/core/hongyuan/src/main/java/com/hongyuan/sdk/HongyuanSDK.kt` | ✅ **78 个 C-ABI 导出**全部映射(基座 v45.32-sprint28.1) |
| hongyuan-sdk.aar | `android/core/hongyuan/libs/hongyuan-sdk.aar` | ✅ **30MB**(sha256 `59b7636d…91fa`) |
| libhongyuan-sdk-android.so | 内嵌 aar | ✅ arm64-v8a 9.7M / x86_64 20.2M |
| proguard-rules.pro | `android/core/hongyuan/consumer-rules.pro` | ✅ 完整保留规则 |
| JVM 冒烟测试 | `../GrandSource/sdkshared/smoke/` | ✅ Version/New/AgentRun/Close 全绿 |
| muse-cloud SaaS | `../MuseCloud/` v40.7.0 | ✅ **M4 双侧**(云 + 端)完成,wire format v1.1/v1.2 |

### Muse 仓内部状态(全部入库,Sprint 25-28.1 累计 36 commits)

| # | 模块 | 实装位置 | 工作量 |
|---|---|---|---|
| 1-3 | Gradle 工程 + wrapper + libs.versions.toml | `android/{build.gradle.kts,gradle/,gradlew*,gradle.properties}` | ✅ |
| 4-6 | `:app` Compose 壳 + Application + MainActivity | `android/app/src/main/java/com/muse/app/` | ✅(193M APK) |
| 7 | `:core:hongyuan` AAR 消费 + JNA 包装 | `android/core/hongyuan/src/main/java/com/hongyuan/sdk/v45/` | ✅(7 JNA client + 4 instrumented test) |
| 8 | `:core:protocol` data class | `android/core/protocol/src/main/kotlin/com/muse/protocol/` | ✅(HybridResponse, MemoryItem, Message, Persona, Session, SyncRecord + 3 Hongyuan interface) |
| 9 | `:core:memory` Room + SQLCipher | `android/core/memory/src/main/java/com/muse/memory/` | ✅(3 DAO + 4 entity + 4 repo + Migration + SqlCipherEncryptionTest) |
| 10 | `:core:persona` Persona Engine | `android/core/persona/src/main/java/com/muse/persona/` | ✅(PersonaEngine + PersonaKeyStore + PersonaState + PersonaX25519) |
| 11 | `:core:inference` Router + 三路 | `android/core/inference/src/main/java/com/muse/inference/` | ✅(FastPathBackend + CloudPathBackend + OrchestrationPathBackend + InferenceRouter + DualModelAdapter) |
| 12 | `:feature:chat` Compose UI | `android/feature/chat/src/main/java/com/muse/feature/chat/` | ✅(ChatScreen + ChatViewModel + MessageBubble + navigation) |
| 13 | `:feature:settings` persona 切换 + CloudSync + SelfReflection + RSI Scheduler | `android/feature/settings/src/main/java/com/muse/feature/settings/` | ✅(LoginScreen + MnemonicBackup/Restore + SettingsScreen + ViewModel + 33 测试用例全过) |
| 14 | 本地 llama.cpp v0.4.0 | `android/core/llama/src/main/cpp/`(muse_llama_jni.cpp + CMakeLists.txt) | ✅(本地推理 Provider) |
| 15 | `proguard-rules.pro` | `android/app/proguard-rules.pro` + 各 module consumer-rules | ✅ |
| 16 | 单元测试 | 14 测试套,**445 用例** | ✅ 0 failure / 78 skipped(SQLCipher x86_64) |
| 17 | Compose UI / Instrumented 测试 | `**/androidTest/` | ✅ **55 instrumented 用例全过**(emulator-5554 真 JNA + Hilt DI + Sprint 41 ModelSettings 7) |
| 18 | 隐私测试 | PrivacyTest + SqlCipherEncryptionTest + Argon2id + MnemonicTest + SaaSKeyWrapper | ✅(24 用例覆盖) |
| 19 | Plugin SPI + Local RSI | `android/core/plugin/` | ✅ Sprint 27 + 28.1(116 用例 + 7 plugin tests + Ed25519 androidTest) |
| 20 | Cloud Sync(隐私优先) | `android/core/plugin/cloud/` + `:feature:sync` | ✅ Sprint 27.10 + 27.12 + 27.13(21+16+9 用例) |
| 21 | iOS 骨架(LoRA + RSI + Plugin) | `ios/MuseApp/` + `ios/MuseCore/` | 🟡 16 swift 文件 / 1862 行,无 xcodebuild |
| 22 | HarmonyOS 端 | `harmonyos/` | ⏳ 仅 README |
| 23 | Desktop 端 | `desktop/` | ⏳ 0 字节空目录 |

**累计**:20 module + 445 JVM + 55 instrumented = 500 测试,**0 fail**;Sprint 26-41 全部落地(领先 origin/main 72 commits)。

---

## 实施顺序（M1 → M2 → M3）

### Phase A：安卓骨架（M1）— 预计 1-2 周

**目标**：空应用装机，能调通 `HongyuanSDK.version()`

1. **新建工程文件**（#1-#5）
   ```bash
   cd Muse/android
   # 复用 ../GrandSource/build/android/library/ 的 wrapper 配置作为参考
   ```

2. **拷贝基座产物**
   ```bash
   cp ../GrandSource/dist/hongyuan-sdk.aar core/hongyuan/libs/
   cp ../GrandSource/bindings/kotlin/proguard-rules.pro core/hongyuan/consumer-rules.pro
   cp ../GrandSource/bindings/kotlin/HongyuanSDK.kt core/hongyuan/src/main/kotlin/com/hongyuan/sdk/
   ```

3. **生成 wrapper**
   ```bash
   # 使用腾讯镜像加速(参考 GrandSource 实战)
   gradle wrapper --gradle-version 8.4 --distribution-type bin \
     --gradle-distribution-url https://mirrors.cloud.tencent.com/gradle/gradle-8.4-bin.zip
   ```

4. **验证基座连通**
   ```kotlin
   // MainActivity.kt
   val sdk = HongyuanSDK("hongyuan-sdk")  // AAR 场景传库名
   val version = sdk.version()  // → "hongyuan-sdk-40.2.0"
   Log.i("Muse", "HongyuanSDK loaded: $version")
   ```

5. **装机验证**
   ```bash
   ./gradlew :app:installDebug
   adb logcat | grep "HongyuanSDK\|Muse"
   # 期望看到 version() 输出
   ```

### Phase B：协议层（#6-#9）— 预计 1 周

**目标**：完成 `core/protocol/` + `core/memory/` 数据层

1. **protocol data class**（从 SPEC §4 移植）
   - `Persona.kt`（MASTER/WORK/LIFE/PRIVATE 枚举 + 元数据）
   - `Session.kt`、`Message.kt`、`MemoryItem.kt`、`SyncRecord.kt`

2. **Room schema**
   - 4 张表：personas / sessions / messages / memory_items
   - 每张表带 `persona_id` 列实现人格作用域
   - SQLCipher 整库加密（passphrase 从 Keystore 派生）

3. **Memory Repository**
   - `MemoryRepository.store(key, value)` → Room 写 + 异步 HongyuanSDK.MemoryStore
   - `MemoryRepository.retrieve(key)` → Room 读缓存 + HongyuanSDK.MemoryRetrieve 兜底

### Phase C：业务层（#10-#11）— 预计 1-2 周

**目标**：完成 Persona Engine + Inference Router

1. **Persona Engine**
   - `PersonaEngine.active()` → 当前 persona
   - `PersonaEngine.switchTo(target, confirm=true)` → 切换 + 用户确认
   - 禁止静默漂移（spec §5）：任何 persona 状态变化必须用户确认

2. **Inference Router**
   - 三路决策表见 `architecture/inference-routing.md`
   - 当前 MVP 阶段：固定走 fast_path（本地 llama.cpp）
   - PRIVATE 人格：禁用 cloud_path

### Phase D：UI 层（#12-#13）— 预计 1 周

**目标**：完成 chat + settings 两个 Compose 屏

1. **feature/chat/**
   - 流式渲染（订阅 `RunStream` 事件 → `StateFlow<String>` → `Text` composable）
   - persona 标签显示
   - 记忆自动写入（每轮对话结束后）

2. **feature/settings/**
   - persona 切换 UI（4 个卡片 + 当前选中状态）
   - 切换确认对话框

### Phase E：本地推理（#14）— 预计 1 周

**目标**：集成 llama.cpp，跑通 fast_path

1. **Gradle 依赖**
   - `implementation("org.example:llama-android:0.3.0")` 或类似
   - 或 fork llama.cpp 自建 NDK module

2. **模型权重**
   - ~~首选 Qwen3-1.7B-Instruct~~ → 2026-10 定版 **Qwen3.5-0.8B Q4_K_M + 视觉投影器**（历史选型见 CHANGELOG）
   - 备选 Phi-3-mini-4k、Gemma-2-2B-IT
   - 权重放 `~/.muse/models/`（不入 git，受 `.gitignore` 保护）

3. **首次运行下载**
   - 检测权重不存在 → 弹窗提示下载 → 用户确认 → 从 HF/Ollama 官方源下载
   - 提供 SHA256 校验

### Phase F：测试（#16-#18）— 预计 1-2 周

**目标**：覆盖单元 + 集成 + 隐私三层

1. **单元测试**（JUnit + Mockk + Turbine）
   - `PersonaEngineTest`：切换、确认、禁止静默
   - `MemoryRepositoryTest`：CRUD、加密往返
   - `InferenceRouterTest`：三路决策分支

2. **Compose UI 测试**
   - `ChatScreenTest`：输入→渲染→记忆写入
   - `SettingsScreenTest`：persona 切换确认

3. **隐私测试**（tester rein 主导）
   - 明文泄漏检测：dump 进程内存、logcat、外存
   - SQLCipher 加密往返：DB 文件 hexdump 不应出现明文
   - BIP39 派生：12 词 → seed → BIP32 key → DEK → AES-GCM round-trip

---

## 关键风险与缓解

| 风险 | 影响 | 缓解 |
|---|---|---|
| 本地 llama.cpp 集成复杂（NDK） | M2 可能延期 | 优先级 #14 放最后，先用 mock fast_path 跑通数据流 |
| 模型权重下载源不稳定 | 装机失败 | 多镜像 + SHA256 校验 + 重试 |
| JNA 在 Android 15 16KB page size 兼容性 | 见 [jna#1618](https://github.com/java-native-access/jna/issues/1618) | 锁定 JNA 5.14.0；后续观察上游修复 |
| SQLCipher 集成冲突 | 加密测试失败 | 使用 `net.zetetic:android-database-sqlcipher` 官方构件 |
| Compose BOM 与 Kotlin 版本不匹配 | 构建失败 | 在 `libs.versions.toml` 固定版本组合 |

---

## 不在 MVP 范围

明确**不做**的事（避免 scope creep）：

- ❌ iOS / HarmonyOS 端（M5）
- ❌ muse-cloud sync 客户端（M4，云侧 ✅ 但端侧留待下轮）
- ❌ 多模态（image/audio/video）
- ❌ 语音 tts/asr
- ❌ 模型微调 / LoRA（决策文档已拍板移除）
- ❌ Cloud Path 第三方 API（默认关，PRIVATE 强制禁）
- ❌ 桌面端（0 字节 README，独立规划）

---

## 完成定义（DoD）

M2 MVP 完成的判定（2026-09-20 已 9/10 完成,第 10 项受 Sprint 28.1 阻塞）:

- [x] `./gradlew :app:installDebug` 在 arm64 设备装机成功 — `9f341e0` Gradle wrapper + CI 入口入库
- [x] 应用启动显示 "HongyuanSDK loaded: hongyuan-sdk-45.32-sprint28.1"
- [x] feature/chat 输入 → 收到 fast_path 推理结果 — `feature/chat/ChatScreen` + `InferenceRouter`
- [x] feature/settings 切换 persona → 上下文正确切换 — `feature/persona/PersonaScreen` + `PersonaEngine`
- [x] 杀进程 → 重启 → 输入相关问题 → 记忆带回 — `SqlCipherEncryptionTest` + `MemoryRepository`
- [x] 单元测试覆盖率 ≥ 60% — **416+29 = 445 用例 / 0 fail**(`@feature:settings` 33/33 + 各 core module + Sprint 35+/38+ 增量)
- [x] 隐私测试:无明文泄漏、SQLCipher 加密往返通过、BIP39 派生一致 — `PrivacyTest` 10 + `SqlCipherEncryptionTest` 2 + `MnemonicTest` 6 + `SaaSKeyWrapperTest` 7
- [x] 断网验证:飞行模式下完整流程跑通 — `PrivacyTest` 10 + `CloudPathBackend` 默认 off
- [x] CHANGELOG.md 记录 M2 完成条目 — Sprint 26.5(2026-09-15)+ Sprint 27 全套 + Sprint 28.1(2026-09-18)+ Sprint 34-38+(2026-09-21)全部入库
- [x] tester rein 隐私关卡通过 — `PrivacyTest` 10 用例 + 加密栈 4 层防护(Keystore/Argon2id/AES-GCM/SQLCipher)

**Sprint 27+28+34-38+ 增量落地**(超出 M2 MVP 范围,均为后续 sprint 追加):
- Plugin SPI + Local RSI Engine(Sprint 27)— 78 C-ABI / 116 测试用例
- Cloud Sync 隐私优先(Sprint 27.10)— GranularConsent 默认 off
- Self-reflection 本地决策回顾(Sprint 27.13)— 8 测试用例
- iOS CoreML LoRA cgo 骨架(Sprint 27.14+27.15)— 16 swift 文件 / 1862 行
- PluginManager 单例 + RegisterExternal API(Sprint 28.1)— 9 unit test
- 黄金契约 100%(77/77)— `906e217` + `dcf327a` 跨项目 CI 校验
- **Sprint 34+ host_schedule C-ABI** + **Sprint 35+ JnaHostAPIAdapter callback 接入**(kotlinx.coroutines 派发)— 9 单测
- **Sprint 36+ host_now + host_uuid + host_metrics callback**— 5 emulator 用例(20→25)
- **Sprint 37+ host_secure_load + host_secure_delete + host_persona_info callback**— 5 emulator 用例(25→30)
- **Sprint 38+ plugin aar sha256 integrity check**(Gradle `checkPluginIntegrity` + VerifyUtil 运行时 6 路径)— 7 单测
- **Plugin SPI HostAPI 10/10 callback 全覆盖**(host_log/secure_store/secure_load/secure_delete/now/uuid/metrics/persona_info/schedule;host_net 留生产 Muse 端)
- **Plugin SPI Integrity 双层防御**(构建期 fail-fast + 运行时防篡改)
- **Sprint 39 生产 MuseHostApi(host_net 最后一公里)** + Release 打包链路(R8 + signingConfig)— 16 unit
- **Sprint 40 PluginManager → PluginTaskDispatcher delegate wiring** + `muse-release-production.jks`(RSA 4096 至 2056)+ verify-release-store.ps1— 5 unit
- **Sprint 41 AI 模型设置页(本地 GGUF + BYO 云模型)+ 接缝修复** — 见下方专项段落

### Sprint 41 AI 模型设置页闭环(2026-09-23,owner 拍板"调整设置页"专项)

**问题**:owner 反馈"调整设置页不知道已经做到哪一步";核对后定位为 `composable("settings")` 是 dead route,`ChatScreen` 抽屉"设置"按钮原本 `clickable { onOpenAuth() }` 误跳 Login,用户永远进不到 SettingsScreen —— 这一段才是 owner 实际卡住的位置。

**新增产物**(4 commit `0bd57b4` + `8ed7bb9` + `1beaf5a` + `20f691d`):

| 文件 | 职责 |
|---|---|
| `android/core/local/.../LocalModelManager.kt` | 扫 `filesDir/models/*.gguf`;`resolveModelPath()` 优先级 `选中 > 默认名 > 最大的 .gguf`;SAF import + DataStore 持久化选中;`MIN_MODEL_BYTES=100MB` |
| `android/core/remote/.../ApiKeyStore.kt` | Android Keystore AES-256-GCM(`alias 'muse_byo_key'`)+ SharedPreferences ct+iv;**永不落明文** |
| `android/core/remote/.../PrivacySettingsStore.kt` | DataStore `byo_config` → `ByoConfig(baseUrl, modelName)`;trim 处理 |
| `android/core/remote/.../MuseRemoteProvider.kt` | BYO 重写:`POST {baseUrl}/v1/chat/completions` + Bearer key + OkHttp 60s timeout;失败 → return null → 鸿元 dispatcher 降级(Sprint 42 GAP-1 接入) |
| `android/feature/settings/.../model/ModelSettingsScreen.kt` | LazyColumn 3 卡(本地 / 云 BYO / 隐私);`AModelSettingsViewModel` `@HiltViewModel` |
| `android/app/src/androidTest/.../ModelSettingsInstrumentedTest.kt` | `@HiltAndroidTest` 真机验证 7 case 全过 |

**接缝修复(关键)**:
- `ChatScreen.kt:205` drawer "设置" 改 `onOpenSettings()`
- `ChatNav.kt` 加 `onOpenSettings` 参数透传
- `MuseNavGraph.kt` 加 `onOpenSettings = { navController.navigate(Screen.Settings.route) }`

**额外顺手修**:`MuseApp.kt` 启动加载原本硬编码 `qwen3.8-1.5b-q4_k_m.gguf`,与 adb push 提示的 `dflash2-qwen38-27b-Q4_K_M.gguf` 不一致;改 `localModelManager.resolveModelPath()`。

**验证**:emulator-5554 真机跑通 onboarding 跳过 → MuseCloud `/api/v1/auth/register` demo@muse.local → 12 词 backup → chat → hamburger drawer "设置" → SettingsScreen → "AI 模型" → 打开 → ModelSettingsScreen 3 卡完整渲染。ModelSettingsInstrumentedTest 7/7 PASS(`apiKeyStore_encrypts_and_decrypts_round_trip` / `apiKeyStore_blank_save_clears` / `privacySettingsStore_persists_byo_config` / `localModelManager_lists_gguf_only_and_sorted_desc` / `resolveModelPath_priority_selected_then_default_then_largest` / `resolveModelPath_filters_tiny_files` / `deleteModel_clears_selection_if_was_selected`)。

**安全铁律**(AGENTS.md §Security 增量):
1. API key 永不落明文 — `ApiKeyStore` 强约束
2. Keystore alias 卸载重装 = key 永久丢失(UX 接受)
3. 云模型请求直连用户 BaseURL,Muse 不经中转
4. PRIVATE 人格永远只走本地模型(`MuseRemoteProvider` Sprint 42 接入 dispatcher 后才会被自动触发)

**Pitfall 固化**(Sprint 41 新增 4 条):
1. `adb input tap` 坐标必须靠 `uiautomator dump` 真实 bounds(Compose BasicTextField 不响应 tap logo 区)
2. Git Bash 下 `adb pull /sdcard/ui.xml` 路径会被转 host 路径,需 `export MSYS_NO_PATHCONV=1`
3. emulator Gmail "New in Gmail" 全屏通知会遮 app;`pm disable-user --user 0 com.google.android.gm` 可静默但连带卸载 debug app 需重 install
4. instrumentation heap ~201MB,`writeBytes(ByteArray(200M))` 直接 OOM;改 `RandomAccessFile.setLength(N)` sparse file

### Sprint 36+ Android 任务清单(按价值排序,截至 2026-09-21)

| # | 任务 | 状态 | 备注 |
|---|---|---|---|
| 1 | kotlinx.coroutines 真异步派发 Muse app 端验证 | ✅ 已完成 | `5f4835e`，emulator 6/6 PASS |
| 2 | Plugin manifest ed25519 验签 end-to-end | ✅ 已完成 | `5f4835e`，unit 4/4 PASS；B1 正式公钥 pin 于 2026-12-23 |
| 3 | PluginManager 真实加载外部 .so 测试 | ✅ 已完成 | `b22c8c5` + `5459eea`，emulator 4/4 PASS |
| 4 | Capability interface 抽象(替换 if/else 分支) | ✅ 已完成 | `7d58be2`，unit 10/10 PASS |
| 5 | ✅ CHANGELOG/AGENTS.md 同步 Sprint 36-38+ 状态 | ✅ 已完成 | `93aa193` |

**详细 Sprint 34-38+ Pitfall 列表**:见 [`Muse/AGENTS.md` §关键技术决策] + [`Muse/CHANGELOG.md`] 对应 sprint 条目。

---

## 参考

- 边界判定：[`ARCHITECTURE_BOUNDARIES.md`](ARCHITECTURE_BOUNDARIES.md)
- 协议 spec：[`api-protocol.md`](../../MuseCloud/docs/INTEGRATION_MUSE.md)
- 加密落地：[`architecture/crypto-spec.md`](architecture/crypto-spec.md)
- 推理路由：[`architecture/inference-routing.md`](architecture/inference-routing.md)
- 数据模型：[`architecture/data-model.md`](architecture/data-model.md)
- 基座 JNA 绑定：[`../../GrandSource/bindings/kotlin/HongyuanSDK.kt`](../../GrandSource/bindings/kotlin/HongyuanSDK.kt)
- 桌面冒烟参考：[`../../GrandSource/sdkshared/smoke/Smoke.java`](../../GrandSource/sdkshared/smoke/Smoke.java)
