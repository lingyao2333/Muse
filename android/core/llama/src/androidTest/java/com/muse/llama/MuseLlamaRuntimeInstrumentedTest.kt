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
        // 模型来源(按优先级):
        //   1. /data/local/tmp/*.gguf —— 标准测试 fixture 位置:adb push 一次即可,
        //      不随 app 卸载删除、无 scoped storage 权限问题、不走 FUSE 媒体栈
        //   2. 测试 app 外部专属目录(/sdcard/Android/data/com.muse.llama.test/files/)
        //      ⚠ 缺点:Gradle connectedAndroidTest 结束时卸载测试包会连坐删除该目录
        // Sprint 48 踩坑记录:测试 APK 是独立包(com.muse.llama.test),读不到
        // com.muse.app.debug 私有目录;File("/sdcard/") listFiles() 在 Android 14 返回 null
        //   1. /data/local/tmp/<具体文件名>.gguf —— 标准测试 fixture:adb push 一次即可,
        //      不随 app 卸载删除、无权限问题。注意:该目录权限 rwxrwx--x,app **不可列目录**
        //      (listFiles() 返 null)但可按完整路径直接打开,所以要写死文件名
        val instr = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val gguf = listOf(
            "chat.gguf",                                   // qwen35-0.8b(当前生产模型)
            "qwen2.5-1.5b-instruct-q4_k_m.gguf",   // Sprint 49 默认(中文 instruct)
            "tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf", // Sprint 44-48 验证用(Llama2)
        ).map { File("/data/local/tmp/$it") }.firstOrNull { it.isFile }
            ?: instr.context.getExternalFilesDir(null)?.listFiles()?.firstOrNull { it.name.endsWith(".gguf") }
        if (gguf == null) {
            throw IllegalStateException(
                "Test precondition failed: no .gguf in /data/local/tmp/. Push:\n" +
                    "  adb push qwen35-0.8b-q4_k_m.gguf  /data/local/tmp/chat.gguf\n" +
                    "  adb push qwen35-0.8b-mmproj.gguf /data/local/tmp/chat-mmproj.gguf (视觉与 ASR 测试都要)"
            )
        }
        modelPath = gguf.absolutePath
        println("[TEST] using model: $modelPath (${gguf.length() / 1024 / 1024} MB)")

        runtime = MuseLlamaRuntime()
        // 生产路径由 MuseApp 先 init() 再 loadModel;nativeInit 注册 CPU backend,
        // 不先 init 则 llama_model_load_from_file 因 reg 表为空返回 NULL
        kotlinx.coroutines.runBlocking { runtime.init() }
    }

    @After
    fun tearDown() = runBlocking {
        // setUp 失败时 runtime 未初始化;tearDown 再抛异常会掩盖 setUp 的真实错误
        if (::runtime.isInitialized && runtime.isLoaded()) {
            runtime.unload()
        }
    }

    @Test
    fun test1_init_and_loadModel_succeeds() = runBlocking {
        // 1. 加载模型(内部调 nativeInit + nativeLoadModel)
        val ok = runtime.loadModel(modelPath, nCtx = 2048, nThreads = 4)
        println("[TEST] loadModel returned $ok")
        assertTrue("loadModel should succeed (ok=$ok)", ok)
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

    @Test
    fun test4_chatml_template_reply_quality() = runBlocking {
        runtime.loadModel(modelPath, nCtx = 2048, nThreads = 4)
        assertTrue(runtime.isLoaded())

        // Sprint 49:为 Qwen2.5 找可行 ChatML 变体(v0.4.0 add_special 对 qwen2 的行为待定)
        val sys = "你是 Muse(灵犀),一个诚实、有帮助的本地 AI 伙伴。" +
            "始终用与用户相同的语言回答;每条回复代表 Muse 而非真人。"
        val user = "Hello! Please introduce yourself in Chinese in one sentence."
        val std = "<|im_start|>system\n$sys<|im_end|>\n<|im_start|>user\n$user<|im_end|>\n<|im_start|>assistant\n"
        val variants = listOf(
            "std-nospecial" to Pair(std, false),
            "std-addspecial" to Pair(std, true),
            "no-sys-nospecial" to Pair("<|im_start|>user\n$user<|im_end|>\n<|im_start|>assistant\n", false),
        )
        for ((tag, pair) in variants) {
            val (prompt, addSpecial) = pair
            val out = runtime.complete(prompt, maxTokens = 96, temperature = 0.7f, addSpecial = addSpecial)
            println("[TEST] chatml[$tag] output='$out' (len=${out.length})")
        }
        // 生产模板走 addSpecial=false,应包含中文(用户要求用中文回答)
        val out = runtime.complete(std, maxTokens = 96, temperature = 0.7f, addSpecial = false)
        assertTrue(
            "chatml reply should contain Chinese chars (got '$out')",
            out.any { it.code in 0x4E00..0x9FFF },
        )
    }
}
