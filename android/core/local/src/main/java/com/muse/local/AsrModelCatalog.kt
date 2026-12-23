// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// AsrModelCatalog — 语音识别模型的"按需下载"清单
//
// 为什么需要清单而不是让用户自己填 URL(设置页现有 downloadFromUrl 支持):
//  1. **投影器必须和主模型配对**。MuseLocalProvider.loadSiblingProjector 按
//     `<模型名去扩展名>-mmproj.gguf` 找投影器,而 Qwen3-ASR 实际发布的是
//     `qwen3-asr-0.6b-q8_0.gguf` + `qwen3-asr-0.6b-mmproj.gguf`,
//     **去掉量化后缀才对得上**。靠字符串约定猜早晚出错,清单里写死最省心。
//  2. **投影器不是模型**。listModels() 会把 .gguf 全列出来,ASR 投影器对用户
//     来说是个没有意义的大文件,不该出现在"可选聊天模型"列表里。
//  3. 语音模型是**可选项**,不该占用常驻内存预算 —— 聊天模型 0.73GB 是
//     owner 定的 1GB 红线内的常驻量,ASR 那 0.97GB 是用户点了才下载的。
//
// 换入换出:Muse 只有一个模型槽(g_model/g_ctx/g_mtmd 都是单例全局),
// 收到语音时 unload 聊天 → load ASR → 转写 → unload ASR → load 回聊天。
// 实测换入换出的代价见 AsrModelCatalog 末尾注释。

package com.muse.local

import java.io.File

/**
 * 一组"主模型 + 投影器"的配对描述。
 *
 * @param id 逻辑标识,持久化用(下载完成标记按 id 存)
 * @param displayName UI 展示名
 * @param modelFileName 主模型文件名(必须以 .gguf 结尾)
 * @param projectorFileName 投影器文件名;null = 该模型不需要投影器
 * @param approximateBytes 预计下载体积,UI 展示"约 XXX MB"
 * @param modelUrl 下载地址;null = 该构建不内置下载地址(仅本地推送/测试用)
 * @param projectorUrl 投影器下载地址
 */
data class AsrModelPack(
    val id: String,
    val displayName: String,
    val modelFileName: String,
    val projectorFileName: String?,
    val approximateBytes: Long,
    val modelUrl: String?,
    val projectorUrl: String?,
) {
    /** 两个文件都在 models 目录里才算就绪 —— 只装一半会在推理时才炸 */
    fun isInstalled(modelsDir: File): Boolean =
        File(modelsDir, modelFileName).isFile &&
            (projectorFileName == null || File(modelsDir, projectorFileName).isFile)

    fun modelPath(modelsDir: File): String = File(modelsDir, modelFileName).absolutePath

    fun projectorPath(modelsDir: File): String? =
        projectorFileName?.let { File(modelsDir, it).absolutePath }
}

/**
 * 端侧语音识别模型清单。
 *
 * 选型依据(实测,2026-10):
 *  - Qwen3-ASR-0.6B:Q8 量化 767MB + 投影器 204MB = **972MB**;
 *    中文 WER 5.97(Whisper 是 14.43,好 2.4 倍);音频编码 200–320ms,
 *    比同机图片编码快 60 倍。真机逐字准确。
 *  - 对比 Qwen2.5-Omni-3B:统一多模态、实测中文音频 2/2 逐字对,但整包
 *    **3.64GB**,是 owner 1GB 预算的 3.6 倍 —— 直接出局。
 *
* ⚠️ 换入换出的真实代价(2026-10-13 x86_64 emulator 实测,非估算):
 *    换出聊天 153ms + 换入 ASR 2307ms + 换回聊天 2179ms = **4.6 秒往返**;
 *    另加 ASR 推理本身 5806ms。也就是一次语音要多付约 4.6 秒纯搬运。
 *    这正是当初评估"要不要上多槽"的依据:多槽能让这 4.6 秒归零,
 *    但常驻内存从 0.73GB 涨到 1.53GB,超 owner 的 1GB 红线。
 *    所以选了按需下载 + 单槽换入。**真机(ARM)会明显更快,待复测。**
 */
object AsrModelCatalog {

    /**
     * Qwen3-ASR-0.6B(Q8_0)
     *
     * 下载地址(2026-10-23 实测可达,且 x-linked-size 与设备上实际使用的 fixture
     * **逐字节吻合**,可确认就是当初验证通过的那一对文件):
     *  - 主模型 804,749,248 B  ←→ /data/local/tmp/asr_model.gguf
     *  - 投影器 214,392,480 B  ←→ /data/local/tmp/asr_mmproj.gguf
     *
     * ⚠️ **本地文件名与上游文件名不同,这是有意为之**:
     * 上游发的是 `Qwen3-ASR-0.6B-Q8_0.gguf` / `mmproj-Qwen3-ASR-0.6B-Q8_0.gguf`,
     * 本清单用的是 `qwen3-asr-06b-q8.gguf` / `qwen3-asr-06b-mmproj.gguf`。
     * 原因见文件头:投影器靠"与主模型同族命名"约定配对,去掉量化后缀才对得上。
     * 所以**下载必须按清单里的名字落盘**,不能直接用 URL 末段 ——
     * `downloadFromUrl` 恰好是按 URL 末段命名的,于是"下完了却判定未安装",
     * 语音链路永远起不来。现由 LocalModelManager.downloadPack 按清单名落盘。
     *
     * HF 直连在当前网络下超时,要走 hf-mirror.com。
     */
    val QWEN3_ASR_06B = AsrModelPack(
        id = "qwen3-asr-0.6b",
        displayName = "Qwen3-ASR 0.6B(语音识别)",
        modelFileName = "qwen3-asr-06b-q8.gguf",
        projectorFileName = "qwen3-asr-06b-mmproj.gguf",
        approximateBytes = 972L * 1024 * 1024,
        modelUrl = "https://hf-mirror.com/unslothai/Qwen3-ASR-0.6B-GGUF/resolve/main/Qwen3-ASR-0.6B-Q8_0.gguf",
        projectorUrl = "https://hf-mirror.com/unslothai/Qwen3-ASR-0.6B-GGUF/resolve/main/mmproj-Qwen3-ASR-0.6B-Q8_0.gguf",
    )

    /** 当前默认推荐的语音包 */
    val DEFAULT: AsrModelPack = QWEN3_ASR_06B

    /** 全部已知语音包 */
    fun list(): List<AsrModelPack> = listOf(QWEN3_ASR_06B)

    fun byId(id: String): AsrModelPack? = list().firstOrNull { it.id == id }
}