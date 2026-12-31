# Muse 测试指南(模拟器 + 真机)

> 更新日期:2026-12-31。适用对象:对 Muse(灵犀)做功能验证、自动化测试与发布前回归的开发/测试人员。
> 基线:`main` @ `46a88ff`(Sprint 62 + 12-24 本地细节修复包)。
> 配套:[RELEASE-CHECKLIST.md](RELEASE-CHECKLIST.md)(发版保留项与回归清单)、
> [MULTIMODAL-TESTING.md](MULTIMODAL-TESTING.md)(图片/语音专项)、
> [Hongyuan-CABI-gaps.md](Hongyuan-CABI-gaps.md)(基座联调契约)。

**当前测试基线(2026-12-31 实测)**:

| 套件 | 用例数 | 耗时 | 依赖 |
|---|---|---|---|
| instrumented 合计 | **121**(117 执行 + 4 跳过) | ~1h10m(模拟器,含记忆效用评测 25min) | 设备 + GGUF fixture |
| ├ `:core:hongyuan` | 38 | ~30s | 无 |
| ├ `:example-plugin` | 35 | ~1min | 无 |
| ├ `:core:plugin` | 15(4 跳过) | ~30s | 无 |
| ├ `:app` | 14 | ~1min | 无 |
| ├ `:core:llama` | 8 | ~4min | **GGUF + 投影器** |
| ├ `:core:local` | 5 | ~1min | **GGUF + 投影器 + 语音样本** |
| ├ `:core:inference` | 3 | ~25min | **GGUF** |
| └ `:core:memory` | 3 | ~20s | 无 |
| JVM 单测合计 | **575**(72 个结果文件;499 执行 + 76 跳过) | ~2min | example-plugin 需先出双 ABI .so |

> 跳过的 76 个是环境门禁,不是失败:`:core:hongyuan` 的 JNA 用例(54)需要 native .so、
> `:feature:sync` 的 Keystore 用例(22)需要 Android,二者在纯 JVM 上必然跳过。
> instrumented 另有 4 个 `Ed25519AndroidTest` 跳过 —— 该 emulator 镜像不含 Ed25519 JCA
> provider,用例用 `Assume` 跳过而非失败。**统计时按"执行/跳过"分开数,别把跳过算进全绿。**
> 2026-12-31 实测补充:
> - fixture 必须是真实文件:`/data/local/tmp/chat.gguf` 若是指向 `llm/` 的符号链接,app 进程
>   `File.isFile` 判为 false(`:core:llama` 6 用例报 "no .gguf");用真实文件或把模型 `mv` 到该路径。
> - 无测试源码的 `:feature:persona` / `:feature:settings` 空测试包在 headless 模拟器(`-no-window`)上
>   会卡住 instrumentation 进程(0 用例),需 `am force-stop` 跳过;其余模块不受影响。
> - `MuseAsrInstrumentedTest` / `*BatteryInstrumentedTest` 缺对应 fixture 时用例内部自跳过并仍计为通过,
>   汇报时要注明未真正执行;`/data/local/tmp/llm/` 为空时电池/效用基准自动跳过。

> 注意:**不能只看 `:core:llama`/`:core:local` 绿就说端侧没问题**,这两套依赖 fixture,
> fixture 缺失时会报"缺少 fixture"而不是"用例通过"。

---

## 1. 环境配置

### 1.1 设备侧

| 项 | 要求 | 说明 |
|---|---|---|
| ABI | 真机 **arm64-v8a**;模拟器 x86_64 | APK 双 ABI 全量打包 |
| Android | 13(API 33)+ | minSdk=33,compileSdk/targetSdk=35 |
| 存储余量 | **≥ 6GB** | 模型 + SQLCipher 库 + instrumented 装卸开销;满时 `install -r` 静默失败 |
| 内存 | ≥ 6GB | 端侧推理 + 系统占用 |

### 1.2 宿主侧(Windows + Git Bash)

项目的重头资产**全部在 E 盘**,C 盘只放系统:

