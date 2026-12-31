# AGENTS.md

灵犀（Muse）— 个人智慧伴侣：培育专属于你的"人格"，数据 100% 本地，**三端纯原生**（Android / iOS / HarmonyOS）协同，端侧推理（**2026-10 定版 = Qwen3.5-0.8B Q4_K_M + 视觉投影器**，~508 MiB，来源 `unsloth/Qwen3.5-0.8B-GGUF`；TinyLlama-1.1B 仅作极低端兜底）。

> **2026-12-31 现状速览（Sprint 62 + 12-24 本地细节修复包，详见 `CHANGELOG.md` 与 `docs/Android-本地细节问题清单-2026-12-24.md`）**
> - 分支 `main` @ `46a88ff`（已推送 origin），基座 AAR `v45.33.0`（81 C-ABI exports，sha256 `054983b6…`）；Android 20 module（11 core + example-plugin + 7 feature + app），minSdk 33 / compileSdk 35 / JDK 17。
> - 云端推理：Sprint 55 MuseCloud 透明代理已退役；Sprint 57 起为**基座直连 BYO**（用户自填 BaseURL / API Key / 模型名，key 经 Keystore AES-256-GCM 仅存本机；`GET {baseURL}/models` 拉模型列表 + 测试连接）；PRIVATE / 断网强制本地。
> - 2026-12-23 修复：A1 云端地址/版本号可配置、B1 插件 ed25519 公钥 pin、B4 RSI 建议审阅屏、B5 `InferenceRouter.decide` 接基座 `DualModelDecide`、B2 联系人按 owner 决定保持手动模式；记忆 4.1/4.2 完成（相关性检索/写入提炼/管理 UI、主子人格共享/人格画像/PRIVATE 独立密钥/同步 producer 与 PRIVATE 过滤/`system:` 命名空间/人格迁移/LoRA 按人格绑定）。
> - 2026-12-24 修复（`46a88ff`，L-01~L-13）：语音流式复用 `resolveVoice` 结果 + 记忆写回转写文本、记忆基座 `system` 作用域/主子共享检索/`getStats`、PRIVATE 独立密钥缺失显式失败、人格 `erase` 删 Persona 行与私钥、清空保留人格画像、LoRA 禁止静默改绑、清空全部记忆二次确认、本地表情面板。
> - 云同步按 owner 2026-12-24 决定暂不增加（C-01~C-06 已知缺陷保留）；其余暂缓项见 `docs/Android-本地细节问题清单-2026-12-24.md §4`。
> - 验证基线（2026-12-31 实测）：JVM 单测 **575 / 0 失败 / 76 跳过**；instrumented **121 / 0 失败 / 4 跳过**（模拟器 `muse_test_34`）；`:app:assembleDebug` 通过（详见 `docs/TESTING-GUIDE.md`）。
> - 本文件下方"截至 2026-09-23 Sprint 42"的历史盘点仅作沿革参考，现状以本速览与 CHANGELOG 为准。

> **2026-09-07 文档重整**:本文件已根据实际状态重写——所有"待填""TBD"占位替换为指向外部仓产物或下轮 PR 的位置;Open decisions 列表收窄为剩余未拍板项。

---

## 文档地图

| 入口 | 受众 | 时机 |
|---|---|---|
| [`README.md`](README.md) | 所有人 | 5 分钟了解产品 |
| [`SPEC.md`](SPEC.md) | 架构师 / owner | 拍板前必读 |
| [`docs/README.md`](docs/README.md) | 新人 | 第一站 |
| [`docs/ARCHITECTURE_BOUNDARIES.md`](docs/ARCHITECTURE_BOUNDARIES.md) | 架构师 | 涉及多仓改动前 |
| [`docs/MVP_PATH.md`](docs/MVP_PATH.md) | 开发者 | 准备开工 |
| [`docs/api-protocol.md`](docs/api-protocol.md) | 客户端开发者 | 接入 muse-cloud |
| [`docs/architecture/`](docs/architecture/) | 领域工程师 | 专项设计 |
| [`CHANGELOG.md`](CHANGELOG.md) | 所有人 | 每次升级看 |

---

