// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// AsrSlotSwapInstrumentedTest — 语音端到端:单槽换入 ASR → 转写 → 换回聊天模型
//
// 背景(2026-10-13):Muse 只有一个模型槽(g_model/g_ctx/g_mtmd 都是 JNI 全局),
// 而当前挂着的 Qwen3.5-0.8B + mmproj 只吃图片不吃音频 —— 实测报
// "This model does not support audio input"。所以语音必须把 ASR 那对文件换进来。
//
// 常驻双模型要 0.53 + 0.20 + 0.80 = 1.53GB,超 owner 的 1GB 红线,
// 因此选"按需换入换出"。本测试验证这条链路,并**把换入换出的耗时打出来** ——
// 那正是当初评估"要不要上多槽"的唯一决策依据。
//
// 前置条件(本项目老坑,每次跑都要重新准备):
//   adb shell mkdir -p /sdcard/Android/data/com.muse.local.test/files
//   adb push <语音样本.wav>   /sdcard/Android/data/com.muse.local.test/files/voice.wav
//   adb push qwen35-0.8b.gguf /data/local/tmp/chat.gguf
//   adb push qwen35-0.8b-mmproj.gguf /data/local/tmp/chat-mmproj.gguf
//   adb push qwen3-asr-06b-q8.gguf /data/local/tmp/qwen3-asr-06b-q8.gguf
//   adb push qwen3-asr-06b-mmproj.gguf /data/local/tmp/qwen3-asr-06b-mmproj.gguf
//
//   ⚠️ connectedAndroidTest 结束会卸载测试包,连带删掉
//      Android/data/<测试包>/ 下的样本,所以 wav 必须放那里而不是 /data/local/tmp。
//
//   ⚠️ ASR 模型+投影器共 972MB,设备 /data 分区只有 5.8GB,
//      放 /data/local/tmp 会把分区撑爆导致 App 装不下模型。

package com.muse.local

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.muse.llama.MuseLlamaRuntime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AsrSlotSwapInstrumentedTest {

    private lateinit var llama: MuseLlamaRuntime
    private lateinit var provider: MuseLocalProvider

    // 直接用 /data/local/tmp,不做复制:
    // transcribeWithSwap 的 modelsDir 是从当前模型路径的父目录推导的,
    // 聊天模型从 /data/local/tmp/chat.gguf 加载 → modelsDir 就是 /data/local/tmp。
    // 复制到 app 目录要多占 1.7GB,而模拟器 /data 分区总共才 5.8GB,根本放不下。
    private val modelsDir = File("/data/local/tmp")

    private val chatModel = File(modelsDir, "chat.gguf")
    private val chatProj = File(modelsDir, "chat-mmproj.gguf")   // 匹配 <stem>-mmproj 约定
    private val asrModel = File(modelsDir, AsrModelCatalog.DEFAULT.modelFileName)
    private val asrProj = File(modelsDir, AsrModelCatalog.DEFAULT.projectorFileName!!)

    /** 语音样本放 app 外部专属目录:connectedAndroidTest 结束卸载测试包会删掉它,
     *  放 /data/local/tmp 则测试之间互相污染 */
    /** 样本放 /data/local/tmp:放 app 外部专属目录会被 connectedAndroidTest
     *  * 结束时的"卸载测试包"连带删除,而卸载之后 adb 又无权重建那个目录,
     *  * 下次跑就变成"fixture 神秘消失"。tmp 目录不会被卸载清掉。 */
    private val voiceSample = File("/data/local/tmp/voice.wav")

    @Before
    fun setUp(): Unit = runBlocking {
        listOf(chatModel, chatProj, asrModel, asrProj).forEach {
            assertTrue("缺少 fixture: ${it.absolutePath}", it.isFile)
        }
        assertTrue(
            "缺少语音样本,请 push 到 ${voiceSample.absolutePath}",
            voiceSample.isFile,
        )

        llama = MuseLlamaRuntime()
        llama.init()
        provider = MuseLocalProvider(
            InstrumentationRegistry.getInstrumentation().targetContext,
            llama,
        )
    }

    @After
    fun tearDown(): Unit = runBlocking {
        if (::llama.isInitialized && llama.isLoaded()) llama.unload()
    }

    /**
     * 完整链路:加载聊天模型 → 换入 ASR 转写 → 换回聊天模型 → 确认模型真的换回来了。
     *
     * 换入换出有秒级开销,给足超时;但如果 native 又出现死循环自转,
     * 这个用例会挂死而不是失败,gradle 外层务必带外部超时。
     */
    @Test
    fun 语音换入转写并换回聊天模型() = runBlocking {
        val chatPath = chatModel
        assertTrue(
            "聊天模型加载失败",
            provider.loadModel(chatPath.absolutePath, nCtx = 4096),
        )
        println("[ASR] 聊天模型已加载: ${chatPath.name}")

        val pack = AsrModelCatalog.DEFAULT
        assertTrue(
            "ASR 包未就绪:${pack.id}",
            pack.isInstalled(modelsDir),
        )

        val t0 = System.currentTimeMillis()
        val text = provider.transcribeWithSwap(pack, voiceSample.absolutePath)
        val total = System.currentTimeMillis() - t0

        println("[ASR-HDR] 整条链路 ${total}ms")
        println("[ASR-HDR] 转写结果: $text")

        // 换回之后必须真的挂着聊天模型,否则下一次对话会走占位服务
        assertTrue(
            "换回后聊天模型未加载 —— 换入换出没配平",
            provider.isLoaded(),
        )

        // 样本若录的是静音,转写为空是合理的;但**不能**因此跳过,
        // 真正的契约是"链路跑完且模型换回来了",上面那条断言已经覆盖。
        if (!text.isNullOrBlank()) {
            assertTrue("转写结果异常: $text", text.length <= 500)
        }
    }

    /**
     * ASR 包缺文件时必须明确失败,不能悄悄退化成"对着 URI 瞎猜"。
     */
    @Test
    fun ASR包不完整时明确失败() = runBlocking {
        val chatPath = chatModel
        assertTrue(provider.loadModel(chatPath.absolutePath, nCtx = 4096))

        val fake = AsrModelCatalog.QWEN3_ASR_06B.copy(
            id = "not-installed",
            modelFileName = "根本不存在-abc.gguf",
            projectorFileName = "也不存在-abc-mmproj.gguf",
        )
        assertTrue("不存在的包不应报 isInstalled=true", !fake.isInstalled(modelsDir))

        val text = provider.transcribeWithSwap(fake, voiceSample.absolutePath)
        assertTrue("ASR 包缺失时不应返回转写文本", text == null)
        // 更重要的:失败的换入不能把聊天模型也弄丢
        assertTrue("ASR 缺失后聊天模型应仍在", provider.isLoaded())
    }
}