| 项 | 路径/版本 |
|---|---|
| adb | `E:\dev\android-sdk\platform-tools\adb.exe`(PATH 里另有一份 `D:\android\sdk`,统一用 E 盘这份) |
| Android SDK | `ANDROID_HOME=E:\dev\android-sdk` |
| Gradle 缓存 | `GRADLE_USER_HOME=E:\dev\.gradle-home`(**别让它落到 C 盘**) |
| 模拟器 AVD | `ANDROID_AVD_HOME=E:\dev\.android\avd`(约 28GB),AVD 名 `muse_test_34`(API 34) |
| NDK | `E:\dev\android-sdk\ndk\26.1.10909125` |
| JDK | 17+(AGP 8.x 硬要求) |
| Go | 1.25+ 与 MinGW gcc(仅重编基座 AAR) |
| **GGUF 模型源** | **`E:\dev\llm-models\`** ← 唯一权威来源 |

> ⚠️ `Muse/models/` 里还有 qwen2.5 / tinyllama / qwen1_5 几个早期模型和三个 `.so`,
> **不是当前测试用的**。当前生产模型与多模态投影器都在 `E:\dev\llm-models\`。

> ⚠️ **启动模拟器必须显式给内存,否则 fixture 用例会被 OOM 打断**:
> `muse_test_34.avd/config.ini` 里 `hw.ramSize=1536M`,直接 `emulator -avd muse_test_34`
> 起只有约 2.5GB / 可用约 1GB,ASR 换入换出(峰值约 1GB 权重)必挂。要带:
> ```bash
> export ANDROID_AVD_HOME='E:\dev\.android\avd'
> "$ANDROID_HOME/emulator/emulator.exe" -avd muse_test_34 -no-snapshot-load -memory 6144 -no-boot-anim
> ```
> 不设 `ANDROID_AVD_HOME` 会报 `Unknown AVD name [muse_test_34]`。
> userdata(`userdata-qemu.img.qcow2`)跨重启保留,已注册的账号不会丢。

### 1.3 测试 fixture(必须手动准备,不入仓库)

所有 fixture 统一命名,放 `/data/local/tmp/`:

```bash
export MSYS_NO_PATHCONV=1
M=E:/dev/llm-models
D=/data/local/tmp

# 聊天模型 + 它的投影器(视觉测试必需)
adb push "$M/qwen35-0.8b-q4km.gguf"  $D/chat.gguf           # 532MB
adb push "$M/mmproj-q35-08b.gguf"    $D/chat-mmproj.gguf    # 196MB

# 语音包(ASR 换入换出测试必需)
adb push "$M/qwen3-asr-06b-q8.gguf"  $D/qwen3-asr-06b-q8.gguf        # 767MB
adb push "$M/qwen3-asr-06b-mmproj.gguf" $D/qwen3-asr-06b-mmproj.gguf  # 204MB

# 语音样本与探测图
adb push "$M/muse_voice2.wav"   $D/voice.wav
adb push "<任意带小字的截图>"   $D/probe.png
adb push "<任意带小字的截图>"   $D/vision_probe.png
```

**为什么必须统一命名**:模拟器 `/data` 分区只有 **5.8GB**。早期各测试用各自的文件名
(`q.gguf`/`mp.gguf`/`chat.gguf`),两套 fixture 同时存在就装不下,全仓回归根本跑不起来。
统一命名后一套 fixture(约 1.7GB)即可覆盖全部多模态测试。

---

## 2. 构建与安装

```bash
cd /e/mm-project/ai-project/Muse/android
./gradlew :app:assembleDebug
```

> ⚠️ **只能跑 `:app:assembleDebug`**。根目录 `assembleDebug` 会炸 `:core:plugin` 的
> `bundleDebugAar`。

构建链自动执行 `checkAarIntegrity`(AAR sha256 对比,不匹配即 fail)与
`checkJnaContractAlign`(基座黄金面 81,缺失仅 WARN)。

### 安装后必须核对 md5

```bash
adb install -r "E:\mm-project\ai-project\Muse\android\app\build\outputs\apk\debug\app-debug.apk"
P=$(adb shell "pm path com.muse.app.debug" | tr -d '\r' | sed 's/package://')
echo "local =$(md5sum <apk> | cut -d' ' -f1)"
echo "remote=$(adb shell md5sum "$P" | cut -d' ' -f1 | tr -d '\r')"
```

**`install -r` 在存储满时可能"成功"但实际没装上**,这两个 md5 必须一致才算装成功。

---

## 3. 自动化测试

```bash
# 全量
./gradlew connectedDebugAndroidTest :core:llama:connectedDebugAndroidTest testDebugUnitTest

# 快验(无 fixture 依赖,30 秒内出结果)
./gradlew :core:hongyuan:connectedDebugAndroidTest