## 现状盘点（截至 2026-09-23,Sprint 42 BYO 撤销后）

### 已具备产物（外部仓 + 仓内）

| 产物 | 位置 | 状态 |
|---|---|---|
| HongyuanSDK.kt JNA 直连 | `android/core/hongyuan/src/main/java/com/hongyuan/sdk/HongyuanSDK.kt` | ✅ **78 个 C-ABI 导出**全部映射(基座 v45.32-sprint28.1 黄金契约面) |
| hongyuan-sdk.aar | `android/core/hongyuan/libs/hongyuan-sdk.aar` | ✅ **30MB**,sha256 `59b7636d17d50473e8fcd086b01219ed831eb1a850e3d651574b9f73403591fa` |
| libhongyuan-sdk-android.so | 内嵌 aar | ✅ arm64-v8a 9.7M / x86_64 20.2M |
| 桌面 JVM 冒烟测试 | `../GrandSource/sdkshared/smoke/` | ✅ 全绿 |
| muse-cloud SaaS | `../MuseCloud/` v40.7.0 | ✅ **M4 双侧**(云 + 端)完成,wire format v1.1/v1.2 |
| Android 端完整架构 | `android/` | ✅ **20 module**(12 core + 7 feature + app),193M debug APK |
| iOS 端骨架 | `ios/MuseApp/` + `ios/MuseCore/` | 🟡 **16 swift 文件 / 1862 行**(CoreML LoRA + RSI + Plugin),Package.swift 占位,无 xcodebuild |
| HarmonyOS 端 | `harmonyos/` | ⏳ 仅 README,未启动 |
| Desktop 端 | `desktop/` | ⏳ 0 字节空目录,独立规划 |
| **Plugin SPI HostAPI** | `android/core/hongyuan/.../JnaHostAPIAdapter.kt` + `android/core/plugin/.../ScheduledTaskRegistry.kt` | ✅ **10/10 callback 全覆盖**(host_log/secure_store/secure_load/secure_delete/host_now/host_uuid/host_metrics/host_persona_info/host_schedule;host_net 留生产 Muse 端) |
| **Plugin SPI Integrity** | `android/core/plugin/build.gradle.kts` + `VerifyUtil.kt` | ✅ **双层防御**(Gradle `checkPluginIntegrity` 防 .so 替换 + VerifyUtil 运行时 6 路径防篡改 + Sprint 36+ `skipEd25519Verify` emulator 容错) |
| **Plugin SPI Capability 抽象** | `android/core/plugin/src/main/java/com/muse/plugin/capability/` | ✅ Sprint 36+ 引入 CapabilityDispatcher SAM interface + 9 dispatcher + CapabilityDispatcherRegistry |
| **example_plugin .so** | arm64-v8a `3d11c7c0…194` / x86_64 `92ee3c54…92e`(Sprint 38+ pinned) | ✅ emulator 30/30 PASS |
| **AI 模型设置页(本地管理 + MuseCloud 透明)** | `android/core/local/.../LocalModelManager.kt` + `android/feature/settings/.../model/ModelSettingsScreen.kt` | ✅ Sprint 42 重做:**BYO 三个输入字段完全删除**,用户**不填**任何云端配置;登录 Muse 后云端由 MuseRemoteProvider 自动调 MuseCloud `/api/v1/chat/completions` 用 Bearer access_token(emulator 真机截图 `screenshots/sprint42b-03-aimodels.png`) |
| **MuseRemoteProvider (Sprint 42 占位)** | `android/core/remote/.../MuseRemoteProvider.kt` + `MuseCloudTokenSource.kt` | ✅ MuseCloud 透明代理:`POST {baseUrl}/api/v1/chat/completions` + Bearer(自动读 `AuthSession.state.value.accessToken`);当前 404(等待 MuseCloud 端补 chat endpoint),dispatcher 自动降级本地 |

### 测试覆盖(2026-09-23)

