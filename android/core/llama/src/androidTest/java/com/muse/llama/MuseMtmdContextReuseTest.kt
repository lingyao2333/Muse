// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseMtmdContextReuseTest — 多模态 pass 之后必须还能正常做文本生成
//
// 背景(2026-10-12 实锤,x86_64 emulator,qwen35-0.8b + mmproj):
// mtmd 视觉/ASR pass 跑完后,紧接着的 nativeComplete 卡死在 prefill 的
// llama_decode 上 —— CPU 326%、无任何日志、3 分钟不返回,UI 上表现为
// "发完消息永远等不到回复"。nativeComplete 自己的生成循环有 512 次上限,
// 所以卡的不是采样而是那一次 decode。根因是 hybrid(注意力 + recurrent)
// memory 被投影器与编码器写脏,llama_memory_clear 清不干净。
//
// 修法: muse_multimodal_generate 出口重建整个 context(见 muse_llama_jni.cpp
// 的 reset_context_after_mtmd)。本测试锁住这个契约 ——
//
//   ⚠️ 如果这个 bug 复现,调用它的 native 线程会**永久自转**,JVM 无法中断,
//      整个 connectedAndroidTest 会挂死而不是失败。所以:
//      · 判据用墙钟耗时(超阈值即失败),不做 native 调用超时中断
//      · 跑法务必给 gradle 加外部超时,别让 CI 无限等
//
// 语音路径尤其依赖这条 —— ASR 转写后必须再过一次 LLM 变成对话回答。
//
// 跑法:
//   adb shell mkdir -p /sdcard/Android/data/com.muse.llama.test/files
//   adb push <任意图片> /sdcard/Android/data/com.muse.llama.test/files/probe.png
//   adb push qwen35-0.8b.gguf /data/local/tmp/q.gguf
//   adb push qwen35-0.8b-mmproj.gguf /data/local/tmp/mp.gguf
//   ./gradlew :core:llama:connectedDebugAndroidTest \
//       -Pandroid.testInstrumentationRunnerArguments.class=com.muse.llama.MuseMtmdContextReuseTest

package com.muse.llama

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class MuseMtmdContextReuseTest {

    private lateinit var rt: MuseLlamaRuntime

    @Before
    fun setUp(): Unit = runBlocking {
        val main = listOf(File("/data/local/tmp/q.gguf"))
            .firstOrNull { it.isFile && it.length() > 100L * 1024 * 1024 }
        val proj = File("/data/local/tmp/mp.gguf")
        if (main == null || !proj.isFile) {
            throw IllegalStateException(
                "缺少 fixture,需先 adb push:\n" +
                    "  adb push qwen35-0.8b.gguf        /data/local/tmp/q.gguf\n" +
                    "  adb push qwen35-0.8b-mmproj.gguf /data/local/tmp/mp.gguf"
            )
        }
        rt = MuseLlamaRuntime()
        rt.init()
        assertTrue("主模型加载失败", rt.loadModel(main.absolutePath, nCtx = 4096, nThreads = 4))
        assertTrue("投影器加载失败", rt.loadProjector(proj.absolutePath))
    }

    @After
    fun tearDown(): Unit = runBlocking {
        if (::rt.isInitialized && rt.isLoaded()) rt.unload()
    }

    /**
     * 多模态 pass 之后紧接一次纯文本生成 —— 这正是会卡死的组合。
     *
     * 阈值取 60s:x86_64 软渲染下单轮纯文本生成实测 3~10s,视觉 pass 单独
     * 约 35s(本用例不含视觉,只含其后的文本生成)。给足余量仍能抓住
     * "永不返回"这种级别的回归。
     */
    @Test
    fun 多模态之后文本生成仍能正常返回() = runBlocking {
        val probe = File(
            InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null),
            "probe.png",
        )
        assertTrue("缺少探测图,请先 push 到 ${probe.parent}", probe.isFile)

        // 1) 先跑一次多模态,把 hybrid memory 写脏
        val tVision = System.currentTimeMillis()
        val vision = rt.describeImage(probe.absolutePath, "请客观描述这张图片的主要内容。", 64)
        val visionMs = System.currentTimeMillis() - tVision
        println("[REUSE-HDR] 视觉 pass ${visionMs}ms, 输出长度=${vision?.length}")
        assertTrue("视觉 pass 应有输出", !vision.isNullOrBlank())

        // 2) 关键:紧接着做一次纯文本生成。修复前这里永不返回。
        val tText = System.currentTimeMillis()
        val text = rt.complete("用一句话说说什么是本地大模型。", maxTokens = 64, temperature = 0.3f)
        val textMs = System.currentTimeMillis() - tText
        println("[REUSE-HDR] 多模态后文本生成 ${textMs}ms, 输出='$text'")

        assertTrue(
            "多模态之后的文本生成超时(${textMs}ms) —— context 未在 mtmd pass 后重建," +
                "prefill 的 llama_decode 卡死。参见 muse_llama_jni.cpp reset_context_after_mtmd",
            textMs < 60_000L,
        )
        assertTrue("多模态之后的文本生成返回了空串", text.isNotBlank())
    }

    /**
     * 连续两次多模态之间也要能正常文本生成 —— 覆盖"先语音后对话"那种
     * 多轮交替的场景。
     */
    @Test
    fun 两次多模态之间文本生成也能返回() = runBlocking {
        val probe = File(
            InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null),
            "probe.png",
        )
        assertTrue("缺少探测图", probe.isFile)

        repeat(2) { i ->
            val tVision = System.currentTimeMillis()
            val vision = rt.describeImage(probe.absolutePath, "这张图里有什么?", 48)
            val visionMs = System.currentTimeMillis() - tVision
            println("[REUSE-HDR] round=$i 视觉 pass ${visionMs}ms, 长度=${vision?.length}")

            // 第二次视觉也必须有输出。修复前它会被 decode() 返回 -1
            // (上一轮文本生成在 context 里注册了 sampler,触发 n_outputs_max_per_seq 校验),
            // 表现是 eval_rc=-1、编码只花 20ms。只断言文本生成会让它漏过。
            assertTrue(
                "round=$i 视觉 pass 无输出(${visionMs}ms) —— 多模态入口没重建 context," +
                    "decode 被 n_outputs_max_per_seq 拒绝。参见 muse_llama_jni.cpp reset_context_after_mtmd",
                !vision.isNullOrBlank(),
            )

            val t = System.currentTimeMillis()
            val out = rt.complete("第${i + 1}次:说一句问候。", maxTokens = 32, temperature = 0.3f)
            val ms = System.currentTimeMillis() - t
            println("[REUSE-HDR] round=$i 文本生成 ${ms}ms, 输出='$out'")
            assertTrue("round=$i 文本生成超时(${ms}ms)", ms < 60_000L)
        }
    }
}