# 只跑多模态/语音
./gradlew :core:llama:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.muse.local.AsrSlotSwapInstrumentedTest
```

结果 XML 在各模块 `build/outputs/androidTest-results/connected/debug/TEST-*.xml`。
用例里的 `println` 不进 XML,要看耗时数据得读 `adb logcat`。

> ⚠️ **改了 Hilt 绑定或 DI 作用域后,`:app:compileDebugKotlin` 可能报 `UP-TO-DATE` 假绿** ——
> KSP 增量不会因为注解变更而重跑,生成的 Dagger 组件会落后好几小时。
> 验证 DI 图必须 `--rerun`:
> ```bash
> ./gradlew :app:kspDebugKotlin --rerun
> ./gradlew :app:hiltJavaCompileDebug --rerun
> grep -n "DoubleCheck.provider" app/build/generated/hilt/component_sources/debug/com/muse/app/DaggerMuseApp_HiltComponents_SingletonC.java
> ```

---

## 4. 手工功能冒烟

### 4.1 离线主链路

1. 启动 → 登录/注册(注册需 MuseCloud 可达,§4.2)
2. 首次进入 → 12 词助记词备份(3 页翻页 + 勾选"已抄写")
3. 聊天页发消息 → 收回复 + 徽标(`AI 生成 · <路径> · 本地`)
4. **PRIVATE 档**:切 PRIVATE 人格后发消息 → 确认无网络请求
5. **断网**:开飞行模式后发消息 → 仍走本地档
6. **横幅一致性**:徽标显示 `qwen35-0.8b · 本地` 时,**不能**同时出现
   "未检测到可用本地模型"横幅。两者矛盾 = `MuseLocalProvider` 被重复注入(见 §6 #13)

### 4.2 多模态(图片 / 语音)

见 [MULTIMODAL-TESTING.md](MULTIMODAL-TESTING.md)。

### 4.3 MuseCloud 接通

```bash
cd /e/mm-project/ai-project/MuseCloud
./muse-cloud-cgo.exe server -c config/settings.dev.yml --db-driver sqlite   # :18080
adb reverse tcp:8443 tcp:18080
```

### 4.4 云端档

设置 → AI 模型 → 云端直连 → 测试连接。`testConnection` 会先查 `isRemoteReal()`,
echo 占位会如实报错而非假阳性。

---

## 5. 基座 AAR 变更流程

```bash
cd /e/mm-project/ai-project/GrandSource
export ANDROID_NDK_HOME="E:\dev\android-sdk\ndk\26.1.10909125" ANDROID_HOME="E:\dev\android-sdk"
export HONGYUAN_VERSION="45.33.0"
bash build/android/build-aar.sh --abi arm64-v8a,x86_64

cp dist/hongyuan-sdk.aar ../Muse/android/core/hongyuan/libs/
cd ../Muse/android/core/hongyuan && sha256sum libs/hongyuan-sdk.aar   # 更新 libs/HONGYUAN_AAR_SHA256.txt
cd ../../ && ./gradlew :core:hongyuan:checkAarIntegrity :core:hongyuan:connectedDebugAndroidTest
```

---

## 6. 已知坑(全部实锤)

### 构建 / 版本控制

1. **`:app:compileDebugKotlin` 报 `UP-TO-DATE` 假绿**:改 Hilt 作用域后 KSP 增量不重跑,
   生成的 Dagger 组件落后数小时。必须 `--rerun` 后再核对生成代码。
2. **用 python 改文件会把 CRLF 转成 LF**:造成整个文件被重写的噪声 diff。
   要按二进制读写(`io.open(p,'rb')` + 显式 `\r\n` 转换),或在写回后统一还原行尾。
   提交前用 `git show --numstat` 核对有没有异常大的整文件 diff。

### adb / 路径

3. **Windows adb 不认 `/e/...` 本地路径**,要用 `E:\...` 风格。
4. **Git Bash 会把远端路径 `/data/...` 改写成 `D:/Program Files/Git/...`** ——
   统一 `export MSYS_NO_PATHCONV=1`。
5. **远端路径用双斜杠 `//data/...` 会被当 UNC**,报 `remote fchorn failed` 或
   `secure_mkdirs failed`。用单斜杠 `/data/...`。
6. **`adb install -r` 可能静默不生效**,装完必须 md5sum 核对。
7. **Android 14 scoped storage 拒绝 app 直读 `/sdcard` 顶层**
   (logcat: `MediaProvider: Permission to access file ... is denied`)。
   测试样本放 `/data/local/tmp` 或 app 自己的 `getExternalFilesDir`。

### 测试基础设施

8. **`connectedAndroidTest` 结束会卸载测试包**,连带删除
   `Android/data/<测试包>/` 下的文件 —— 所以 fixture 放那里会"跑一次就消失"。
   更糟的是卸载之后 adb 无权重建那个目录,下一轮只能报 `secure_mkdirs failed`。
   **统一放 `/data/local/tmp`**(不会被卸载清掉)。