| 维度 | 数量 | 状态 |
|---|---|---|
| 单元测试(JVM) `:core:plugin` | **243 用例 / 0 failure**(从 229 增 14 = Sprint 36+ EndToEndManifestSigningTest 4 + CapabilityDispatcherRegistryTest 10) | ✅ |
| 单元测试(JVM) `:core:remote` `MuseRemoteProviderTest`(Sprint 42 GAP-1 撤销) | **已删除**(owner "为什么有 mock 业务" 反馈 → 改 emulator 真后端 instrumented) | 🟡 Sprint 42 撤销 |
| 单元测试(JVM) `:core:inference` `MuseHybridDispatcherTest`(Sprint 42 GAP-1 撤销) | **已删除**(mock final class via mockk-agent → 改真后端) | 🟡 Sprint 42 撤销 |
| 单元测试(JVM) 总数 | **455 用例 / 0 failure**(-23 mock case 已删,`InferenceRouterDualModelAdapterTest` 仍在) | ✅ |
| Instrumented `:app:LocalModelManagerInstrumentedTest`(Sprint 42 重命名) | **4 用例 / 0 failure**(纯 LocalModelManager,BYO-specific 3 case 已删) | ✅ |
| Instrumented(emulator-5554 真机) `:core:plugin:Sprint36AsyncDispatchAndroidTest` | **6 用例 / 0 failure**(0.703s,Sprint 36+) | ✅ |
| Instrumented(emulator-5554 真机) `:example:plugin:PluginManagerExternalLoadTest` | **4 用例 / 0 failure**(0.286s,Sprint 36+) | ✅ |
| Instrumented(emulator-5554 真机) example_plugin 真 JNA round-trip | **30 用例 / 0 failure**(437ms) | ✅ |
| **Instrumented(emulator-5554 真机) `:app:ModelSettingsInstrumentedTest`(Sprint 41)** | **7 用例 / 0 failure**(<300ms 总耗时,真 Keystore + 真 DataStore + 真 SharedPreferences) | ✅ |
| C-ABI 黄金契约面 | **77/77 = 100%**(`906e217` + `dcf327a` 跨项目 CI) | ✅ |
| Sprint 累计 commits | **72 commits 领先 origin/main**;Sprint 26-41 全部入库 | ✅ |
| **Self-check / Self-test 闭环** | **17/17 emulator androidTest 用例 PASS**(Sprint 36+ 10 + Sprint 41 7) | ✅ |

### Sprint 34-41 plugin SPI + AI 模型设置页累计成就

