// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseVisionPromptInstrumentedTest — 视觉问句真机核对
//
// 背景(2026-10-12 真机截图实锤):视觉模型把状态栏时间读成 "7:23",
// 截图实际 6:50。根因是 question 传了空串 —— 模型收到「只有媒体标记、
// 没有任何指令」的裸输入,于是自由发挥编造细节。
//
// 本测试用真模型 + 真投影器跑一遍 DEFAULT_VISION_PROMPT,目视核对输出。
// **不对模型输出做内容断言** —— 小模型措辞不稳定,断言措辞只会写出脆测试;
// 这里只断言"有输出",内容判断交给打印出来的人看。
//
// 跑法:
//   adb push <任意带小字的截图> /sdcard/vision_probe.png
//   ./gradlew :core:local:connectedDebugAndroidTest \
//       -Pandroid.testInstrumentationRunnerArguments.class=com.muse.local.MuseVisionPromptInstrumentedTest

package com.muse.local

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.muse.llama.MuseLlamaRuntime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class MuseVisionPromptInstrumentedTest {

    private lateinit var llama: MuseLlamaRuntime

    @Before
    fun setUp(): Unit = runBlocking {
        val mainModel = listOf(
            File("/data/local/tmp/chat.gguf"),                     // qwen35-0.8b
            File("/data/local/tmp/qwen2.5-1.5b-instruct-q4_k_m.gguf"),
        ).firstOrNull { it.isFile && it.length() > 100L * 1024 * 1024 }
        val projector = listOf(
            File("/data/local/tmp/chat-mmproj.gguf"),                     // qwen35-0.8b-mmproj
        ).firstOrNull { it.isFile && it.length() > 10L * 1024 * 1024 }
        if (mainModel == null || projector == null) {
            throw IllegalStateException(
                "缺少 fixture。需先 adb push 模型与投影器到 /data/local/tmp/\n" +
                    "  adb push qwen35-0.8b.gguf        /data/local/tmp/chat.gguf\n" +
                    "  adb push qwen35-0.8b-mmproj.gguf /data/local/tmp/chat-mmproj.gguf\n" +
                    "  adb push <带小字的截图>          /sdcard/vision_probe.png"
            )
        }

        llama = MuseLlamaRuntime()
        llama.init()
        val ok = llama.loadModel(mainModel.absolutePath, nCtx = 4096, nThreads = 4)
        assertTrue("主模型加载失败: ${mainModel.name}", ok)
        assertTrue("投影器加载失败: ${projector.name}", llama.loadProjector(projector.absolutePath))
        println("[VISION] model=${mainModel.name} projector=${projector.name}")
    }

    @After
    fun tearDown() = runBlocking {
        if (::llama.isInitialized && llama.isLoaded()) llama.unload()
    }

    @Test
    fun 视觉问句不再编造小字内容() = runBlocking {
        // 必须放在测试 app 自己的外部目录:Android 14 scoped storage 会拒绝
        // app 直读 /sdcard 顶层文件(logcat: MediaProvider Permission ... is denied),
        // 而 Android/data/<自己的包>/ 是 app 唯一能自由读写的外部路径。
        val instr = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        // 放 /data/local/tmp:放 app 外部专属目录会被 connectedAndroidTest 结束时的卸载删除,
        // 卸载后 adb 无权重建。scoped storage 拒的是 /sdcard 顶层,tmp 不在其列。
        val probe = File("/data/local/tmp/vision_probe.png")
        assertTrue(
            "缺少探测图,请先执行:\n" +
                "  adb shell mkdir -p /sdcard/Android/data/com.muse.local.test/files\n" +
                "  adb push <带小字的截图> " +
                "/sdcard/Android/data/com.muse.local.test/files/vision_probe.png",
            probe.isFile,
        )

        val provider = MuseLocalProvider(instr.targetContext, llama)

        val t0 = System.currentTimeMillis()
        val out = provider.describeImage("file://${probe.absolutePath}", DEFAULT_VISION_PROMPT)
        val ms = System.currentTimeMillis() - t0

        println("[VISION-HDR] 耗时 ${ms}ms")
        println("[VISION-HDR] 问句: $DEFAULT_VISION_PROMPT")
        println("[VISION-HDR] 输出: $out")

        // 目视核对点(人看):输出里应出现"看不清"一类措辞,
        // 而不是像修复前那样凭空给出具体的时刻数字。
        assertTrue("视觉描述返回空:投影器或模型未就绪", !out.isNullOrBlank())
    }
}