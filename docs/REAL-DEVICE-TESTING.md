# Muse 真机测试环境与流程配置(REAL-DEVICE-TESTING)

> 建立日期:2026-10-07。适用对象:需要在**物理 Android 设备**上对 Muse(灵犀)做功能验证、自动化测试与发布前回归的开发/测试人员。
> 基线:Muse `aeea84f`(+`3b056ad` docs)/ GrandSource `29f0fa5` / AAR `v45.33.0` sha `054983b6…dc73`。
> 配套文档:[RELEASE-CHECKLIST.md](RELEASE-CHECKLIST.md)(发布保留项与发版回归)、[Hongyuan-CABI-gaps.md](Hongyuan-CABI-gaps.md)(联调契约)。
>
> 说明:本仓库日常验证以模拟器优先(AVD `muse_test`,见记忆/会话记录);本文面向真机场景 —— ABI、性能、生物识别、真实网络等只有真机能覆盖的维度。所有命令均在本机(Git Bash,Windows)实测过。

---

## 1. 环境配置

### 1.1 设备侧要求

| 项 | 要求 | 说明 |
|---|---|---|
| ABI | **arm64-v8a** | 主力 ABI;当前 APK 双 ABI 全量打包(见 §6 已知问题#3) |
| Android 版本 | **13(API 33)+** | minSdk=33(`:core:plugin` 需要 EdEC API);compileSdk/targetSdk=35 |
| 开发者选项 | 开启 → 打开"USB 调试" | 设置 → 关于手机 → 连续点击"版本号"7 次 |
| 锁屏凭据 | 建议录入指纹/密码 | 生物识别门控(BiometricGate)在真机上才真实生效;无凭据时走 NOBIO 降级 |
| 存储余量 | **≥ 6GB** | 模型 qwen2.5-1.5b Q4 ≈ 1.1GB + SQLCipher 库 + instrumented 测试安装卸载开销;存储满时 `install -r` 会**静默失败**(查 `dumpsys package com.muse.app.debug \| grep lastUpdateTime` 确认是否真装上) |
| 内存 | ≥ 6GB | 1.5B Q4 模型端侧推理 + 系统占用 |

### 1.2 宿主侧(Windows,本机实配)

| 项 | 路径/版本 |
|---|---|
| adb | `E:\dev\android-sdk\platform-tools\adb.exe`(**注意 PATH 里还有 `D:\android\sdk` 一份,统一用 E 盘这份**) |
| NDK | `E:\dev\android-sdk\ndk\26.1.10909125`(仅重编 AAR/插件 .so 时需要) |
| Gradle | `E:\dev\gradle-8.4`(系统 gradle;Muse 自身用 wrapper) |
| JDK | 17+(AGP 8.x 硬要求) |
| Go | 1.25+ 与 MinGW gcc(仅重编基座 AAR 时需要;`CGO_ENABLED` 本机 shell 默认 0,见 §6 #1) |
| 模拟器(对照) | AVD `muse_test`(API 34,x86_64),`ANDROID_AVD_HOME=E:\dev\.android\avd` |

### 1.3 依赖服务与产物

| 依赖 | 用途 | 真机获取方式 |
|---|---|---|
| **MuseCloud 服务** | 注册/登录/云同步(注册登录是进 App 的唯一入口,登录页"稍后"只是分隔线装饰) | 三选一:①USB `adb reverse`(推荐,§4.2);②宿主机局域网 IP 直连(需重打包改 `MUSE_CLOUD_BASE_URL`,并关防火墙拦 18080);③公网部署地址(发布形态) |
| **本地模型 GGUF** | 本地推理档;`:core:llama` instrumented 硬前置 | `Muse/models/qwen2.5-1.5b-instruct-q4_k_m.gguf`(1.1GB);instrumented 用 `adb push` 到设备 `/data/local/tmp/`,App 内使用走"设置 → AI 模型"导入/下载 |
| **鸿元 AAR** | 全部基座能力 | 已钉扎在 `android/core/hongyuan/libs/hongyuan-sdk.aar`;重编流程见 §5 |

---

## 2. 打包与安装

### 2.1 构建(每次构建自动跑双守卫)

```bash
cd /e/mm-project/ai-project/Muse/android
./gradlew :app:assembleDebug
```

- 构建链自动执行 `checkAarIntegrity`(AAR sha256 对比 `libs/HONGYUAN_AAR_SHA256.txt`,不匹配即 fail)与 `checkJnaContractAlign`(绑定面 vs 基座 contract_test.go 黄金面 81,缺失仅 WARN)。
- 产物:`app/build/outputs/apk/debug/app-debug.apk`;release 同理 `assembleRelease`(R8 已跑通;**注意** release 混淆包至今未做过真机运行时验证,见 §6 #6)。

### 2.2 安装

```bash
export MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL="*"
adb install -r "E:\mm-project\ai-project\Muse\android\app\build\outputs\apk\debug\app-debug.apk"
```

- **坑(实锤)**:Windows adb 不认 Git Bash 的 `/e/...` 路径,本地路径必须 Windows 风格;`MSYS_NO_PATHCONV=1` 防止远端路径(`/data/...`)被改写成 `D:/Program Files/Git/...`。
- 签名不一致(如 debug ↔ release 切换)时 `install -r` 会失败:先 `adb uninstall com.muse.app.debug`。
- release 签名:仓库内 `android/keystore.properties` + `android/muse-release-production.jks`(不入 git);未配置 `MUSE_RELEASE_*` 时**静默回退 debug 签名**(仅 taskGraph warn)——发版必须核对签名。

### 2.3 启动与登录态

```bash
adb shell am start -n com.muse.app.debug/com.muse.app.MainActivity
```

- 冷启动:已登录 → 直达聊天;未登录 → 登录/注册页(注册需要 MuseCloud 可达,§4.2)。
- 已注册的测试账号(模拟器):`muse.smoke@test.local`;真机建议新注册专用账号。

---

## 3. 自动化测试流程(instrumented)

基线:根级 `connectedDebugAndroidTest` **105 用例全绿**(hongyuan 38 + example-plugin 35 + plugin 19 + memory 3 + llama 4 + app 6),32 分钟级(含 llama 真推理)。

### 3.1 前置准备

```bash
# ① 确认设备与 ABI
adb devices && adb shell getprop ro.product.cpu.abi   # 期望 arm64-v8a

# ② 推模型(llama 4 用例硬前置;缺失时报 "no .gguf in /data/local/tmp/")
export MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL="*"
adb push "E:\mm-project\ai-project\Muse\models\qwen2.5-1.5b-instruct-q4_k_m.gguf" "/data/local/tmp/"
```

> 模型家族铁律:`:core:llama` 测试按 **Qwen2.5(ChatML)** 设计;推 tinyllama(Zephyr)会导致 `test4_chatml_template_reply_quality` 必挂(英文回复)。GGUF 文件名 ≠ 模板家族。

### 3.2 执行

```bash
cd /e/mm-project/ai-project/Muse/android
./gradlew connectedDebugAndroidTest          # 全模块
./gradlew :core:hongyuan:connectedDebugAndroidTest   # 仅基座契约面(38 用例,~30s,适合 AAR 变更后快验)
```

- 结果:各模块 `build/outputs/androidTest-results/connected/debug/TEST-*.xml`(`tests/failures/errors` 属性);用例内 `println` 不进 XML,失败详情才进 `<failure>` 节点。
- 真机与模拟器差异预期:llama 用例耗时显著变长(真机 CPU/热节流),hongyuan 契约面用例耗时相近;其余套件无设备差异。

### 3.3 JVM 单测(无设备依赖)

```bash
./gradlew testDebugUnitTest    # 全仓;example-plugin 的 ELF 校验需先 externalNativeBuildRelease 出双 ABI .so
```

---

## 4. 手工功能冒烟流程

### 4.1 离线主链路(不依赖任何服务)

1. 安装启动 → 登录页 → 注册(需 §4.2)/已有账号登录
2. 首次进入 → 12 词助记词备份(3 页翻页 + 勾选"已抄写")
3. 聊天页发消息 → 收回复 + 徽标(`AI 生成 · <路径> · 本地`)
4. **PRIVATE 档**:设置切 PRIVATE 人格后发消息 → 确认无网络请求(数据不出设备,双层防御:OFFLINE 槽位 + provider 首行拦截)
5. **断网**:开飞行模式后发消息 → 仍应走本地档(Sprint 59.6 起 `isOffline` 为真实 ConnectivityManager 检测)
6. 设置 → 推理状态屏:核对三档 dispatcher 状态与当前模型徽标

### 4.2 MuseCloud 接通(注册/登录/同步)

USB 开发模式(推荐,不依赖局域网/防火墙):

```bash
# 宿主机起服务(用仓库内 CGO 构建;预编译 muse-cloud.exe 是 CGO_ENABLED=0,sqlite 不可用)
cd /e/mm-project/ai-project/MuseCloud
./muse-cloud-cgo.exe server -c config/settings.dev.yml --db-driver sqlite   # 监听 :18080
curl http://localhost:18080/internal/healthz    # 期望 200

# 设备侧端口反解:设备的 localhost:8443 → 宿主 18080
export MSYS_NO_PATHCONV=1
adb reverse tcp:8443 tcp:18080 && adb reverse --list
```

App 内 `MUSE_CLOUD_BASE_URL` 编译期写死 `http://localhost:8443/` —— 经 reverse 后正好像素级复现模拟器行为。手工 UI 要点(实锤):键盘弹出后 Compose 表单整体上移,**点输入框前必须重新 `uiautomator dump` 取坐标**;`adb shell input text` 的空格要写 `%s`;注册需勾选协议复选框(按钮才会亮)。

### 4.3 云端档(BYO 直连厂商)

设置 → AI 模型 → 云端直连:填厂商(`openai-compat`/`deepseek`/`anthropic`/`ollama` 枚举,**拼错会落到 echo 占位**)+ 模型名 + API key(Keystore AES-256-GCM 存储)→ "测试连接"。
Sprint 60 起 `testConnection` 先查 `isRemoteReal()`:echo 占位会如实报"remote 槽未激活为真 provider",不再假阳性。启用后发消息,徽标应显示云端档;流式回复中途退出页面不应崩(基座流资源由 NonCancellable 清理,Sprint 60 H1)。

---

## 5. 基座 AAR 变更时的同步流程(真机验证前置)

```bash
# ① 基座重编(版本可覆盖;双 ABI;自动断言 export 数=黄金契约 81)
cd /e/mm-project/ai-project/GrandSource
export ANDROID_NDK_HOME="E:\dev\android-sdk\ndk\26.1.10909125" ANDROID_HOME="E:\dev\android-sdk"
export HONGYUAN_VERSION="45.33.0"    # 默认 45.33.0;发版时由 owner 定版号
export PATH="/e/dev/gradle-8.4/bin:$PATH"
bash build/android/build-aar.sh --abi arm64-v8a,x86_64

# ② 同步到 Muse 并重钉
cp dist/hongyuan-sdk.aar ../Muse/android/core/hongyuan/libs/
cd ../Muse/android/core/hongyuan
sha256sum libs/hongyuan-sdk.aar      # 取新 sha,更新 libs/HONGYUAN_AAR_SHA256.txt
#   (真 pin 文件在 libs/ 下,末行格式 "<sha>  hongyuan-sdk.aar";模块根还有个陈旧同名散文件,勿混淆)

# ③ 快验:守卫 + 基座契约面 instrumented
cd ../../ && ./gradlew :core:hongyuan:checkAarIntegrity :core:hongyuan:connectedDebugAndroidTest
```

---

## 6. 已知问题与坑(全部实锤)

1. **本机 shell `CGO_ENABLED=0`**:基座 `sdkshared` 是独立 Go module 且源码带 `//go:build cgo`——测试必须 `cd sdkshared && CGO_ENABLED=1 go test .`;根目录 `go test ./...` **不含**它。sqlite 驱动同样依赖 CGO(预编译 muse-cloud.exe 不可用,要用 `muse-cloud-cgo.exe`)。
2. **adb 路径双坑**:Windows adb 不认 `/e/...` 本地路径;Git Bash 会把 `/data/...` 远端路径改写为 `D:/Program Files/Git/...`。统一 `export MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL="*"` + 本地路径用 `E:\` 风格。
3. **APK 体积/ABI**:当前双 ABI 全量打包(141.7MB release),且含 5 个废 ABI 残留与桌面版 argon2 二进制;arm64-only 可减半(约 65-75MB)——splits 未配置,真机装的是含 x86_64 的全量包(不影响功能,影响体积)。
4. **NSC 明文与自签 CA**:`network_security_config.xml` 目前只信任 muse_cloud_ca 自签 CA(系统 CA 被注释)——JVM 层到公网站点的 HTTPS 握手会失败、`http://`(非 localhost)模型下载被静默阻断;BYO 云端流量走基座 Go 层**不受 NSC 约束**。真机上"模型下载失败"先查这里。
5. **输入框 UI 自动化**:键盘弹出后 Compose 表单整体上移,坐标必须现dump现用;`input text` 空格=`%s`,中文输入不可靠(用英文或切换 ADB 键盘)。
6. **release 混淆包零运行时验证**:R8/JNA keep 规则齐全(consumer-rules 三件套),判定"预计能跑",但 105 用例全是 debug 包验证——**真机发布前必须装 release 包跑一遍 §4 冒烟**(这是当前最大的未知数)。
7. **`install -r` 静默失败**:设备存储满时无报错不更新,装完核对 `lastUpdateTime`。
8. **AAR pin 文件有两个**:`core/hongyuan/libs/HONGYUAN_AAR_SHA256.txt`(真,含版本履历注释)与 `core/hongyuan/HONGYUAN_AAR_SHA256.txt`(陈旧散文件)。更新时改 libs/ 下那个。

---

## 7. 命令速查

```bash
# 环境
export MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL="*"
ADB=E:/dev/android-sdk/platform-tools/adb.exe

# 构建/安装/启动
cd /e/mm-project/ai-project/Muse/android && ./gradlew :app:assembleDebug
$ADB install -r "E:\mm-project\ai-project\Muse\android\app\build\outputs\apk\debug\app-debug.apk"
$ADB shell am start -n com.muse.app.debug/com.muse.app.MainActivity

# 测试
$ADB push "E:\mm-project\ai-project\Muse\models\qwen2.5-1.5b-instruct-q4_k_m.gguf" "/data/local/tmp/"
./gradlew connectedDebugAndroidTest                 # 全量 105
./gradlew :core:hongyuan:connectedDebugAndroidTest  # 基座契约面 38
./gradlew testDebugUnitTest                          # JVM 全仓

# MuseCloud(USB 开发模式)
cd /e/mm-project/ai-project/MuseCloud && ./muse-cloud-cgo.exe server -c config/settings.dev.yml --db-driver sqlite &
$ADB reverse tcp:8443 tcp:18080

# 日志
$ADB logcat -c && $ADB logcat | grep -iE "muse|hongyuan|llama"
```