| Sprint | Commit | 内容 |
|---|---|---|
| 34+ | `9968a3f` | plugin→Muse 异步调度 host_schedule C-ABI(example_plugin 端 stub) |
| 35+ | `c4522d3` | JnaHostAPIAdapter host_schedule callback 接入(production Muse 端) |
| 文档同步 | `b519b40` | Plugin-SPI-Architecture.md v1.0→v1.1(Sprint 28.1-35+ 增量) |
| **46** | **(本 Sprint 待 commit)** | **llama.cpp v0.4.0 端侧推理 emulator 端到端走通**:① KLEIDIAI=OFF 关闭 GitHub FetchContent 网络依赖 ② JNI `ggml_backend_init() + ggml_backend_register()` 修 CPU backend 未注册 ③ emulator 实测 668MB TinyLlama 加载 1.05s + FastPathBackend 切本地推理 |
| 36+ | `6a50a30` | plugin→Muse host_now + host_uuid + host_metrics |
| 37+ | `5986aea` | plugin→Muse host_secure_load + host_secure_delete + host_persona_info |
| 38+ | `5197a3b` | plugin aar sha256 integrity check(Gradle + VerifyUtil 端到端) |
| **41** | **`0bd57b4` + `8ed7bb9` + `1beaf5a` + `20f691d`** | ~~AI 模型设置页(本地 GGUF + BYO 云模型):LocalModelManager + ApiKeyStore(AES-256-GCM Keystore)+ PrivacySettingsStore + MuseRemoteProvider BYO 重写 + 接缝修复 + 真后端走通截图~~(Sprint 42 撤销 BYO 化路径) |
| **42** | **`d81cc95` + `f63c736` + `300b546`(撤销) + `c9b99a9` + `ea31cf5`(重做)** | **初版 GAP-1 鸿元 dispatcher 接入(撤销)→ 重做 BYO 撤销 + Muse 透明代理 MuseCloud + 删全 mock test**:HybridRequest isPrivate + FastPathBackend mode 矩阵(PRIVATE/OFFLINE/ONLINE_FIRST/OFFLINE_FIRST)+ MuseRemoteProvider 重写为调 MuseCloud `/api/v1/chat/completions` 用 Bearer access_token(`MuseCloudTokenSource` 接口隔离 `:core:remote` ↔ `:feature:sync`)+ 删除 ApiKeyStore/PrivacySettingsStore/ModelSettingsInstrumentedTest 3 BYO case + 删除 mockk/mockwebserver/mockk-agent dep + emulator 真机验证 BYO UI 完全消失 + 截图 |
| **43** | **`62a8264`** | **端侧模型迁移: Qwen 系列 → MiniCPM 系列 (OpenBMB)**:owner 反馈"端侧模型使用 MiniCPM 系列的吧",改用 `MiniCPM-2B-dpo Q4_5`(~1.5GB);emulator 验证失败(架构 GGUF 不兼容) |
| **44** | **`9607aca` + `d078501`** | **端侧模型 = TinyLlama-1.1B-Chat Q4_K_M**(Meta Llama2 架构,~0.7GB,HF 社区 GGUF,llama.cpp v0.4.0 兼容);三次试错 Qwen2.5 → Qwen1.5 → TinyLlama Llama2 架构;+ v0.4.0 + emulator 兼容性修复(dlopen libggml-cpu-*.so + ggml_backend_cpu_init 显式注册 + n_gpu_layers=0 + lazy_mode=OFF + load_mode=NONE + modelPath use-after-free bug 修复);emulator 真后端验证:dlopen success → backend ready → GGUF magic 验证成功 → stat rc=0 size=668788096;⚠️ tensor data 读取阶段 errno=11 EAGAIN(emulator /data mmap 668MB 限制,真机大概率走通) |
| **45** | **(本次仅文档整理,无代码)** | **llama.cpp v0.4.0 → v0.5.0 升级失败回滚**:owner 同意升 v0.5.0 解决 emulator mmap EAGAIN;尝试失败 4 问题(1) v0.5.0 CMakeLists.txt 覆盖 Muse 自己的 `add_library(muse_llama)`(已 git checkout 恢复)(2) `libmuse_llama.so` 编译成 `.o` 但没 link 出 `.so`(CMakeFiles/muse_llama.dir/ 只有 `.o` 缺 link step)(3) `useLegacyPackaging=true` 时 libmuse_llama 不装进 APK(4) emulator `/data` mmap 668MB 文件仍 errno=11 EAGAIN(连 emulator 验证都没走到);**保留 Sprint 44 状态**,工作目录与 d078501 一致;后续 Sprint 46+ 重试 v0.5.0(深入查 `add_library(muse_llama SHARED)` link 行为)或换路径 A 真机端到端验证 Sprint 44 现状 |
| **45** | **(本次仅文档整理,无代码)** | **llama.cpp v0.4.0 → v0.5.0 升级失败回滚**:owner 同意升 v0.5.0 解决 emulator mmap EAGAIN;尝试失败 4 问题(1) v0.5.0 CMakeLists.txt 覆盖 Muse 自己的 `add_library(muse_llama)`(已 git checkout 恢复)(2) `libmuse_llama.so` 编译成 `.o` 但没 link 出 `.so`(CMakeFiles/muse_llama.dir/ 只有 `.o` 缺 link step)(3) `useLegacyPackaging=true` 时 libmuse_llama 不装进 APK(4) emulator `/data` mmap 668MB 文件仍 errno=11 EAGAIN(连 emulator 验证都没走到);**保留 Sprint 44 状态**,工作目录与 d078501 一致;后续 Sprint 46+ 重试 v0.5.0(深入查 `add_library(muse_llama SHARED)` link 行为)或换路径 A 真机端到端验证 Sprint 44 现状 |

### Sprint 41 AI 模型设置页 — 接缝修复 + 真后端闭环

