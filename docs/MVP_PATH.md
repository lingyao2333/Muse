# 灵犀最小 MVP 路径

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

**验收清单**：
- [ ] 端到端延迟 < 5s（fast_path）
- [ ] 杀进程 + 重启后记忆仍存在
- [ ] 切 persona 后上下文正确切换
- [ ] 全程断网、零 muse-cloud 调用、零第三方 API
- [ ] arm64-v8a 设备装机可运行

---

## 现状盘点（截至 2026-09-07）

### 已具备产物（外部仓）

| 产物 | 位置 | 状态 |
|---|---|---|
| HongyuanSDK.kt JNA 直连 | `../GrandSource/bindings/kotlin/HongyuanSDK.kt` | ✅ 41 个 C-ABI 导出全部映射 |
| hongyuan-sdk.aar | `../GrandSource/dist/hongyuan-sdk.aar` | ✅ 4.6MB（含 .so + JNA + consumer-rules） |
| libhongyuan-sdk-android.so | `../GrandSource/dist/` | ✅ arm64-v8a 9.2MB（已内嵌在 AAR） |
| proguard-rules.pro | `../GrandSource/bindings/kotlin/proguard-rules.pro` | ✅ 完整保留规则 |
| JVM 冒烟测试 | `../GrandSource/sdkshared/smoke/` | ✅ Version/New/AgentRun/Close 全绿 |
| muse-cloud SaaS | `../MuseCloud/` v40.6.0 | ✅ 32 路由 + 14 e2e（云侧 MVP 完成，端侧 MVP 待启动） |

### Muse 仓内部缺口（按依赖顺序）

| # | 缺失项 | 依赖 | 工作量估算 |
|---|---|---|---|
| 1 | `android/build.gradle.kts` + `settings.gradle.kts` + `gradle.properties` | JDK 17 + Gradle 8.4 | ~200 行 |
| 2 | `android/gradle/wrapper/`（gradlew + jar + properties） | Gradle 8.4 | ~5 MB（jar） |
| 3 | `android/gradle/libs.versions.toml`（版本目录） | 无 | ~50 行 |
| 4 | `android/app/build.gradle.kts` + Compose 壳 | Hilt + Compose BOM | ~300 行 |
| 5 | `android/app/src/main/AndroidManifest.xml` | 无 | ~50 行 |
| 6 | `android/app/src/main/kotlin/com/muse/MainActivity.kt` + Application | Hilt | ~100 行 |
| 7 | `android/core/hongyuan/build.gradle.kts` + AAR 依赖 + Kotlin 封装 | HongyuanSDK.kt | ~500 行 |
| 8 | `android/core/protocol/`（Persona/Session/Message/SyncRecord data class） | SPEC §4 | ~400 行 |
| 9 | `android/core/memory/`（Room + SQLCipher schema + DAO + Repository） | SQLCipher | ~800 行（含 DDL） |
| 10 | `android/core/persona/`（Persona Engine + 切换逻辑） | core/protocol/ | ~300 行 |
| 11 | `android/core/inference/`（Router + 三路决策） | core/hongyuan/ | ~400 行 |
| 12 | `android/feature/chat/`（Compose UI + 流式渲染） | core/* | ~600 行 |
| 13 | `android/feature/settings/`（persona 切换 UI） | core/persona/ | ~200 行 |
| 14 | 本地 llama.cpp 集成（llama-android dep + 模型权重下载脚本） | 模型 4GB+ | ~300 行（含 build.gradle 配置） |
| 15 | `proguard-rules.pro`（项目级 + 合并 hongyuan-sdk consumer-rules） | R8 | ~100 行 |
| 16 | 单元测试（persona/memory/inference 单元） | JUnit + Mockk | ~600 行 |
| 17 | Compose UI 测试（chat 渲染、persona 切换） | Compose UI Test | ~300 行 |
| 18 | 隐私测试（明文泄漏检测、SQLCipher 加密往返、BIP39 派生） | tester rein | ~400 行 |

**总计**：~5500 行 Kotlin + ~1500 行 Gradle/KTS + ~500 行 SQLCipher schema + ~200 行 proguard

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
   - 首选 Qwen3-1.7B-Instruct（端侧 1.7B 量级，中文友好，Apache-2.0）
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

M2 MVP 完成的判定：

- [ ] `./gradlew :app:installDebug` 在 arm64 设备装机成功
- [ ] 应用启动显示 "HongyuanSDK loaded: hongyuan-sdk-40.2.0"
- [ ] feature/chat 输入 → 收到 fast_path 推理结果
- [ ] feature/settings 切换 persona → 上下文正确切换
- [ ] 杀进程 → 重启 → 输入相关问题 → 记忆带回
- [ ] 单元测试覆盖率 ≥ 60%
- [ ] 隐私测试：无明文泄漏、SQLCipher 加密往返通过、BIP39 派生一致
- [ ] 断网验证：飞行模式下完整流程跑通
- [ ] CHANGELOG.md 记录 M2 完成条目
- [ ] tester rein 隐私关卡通过

---

## 参考

- 边界判定：[`ARCHITECTURE_BOUNDARIES.md`](ARCHITECTURE_BOUNDARIES.md)
- 协议 spec：[`api-protocol.md`](api-protocol.md)
- 加密落地：[`architecture/crypto-spec.md`](architecture/crypto-spec.md)
- 推理路由：[`architecture/inference-routing.md`](architecture/inference-routing.md)
- 数据模型：[`architecture/data-model.md`](architecture/data-model.md)
- 基座 JNA 绑定：[`../../GrandSource/bindings/kotlin/HongyuanSDK.kt`](../../GrandSource/bindings/kotlin/HongyuanSDK.kt)
- 桌面冒烟参考：[`../../GrandSource/sdkshared/smoke/Smoke.java`](../../GrandSource/sdkshared/smoke/Smoke.java)