9. **模拟器 `/data` 分区只有 5.8GB**:多套大模型 fixture 装不下,会导致
   `INSTALL_FAILED_INSUFFICIENT_STORAGE` 或 `No space left on device`。
   `adb shell rm -f /data/local/tmp/*.gguf` 可临时腾出约 2.3GB。
   **实测(2026-10-13):根级 `connectedDebugAndroidTest` 一把跑会撞这个坑** ——
   前面的模块跑完即卸载腾地,后面的模块装测试 APK 时就 `INSTALL_FAILED_INSUFFICIENT_STORAGE`
   而**不是测试失败**(gradle 报 `Task :xxx:connectedDebugAndroidTest FAILED` 但该模块结果 XML 里
   `tests=0`)。判定方法:看 `androidTest-results/.../TEST-*.xml` 的 `tests` 是不是 0。
   补救(不动 fixture):先清掉命名统一前遗留的 `/data/local/tmp/llm/minicpm4-0.5b.gguf`(约 272MB,
   权威副本在 `E:\dev\llm-models\minicpm4-0.5b.gguf`),再把失败模块**分批**重跑:
   ```bash
   ./gradlew :app:connectedDebugAndroidTest :core:inference:connectedDebugAndroidTest \
             :feature:chat:connectedDebugAndroidTest :feature:persona:connectedDebugAndroidTest \
             :feature:settings:connectedDebugAndroidTest :feature:splash:connectedDebugAndroidTest
   ```
10. **模型铁律:GGUF 文件名 ≠ 模板家族**。`:core:llama` 的
    `test4_chatml_template_reply_quality` 按 Qwen 系列设计,推 tinyllama(Zephyr 格式)必挂。

### 端侧运行时

11. **Qwen3.5-0.8B 的 mmproj 只吃图片不吃音频**,报
    `This model does not support audio input`。语音必须换入 Qwen3-ASR 那对文件。
12. **ASR 模型会抢占聊天槽**:`resolveModelPath()` 兜底规则是"选中 > 默认名 > 最大的
    gguf",ASR(804MB)比聊天模型(532MB)大,装完语音包首次启动会加载错模型。
    `listModels`/`resolveModelPath` 已排除 ASR 包文件,新增语音包时要同步更新
    `AsrModelCatalog`。
13. **`MuseLocalProvider` 必须 `@Singleton`**:漏掉时 Dagger 给每个注入点各造一个实例,
    而 native 模型是 JNI 文件级 static 全局共享 —— 推理照常能跑,但 UI 侧实例的
    `loadedState` 永远 false,对着真实可用的模型谎报"未检测到本地模型"。
14. **native 死循环(multimodal 后接文本生成)**:mtmd 视觉/ASR pass 会把 hybrid memory
    写脏,`llama_memory_clear` 清不干净,后续 prefill 的 `llama_decode` 无限自转
    (CPU 满载、无日志、不返回)。已在 `muse_llama_jni.cpp` 的
    `reset_context_after_mtmd()` 根治(多模态进出口都重建 context,约 30–37ms)。
15. **卸载后再加载会静默失败**:`nativeUnload` 会 `llama_backend_free()` 并把 `g_inited`
    置 false,而 `nativeLoadModel` 开头是 `if (!g_inited) return -1`。
    换模型前后必须重新 `init()`。
16. **换模型前必须先卸载**:`nativeLoadModel` 开头还有 `if (g_model) return -2`。

### 环境 / 签名

17. **本机 shell `CGO_ENABLED=0`**:基座 `sdkshared` 是独立 Go module 且源码带
    `//go:build cgo`,测试必须 `cd sdkshared && CGO_ENABLED=1 go test .`。
18. **NSC 只信任 muse_cloud_ca 自签 CA**:JVM 层访问公网 HTTPS 会失败、
    `http://`(非 localhost)模型下载被静默阻断。
19. **release 混淆包至今零运行时验证**:105→110 用例全是 debug 包验证,
    真机发布前必须装 release 包跑一遍 §4 冒烟。
20. **AAR pin 文件有两个**,`core/hongyuan/libs/HONGYUAN_AAR_SHA256.txt` 是真的,
    `core/hongyuan/HONGYUAN_AAR_SHA256.txt` 是陈旧散文件。

---

## 7. 命令速查

```bash
export MSYS_NO_PATHCONV=1
ADB=E:/dev/android-sdk/platform-tools/adb.exe
M=E:/dev/llm-models

cd /e/mm-project/ai-project/Muse/android

# 构建 / 安装 / 启动
./gradlew :app:assembleDebug
$ADB install -r "E:\mm-project\ai-project\Muse\android\app\build\outputs\apk\debug\app-debug.apk"
$ADB shell am start -n com.muse.app.debug/com.muse.app.MainActivity

# fixture
$ADB push "$M/qwen35-0.8b-q4km.gguf" /data/local/tmp/chat.gguf
$ADB push "$M/mmproj-q35-08b.gguf"    /data/local/tmp/chat-mmproj.gguf
$ADB shell "rm -f /data/local/tmp/*.gguf"        # 设备空间告急时

# 测试
./gradlew connectedDebugAndroidTest    # 全量 instrumented
./gradlew testDebugUnitTest            # JVM 全仓

# 日志
$ADB logcat -c && $ADB logcat | grep -aE "MuseLocalProvider|muse_llama|multimodal:|ASR "
```