**问题**:owner 反馈"调整设置页不知道已经做到哪一步",核对后发现:
① Sprint 41 数据层 + UI 已经全部落地但没接真后端验证;
② `composable("settings")` 路由是 dead route,`ChatScreen` 抽屉"设置"按钮原本 `clickable { onOpenAuth() }` 误跳 Login,用户永远进不到 SettingsScreen —— **这一段才是 owner 实际卡住的位置**。

**修复**:
- `ChatScreen.kt:205` drawer "设置" 改 `onOpenSettings()`
- `ChatNav.kt` 加 `onOpenSettings` 参数透传
- `MuseNavGraph.kt` 加 `onOpenSettings = { navController.navigate(Screen.Settings.route) }`

**额外顺手修**:`MuseApp.kt` 启动加载原本硬编码 `qwen3.8-1.5b-q4_k_m.gguf`,与 adb push 提示的 `dflash2-qwen38-27b-Q4_K_M.gguf` 不一致;改 `localModelManager.resolveModelPath()`(优先级 `选中 > 默认名 > 最大的 .gguf`)+ `MIN_MODEL_BYTES=100MB`。

**验证**:emulator-5554 真机跑通 onboarding 跳过 → MuseCloud `/api/v1/auth/register` demo@muse.local → 12 词 backup → chat → hamburger drawer "设置" → SettingsScreen → "AI 模型" → 打开 → ModelSettingsScreen 3 卡完整渲染(本地模型 + 云模型 OpenAI 兼容 BYO + 模型隐私说明)。截图见 `screenshots/sprint41-25..29.png`。

**安全铁律**(Sprint 41 增量):
1. **API key 永不落明文** — `ApiKeyStore` 强约束:plaintext 只在 `save()` 入参出现,落盘必走 Keystore AES-256-GCM
2. **Keystore alias 卸载重装 = key 永久丢失** — UX 接受(Sprint 41 不做迁移)
3. **云模型请求直连用户 BaseURL,Muse 不经中转** — `MuseRemoteProvider` POST `{baseUrl}/v1/chat/completions`,不经过 MuseCloud proxy
4. **PRIVATE 人格永远只走本地模型** — `MuseRemoteProvider` 已 ready 但 Sprint 42 dispatcher GAP-1 接入后才被自动触发

**Pitfall 固化**:①`adb input tap` 坐标必须靠 `uiautomator dump` 真实 bounds(LoginScreen EditText 中心实际 y=945+1145)②Git Bash 下 `adb pull /sdcard/ui.xml` 路径会被转 host 路径,需 `export MSYS_NO_PATHCONV=1` ③emulator 系统通知会遮 app(`pm disable-user --user 0 com.google.android.gm`),disable 期间 debug app 会被卸载需重 install ④instrumentation heap ~201MB,`writeBytes(ByteArray(200M))` 直接 OOM,改 `RandomAccessFile.setLength(N)` sparse file

### Sprint 36+ 5 项 Android 任务(全部完成 + emulator 闭环)

| # | 任务 | Commit | 验证 |
|---|---|---|---|
| 5 | CHANGELOG/AGENTS.md/MVP_PATH 同步 Sprint 36-38+ | `93aa193` | ✅ |
| 1 | kotlinx.coroutines 真异步派发 Muse app 端验证 | `5f4835e` | ✅ emulator 6/6 PASS(0.703s) |
| 2 | Plugin manifest ed25519 验签 end-to-end | `5f4835e` | ✅ unit 4/4 PASS |
| 3 | PluginManager 真实加载外部 .so 测试(emulator) | `b22c8c5` + `5459eea` | ✅ emulator 4/4 PASS(0.286s) |
| 4 | Capability interface 抽象 | `7d58be2` | ✅ unit 10/10 PASS |

### Sprint 28+ 6 项遗留

| # | 项 | 排期 |
|---|---|---|
| 1 | Android dlopen 外部 plugin | ✅ 已落(Sprint 36+ Task 3 emulator 4/4 PASS) |
| 2 | Linux `plugin.Open` 实装 | ⏸️ 用户 2026-09-21 决定"先把安卓移动端完成",Desktop 排后 |
| 3 | Darwin+Windows Loader | ⏸️ 同上 |
| 4 | iOS embedded framework dlopen | ⏸️ 同上 |
| 5 | `example_plugin` SDK 样例 | ✅ 已落(Sprint 34-38+ 完成 host_schedule/now/uuid/metrics/secure_load/delete/persona_info 10 个 callback) |
| 6 | 删 Deprecated 路径 | Sprint 28.5(已 defer 到 Sprint 36+) |

