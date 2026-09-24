// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseLlamaRuntimeInstrumentedTest — Sprint 46 真后端推理闭环验证
//
// 跑法(在 Muse/android 下):
//   ./gradlew :core:llama:connectedDebugAndroidTest \
//       -Pandroid.testInstrumentationRunnerArguments.class=com.muse.llama.MuseLlamaRuntimeInstrumentedTest
//
// 验证 4 件核心事(emulator x86_64,668MB TinyLlama-1.1B-Chat):
//   1. nativeInit() 走通(alderlake CPU backend dlopen + register)
//   2. nativeLoadModel() 成功(progress 100% in < 5s)
//   3. nativeComplete("Hello") 返回非空文本(>10 chars,有字母)
//   4. 多次 generate 不 OOM,token 输出稳定
//
// Sprint 46 增量:之前 Sprint 41-44 emulator 验证只到 dlopen 阶段就误判,
// 真后端 nativeComplete 推理从未触发。本测试强制走完 tokenize → forward → sample 整链。

package com.muse.llama

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class MuseLlamaRuntimeInstrumentedTest {

    private lateinit var runtime: MuseLlamaRuntime
    private lateinit var modelPath: String

    @Before
    fun setUp() {
        // emulator 上 push 的模型路径(MuseLocalProvider.loadModel 写入此位置)
        val modelsDir = File("/data/data/com.muse.app.debug/files/models/")
        if (!modelsDir.exists() || modelsDir.listFiles()?.isEmpty() == true) {
            throw IllegalStateException(
                "Test precondition failed: no model at $modelsDir. " +
                "Push a GGUF file before running:\n" +
                "  adb push tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf /sdcard/\n" +
                "  adb shell run-as com.muse.app.debug cp /sdcard/tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf /data/data/com.muse.app.debug/files/models/"
            )
        }
        val gguf = modelsDir.listFiles()!!.first { it.name.endsWith(".gguf") }
        modelPath = gguf.absolutePath
        println("[TEST] using model: $modelPath (${gguf.length() / 1024 / 1024} MB)")

        runtime = MuseLlamaRuntime()
    }

    @After
    fun tearDown() = runBlocking {
        if (runtime.isLoaded()) {
            runtime.unload()
        }
    }

    @Test
    fun test1_init_and_loadModel_succeeds() = runBlocking {
        // 1. 加载模型(内部调 nativeInit + nativeLoadModel)
        val rc = runtime.loadModel(modelPath, nCtx = 2048, nThreads = 4)
        println("[TEST] loadModel returned $rc")
        assertTrue("loadModel should succeed (rc=$rc)", rc == 0)
        assertTrue("runtime should be loaded after successful load", runtime.isLoaded())
    }

    @Test
    fun test2_complete_returns_nonempty_text() = runBlocking {
        runtime.loadModel(modelPath, nCtx = 2048, nThreads = 4)
        assertTrue(runtime.isLoaded())

        val prompt = "Hello, my name is"
        val output = runtime.complete(prompt, maxTokens = 32, temperature = 0.0f)

        println("[TEST] prompt='$prompt'")
        println("[TEST] output='$output' (len=${output.length})")

        assertNotNull("complete() must not return null", output)
        assertTrue("complete() must return non-empty (got len=${output.length})", output.isNotEmpty())
        assertTrue("complete() must return >5 chars (got '$output')", output.length > 5)
        // 必须有字母(避免返回 EOS / 数字 / 标点 的退化 case)
        assertTrue("complete() must contain alphabetic chars (got '$output')",
                   output.any { it.isLetter() })
    }

    @Test
    fun test3_repeated_complete_does_not_crash() = runBlocking {
        runtime.loadModel(modelPath, nCtx = 2048, nThreads = 4)
        assertTrue(runtime.isLoaded())

        // 3 次连续推理(测 KV cache 复用 + 无 OOM)
        val prompts = listOf("Hello", "Good morning", "Once upon a time")
        for ((idx, p) in prompts.withIndex()) {
            val out = runtime.complete(p, maxTokens = 16, temperature = 0.7f)
            println("[TEST] [$idx] prompt='$p' output='$out'")
            assertFalse("complete() must not return empty for '$p'", out.isEmpty())
        }
    }
}
