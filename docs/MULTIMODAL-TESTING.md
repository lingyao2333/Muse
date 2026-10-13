# 端侧多模态测试指南(图片 / 语音)

> 更新日期:2026-10-13。适用对象:验证 Muse 端侧图片理解与语音输入链路的开发者。
> 上级文档:[TESTING-GUIDE.md](TESTING-GUIDE.md)(通用环境、构建、已知坑)。
> 基线:Sprint 61 采集层 + 单槽 ASR 换入换出。

---

## 1. 架构:一个槽,两套模型

Muse 的 llama 层是 **JNI 文件级 static 全局**(`g_model` / `g_ctx` / `g_mtmd`),
**同一时刻只挂一个模型 + 一个投影器**。这决定了整个多模态链路的形态。

```
常驻:  qwen35-0.8b.gguf (532MB) + qwen35-0.8b-mmproj.gguf (196MB) = 0.73GB
       └─ 文本对话 + 图片理解(mmproj 只吃图片)

语音:  按需换入 qwen3-asr-06b-q8.gguf (767MB) + qwen3-asr-06b-mmproj.gguf (204MB)
       └─ 转写 → 换回常驻模型 → 继续对话
```

**为什么不做成双模型常驻**:常驻要 0.53 + 0.20 + 0.80 = **1.53GB**,超 owner 定的
1GB 红线。**为什么不换 Qwen2.5-Omni**:整包 3.64GB,是红线的 3.6 倍。

### 换入换出实测代价(x86_64 模拟器,2026-10-13)

| 阶段 | 耗时 |
|---|---|
| 换出聊天模型 | 153ms |
| 换入 ASR | 2307ms |
| ASR 转写推理 | 5806ms |
| 换回聊天模型 | 2179ms |
| **搬运合计** | **4.6 秒** |
| 语音一次总延迟 | 约 10.5 秒 + 后续对话生成 |

真机(ARM)应显著更快,**待复测**。这个数字是当初评估"要不要上多槽"的唯一决策依据:
多槽能让这 4.6 秒归零,但常驻内存涨到 1.53GB。

---

## 2. Fixture

```bash
export MSYS_NO_PATHCONV=1
M=E:/dev/llm-models
D=/data/local/tmp

adb push "$M/qwen35-0.8b-q4km.gguf"       $D/chat.gguf
adb push "$M/mmproj-q35-08b.gguf"         $D/chat-mmproj.gguf
adb push "$M/qwen3-asr-06b-q8.gguf"       $D/qwen3-asr-06b-q8.gguf
adb push "$M/qwen3-asr-06b-mmproj.gguf"   $D/qwen3-asr-06b-mmproj.gguf
adb push "$M/muse_voice2.wav"              $D/voice.wav
adb push "<任意带小字的截图>"               $D/probe.png
adb push "<任意带小字的截图>"               $D/vision_probe.png
```

**设备空间**:模拟器 `/data` 分区共 **5.8GB**,上面一套约 1.7GB。装不下时先
`adb shell "rm -f /data/local/tmp/*.gguf"` 腾地方。

---

## 3. 自动化用例

| 用例 | 覆盖 |
|---|---|
| `:core:local.AsrSlotSwapInstrumentedTest` | ① 完整换入转写链路 + 换回后聊天模型确实可用<br>② ASR 包不完整时明确失败且不弄丢聊天模型 |
| `:core:local.MuseVisionPromptInstrumentedTest` | 视觉问句不编造小字内容 |
| `:core:llama.MuseMtmdContextReuseTest` | ① 多模态 pass 后的文本生成<br>② 连续两轮多模态 + 交替文本生成 |

```bash
./gradlew :core:local:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.muse.local.AsrSlotSwapInstrumentedTest
```

耗时数据要看 logcat(`println` 不进结果 XML):

```bash
adb logcat | grep -aE "ASR 换出|multimodal:|视觉描述耗时"
```

### 卡死类缺陷的测法

多模态链路上曾出现 native 线程**无限自转**(CPU 满载、无日志、不返回)的两类缺陷:

- `mtmd` pass 后接文本生成 → prefill 的 `llama_decode` 死循环
- 第二次多模态调用 → `decode` 返回 -1(单序列输出超限)

两者 JVM 都中断不了,`connectedAndroidTest` 会**挂死而不是失败**。
所以用例判据必须用**墙钟耗时**(`assertTrue(ms < 60_000)`)而不是调用超时,
且 gradle 外层务必带 `--console=plain` 看着点,别让 CI 无限等。

---

## 4. 手工验证(真实 APK)

### 4.1 图片

1. 聊天页 → 附件(回形针)→ 相册 → 选一张图
2. 应出现 `已选择图片` 待发条
3. 发送 → 气泡内应渲染**真实缩略图**(不是 `[图片]` 文字占位),
   缩略图在文字**上方**
4. AI 回复应对图片内容作出**具体**描述

### 4.2 语音

1. 点麦克风 → 录音 → 再点停止 → `已选择…` 待发条
2. 发送 → 观察 logcat 的换入换出打点,确认 `恢复=true`
3. 转写文本应进入对话,AI 据此回复

> ⚠️ **模拟器没有真实麦克风输入**,录出来是静音,ASR 转写不出内容。
> 语音的 UI 路径需要真机验证;转写本身用真实样本(`muse_voice2.wav`)在
> 仪器测试里已验证通过。

---

## 5. 视觉质量的已知边界

`qwen35-0.8b` 的视觉能力实测(模拟器):

- **布局 / 配色 / 文案**:识别准确
- **状态栏小字**:曾经读错(把 6:50 读成 7:23)。
  根因是 `MuseLlamaRuntime.describeImage` 的 `question` 默认空串,模型收到的是
  "只有媒体标记、没有任何指令"的裸输入,于是自由发挥编造细节。
  修法:`DEFAULT_VISION_PROMPT` 定框 + 明令"看不清就说看不清",
  并**删掉两层的 `= ""` 默认值**让编译器强制调用方显式传参。
  修复后同一张图读成 6:59(正确)。
- **真要可靠读屏上文字**:0.8B 不够,需 2B 以上或换模型。

视觉编码耗时(x86_64 模拟器软渲染):

| 阶段 | 耗时 |
|---|---|
| 图片解码预处理 | 20ms(可忽略) |
| **视觉编码器前向** | **~29 秒** |
| 生成文本 | ~3 秒 |

> ⚠️ 视觉 embedding 落在 llama 的 KV cache 里,**无法跨请求持久缓存**,
> 只能靠"选图即后台预编码"把这 29 秒移出发送关键路径。
> 是否值得做取决于真机实测 —— 模拟器是软渲染,真机 ARM 应快得多。

---

## 6. 相关代码位置

| 关注点 | 文件 |
|---|---|
| 语音包清单(主模型+投影器配对) | `core/local/src/main/java/com/muse/local/AsrModelCatalog.kt` |
| 单槽换入换出 | `MuseLocalProvider.transcribeWithSwap()` |
| 视觉问句抽取与提示词 | `MuseLocalProvider.DEFAULT_VISION_PROMPT` / `userInputOnly()` / `stripAttachmentMarkers()` |
| context 重建(根治卡死) | `core/llama/src/main/cpp/muse_llama_jni.cpp` → `reset_context_after_mtmd()` |
| 聊天模型候选排除 ASR | `LocalModelManager.listModels()` / `resolveModelPath()` |
| 消息气泡缩略图 | `core/designsystem/.../MuseChatBubble.kt` → `AttachmentThumbnail()` |