### Sprint 36+ 后续扩展点

| 项 | 排期 |
|---|---|
| RealJnaSdkBridge 切换到 dispatcher map(目前仍是 invokeOrThrow inline) | 后续 Sprint |
| typed request/response(不再用 inputJson) | 后续 Sprint |
| 流式 dispatcher | 后续 Sprint |
| `PluginManager.get(capName)` → dispatcher 暴露 | 后续 Sprint |
| 异步 dispatcher(suspend fun) | 后续 Sprint |
| **MuseCloud 端补 `/api/v1/chat/completions` LLM proxy endpoint**(Sprint 42+ 后续)— MuseCloud 仓实施;Muse 端 `MuseRemoteProvider` 已 ready,自动生效 | 后续 Sprint |
| **DispatcherE2E 真后端 instrumented 测试**(Sprint 42+ 后续)— emulator push 真 GGUF(~1.5GB)验证 dispatcher 走 cache miss → 本地 llama.cpp 真输出;owner "不要 mock 业务" 反馈的核心闭环 | 后续 Sprint |
| **llama.cpp v0.4.0 → v0.5.0 升级(Sprint 46+ 重试)**— Sprint 45 尝试解决 emulator mmap 668MB tensor EAGAIN 失败;4 问题(v0.5.0 CMakeLists 覆盖 / libmuse_llama.so 未 link / useLegacyPackaging / emulator mmap);**优先路径 A** = 真机(arm64-v8a)端到端验证 Sprint 44 现状 v0.4.0 + 真机 mmap 正常大概率走通 chat → llama.cpp 真输出;次选路径 B = 深入查 v0.5.0 `add_library(muse_llama SHARED)` link 行为,可能需要 `set_target_properties(muse_llama PROPERTIES BUILD_SHARED_LIBS ON)` 或显式 `target_link_libraries(muse_llama PRIVATE llama llama-common ggml ggml-base ggml-cpu)` | Sprint 46+ |
| **emulator 配置调整让 /data 支持 668MB tensor readup**(Sprint 46+ 可选)— 增大 emulator heap / 改 host OS / 关 SELinux mmap 限制 | 可选 |

**详细差距清单 + 实施路径**:见 [`docs/MVP_PATH.md`](docs/MVP_PATH.md) + [`docs/Plugin-SPI-Architecture.md`](docs/Plugin-SPI-Architecture.md)。

---

## 三端 Setup 命令

> **当前状态(2026-09-20)**:Android 已落地,iOS 骨架入栈但无 xcodebuild,HarmonyOS / Desktop 未启动。

| 端 | Install | Dev / Build | Test | Lint |
|---|---|---|---|---|
| Android | JDK 17 + Gradle 8.4(已锁)+ Android SDK 34/35(推荐 `E:\dev\`) | `./gradlew :app:installDebug` / `./gradlew :app:assembleRelease` | `./gradlew test`(416 用例)+ `./gradlew connectedDebugAndroidTest`(48 instrumented)+ Sprint 41 `connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.muse.app.model.ModelSettingsInstrumentedTest`(7 用例) | `./gradlew lint`(已知 AGP 8.x `bundleDebugLocalLintAar` 限制,见 Pitfall) |
| iOS | SPM(已定)+ Xcode 16+ + iOS 17 SDK | `xcodebuild -scheme Muse -destination 'platform=iOS Simulator,name=iPhone 15'`(**待跑**) | `swift test`(3 测试套 516 行已写,无 xcodebuild 记录) | `swiftlint`(未跑) |
| HarmonyOS | TBD(hvigorw,未启动) | `hvigorw assembleHap --mode module -p product=default` | TBD | TBD |
| Desktop | TBD(Tauri / Electron / 原生,独立规划) | TBD | TBD | TBD |

---

## Project layout（实际状态）

| 路径 | 状态 | 用途 / 引用 |
|---|---|---|
| `README.md` | ✅ | 产品愿景(50 行) |
| `SPEC.md` | ✅ | 技术规格(275 行,M0-M5 + Sprint 27+28.1 状态) |
| `AGENTS.md` | ✅ | 当前文件,协作规约 |
| `CHANGELOG.md` | ✅ | 变更日志(Sprint 26-28.1 完整,1484 行) |
| `config/muse.yaml` | ✅ | 运行配置(48 行,含 plugin / local_lora section) |
| `docs/` | ✅ | 文档地图 + 架构专题 + MVP 路径 + API 协议 + Plugin SPI spec(3445 行) |
| `.harness/` | ✅ | Orchestrator + 5 个 reins + 2 领域文档(189+194 行) |
| `android/` | ✅ | **20 module**(app + 12 core + 7 feature)193M debug APK,emulator 真 JNA 验证 |
| `ios/` | 🟡 | **16 swift 文件 / 1862 行**(MuseApp + MuseCore{LoRA,RSI,Plugin}),无 xcodebuild 记录 |
| `harmonyos/` | ⏳ | 仅 README 占位,未启动 |
| `desktop/` | ⏳ | 0 字节空目录,独立规划 |
| `设计图/` | ✅ | 视觉素材 + Product X 原型设计 |

**跨仓引用**:
- 基座产物: `../GrandSource/dist/hongyuan-sdk.aar` 等
- muse-cloud 协议: `../MuseCloud/docs/INTEGRATION_MUSE.md`
- 后管 UI 映射: `../museCloud-admin-web/docs/API_MAPPING.md`

---

## Code style

- **平台原生优先**：禁止引入 Flutter / React Native / 任何跨平台 UI 框架；跨端只共享**协议与数据模型**（在 `core/protocol/` 定义），不允许共享 UI 代码
- **隐私优先**：任何上传/同步/遥测前必须经过 `code-reviewer` 的隐私审查
- **本地优先**：默认离线工作；网络为可选增强，非依赖路径
- **加密默认开启**：`private` 人格相关数据**禁止**明文落盘
- **API key 永不落明文**(Sprint 41):任何外部服务密钥(BYO 云模型 / Plugin SPI)必须走 Android Keystore / iOS Keychain / HUKS AES-256-GCM 加密后存应用私有存储,AGENTS.md 9 条 Security 列已有明文规约;`ApiKeyStore` 强约束:plaintext 只在 `save()` 入参出现,落盘必走 Keystore
- **三端命名一致性**：核心能力（如 `Persona Protocol`、`Memory Engine`、`Inference Router`）在三端用同名模块组织，目录约定 `core/` + `feature/`
- **基座 vs 应用层分离**：通用能力归基座 GrandSource，业务规则归 Muse；详见 [`docs/ARCHITECTURE_BOUNDARIES.md`](docs/ARCHITECTURE_BOUNDARIES.md)

---

## Testing instructions

- 测试金字塔：单元 → 集成 → 端到端（每端分别）
- 隐私相关逻辑必须有专门测试：明文泄漏、密钥派生、加密往返
- 推理路径必须有：模型路由、fallback、离线/在线切换三种场景
- 所有 PR 必须附变更测试，**禁止**跳过 `tester` 的关卡
- 跨端协议变更必须同时更新三端的协议测试用例
- 基座消费场景：使用 `../GrandSource/sdkshared/smoke/` 桌面 JVM 冒烟作为基座连通回归（无需每次启动 Android 模拟器）

---

## PR & commit conventions

- 从 `main` 开分支；禁止直接 push 到 `main`
- Conventional Commits：`feat:` / `fix:` / `docs:` / `refactor:` / `chore:` / `test:`
- 涉及 `private` 人格或加密路径的改动，PR 标题需加 `[privacy]` 前缀
- 涉及多端的改动，PR 标题需加端前缀，例如 `[android] feat:` / `[ios] fix:` / `[harmonyos] refactor:`
- 涉及基座扩展的改动，需在 PR 描述中链接 `Muse/docs/ARCHITECTURE_BOUNDARIES.md` 的对应边界条目
- 开启 PR 前确认：`developer` + `tester` + `code-reviewer` 三方均已 sign-off

---

## Security

- `.env`、密钥、模型权重文件**一律**加入 `.gitignore`
- 远程同步（如启用）必须端到端加密（libsodium / age / 等），密钥不出设备
- 任何第三方依赖新增，必须 `code-reviewer` 复审其供应链与许可证
- 推理模型权重只走官方来源（HF / Ollama / llama.cpp 官方仓库），禁止下载社区镜像
- iOS Keychain / Android Keystore / HarmonyOS HUKS — 三端密钥存储规范对齐，**禁止**明文偏好/SharedPreferences
- **不接入任何分析/崩溃上报 SDK**（灵犀核心承诺）
- PR 涉及数据路径必须说明"该字段是密文还是元数据"（muse-cloud 铁律,灵犀同样适用）

---

## Open decisions（剩余未拍板项）

> **2026-08-26 拍板记录**:云服务形态 = 独立边缘云 MuseCloud(Auth/加密同步/token/计量,零知识)、
> 安卓端先落鸿元 JNA 绑定(GrandSource P0)、三端 UI 栈按 README 固化 —— 已固化进
> [`SPEC.md`](SPEC.md) §0。**2026-09-07 增补**:模型选型 = Qwen3-1.7B-Instruct(端侧首选,见 MVP_PATH §Phase E)。
> **2026-09-23 增补(Sprint 44)**:模型选型 = **TinyLlama-1.1B-Chat-v1.0 Q4_K_M**(~0.7GB,Meta Llama2 架构简化版,HF 社区 GGUF `TheBloke/TinyLlama-1.1B-Chat-v1.0-GGUF`,llama.cpp v0.4.0 完美兼容)。Qwen3-1.7B / Qwen3.8-27B / MiniCPM-2B-dpo / Qwen2.5-1.5B / Qwen1.5-1.8B 系列弃用(都不被 Muse llama.cpp v0.4.0 加载)。
> **2026-09-20 增补**:Plugin SPI 主路径确定(`MusePlugin` + 9 Capability + HostAPI),Promoter/Trainer/Signer
> 全部在 GrandSource(`pkg/localrsi/`),Muse 端只 consumer。

下表为剩余未决项:

1. ~~Android 端 UI~~ ✅ Jetpack Compose(SPEC D3,2026-09-08 落地)
2. iOS 端 UI：SwiftUI（推荐,已选） / UIKit → ✅ **SwiftUI 拍板**(`ios/MuseApp/Sources/MuseApp.swift`)
3. HarmonyOS 端 Stage 模型（推荐） / FA 模型？
4. 桌面端栈：Tauri (Rust+Web) / Electron / 原生？→ 决定 `desktop/` 的技术形态
5. Web 配置端是否做？React / Vue / Svelte？→ 决定是否新增 `web/`(默认否)
6. 推理运行时：llama.cpp 直接（安卓首选,Sprint 27 `:core:llama` 已落 v0.4.0）/ LiteRT / CoreML(iOS,Sprint 27.14+)/ MindSpore Lite？
7. 加密栈：Tink + SQLCipher + Keystore（安卓已定,SPEC §6,Sprint M4.5-B Argon2id + BIP39 + SaaSKeyWrapper 已实装）/ iOS CryptoKit 对齐方案待定(Sprint 28.4+ iOS 真机时)
8. 跨端同步：自托管 muse-cloud relay（已拍板,零知识,v40.7.0）+ LAN P2P 是否追加待定
9. ~~M4 envelope 加密实现时机~~ ✅ **MuseCloud v40.7.0 完成 + 端侧 Sprint 27.10 完成**
10. muse-cloud metering→modelconfig 热读:配额当前硬编码,修复 PR 待排期
11. muse-cloud auditlog Writer 装配到业务域:Muse 端 Sprint 27.10 CloudAuditLog 已落本地加密日志,云侧待挂载

---

## Team

- Orchestrator: `.harness/agent.md`
- Specialists: `.harness/reins/{developer,tester,code-reviewer,persona-expert,inference-expert}/agent.md`
- 领域知识: `.harness/docs/{persona-protocol,inference-routing}.md`(已新建)
- 详细分工与 stop-condition 见各 `agent.md`
