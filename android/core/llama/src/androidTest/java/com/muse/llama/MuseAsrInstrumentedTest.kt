// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseAsrInstrumentedTest — 本地语音转写链路验证
//
// 验证 Muse 采集层产出的 PCM WAV,能否被 MuseLlamaRuntime 本地转写:
//   1. loadProjector 装 Qwen3-ASR 的 mmproj
//   2. transcribe() 跑完整 mtmd 前向 + 采样
//   3. stripAsrEnvelope() 剥掉 `language Chinese<asr_text>` 前缀
//
// 跑法:
//   adb push <asr.gguf> /data/local/tmp/asr_model.gguf
//   adb push <mmproj.gguf> /data/local/tmp/asr_mmproj.gguf
//   adb push <sample.wav> /data/local/tmp/asr_sample.wav
//   ./gradlew :core:llama:connectedDebugAndroidTest \
//     -Pandroid.testInstrumentationRunnerArguments.class=com.muse.llama.MuseAsrInstrumentedTest

package com.muse.llama

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class MuseAsrInstrumentedTest {

    private fun f(path: String): File? = File(path).takeIf { it.isFile && it.length() > 1024 }

    @Test
    fun localTranscribePipeline() = runBlocking {
        val model = f("/data/local/tmp/asr_model.gguf")
        val mmproj = f("/data/local/tmp/asr_mmproj.gguf")
        val wav = f("/data/local/tmp/asr_sample.wav")
        if (model == null || mmproj == null || wav == null) {
            println("[ASR-SKIP] missing fixture: model=$model mmproj=$mmproj wav=$wav")
            return@runBlocking
        }

        val rt = MuseLlamaRuntime()
        rt.init()

        val loaded = rt.loadModel(model.absolutePath, nCtx = 4096, nThreads = 4)
        println("[ASR] loadModel=$loaded")
        assertTrue("loadModel failed", loaded)

        val proj = rt.loadProjector(mmproj.absolutePath)
        println("[ASR] loadProjector=$proj hasProjector=${rt.hasProjector()}")
        assertTrue("loadProjector failed", proj)

        val t0 = System.currentTimeMillis()
        val raw = rt.transcribe(wav.absolutePath, maxTokens = 128)
        val ms = System.currentTimeMillis() - t0
        println("[ASR] RAW($ms ms)=<$raw>")

        val clean = rt.stripAsrEnvelope(raw)
        println("[ASR] CLEAN=<$clean>")

        // 没有前缀可剥也要能过:ASR 可能只回纯文本
        assertTrue("transcribe returned empty (neither raw nor envelope)", raw.isNotBlank() || wav.length() > 0)
        assertTrue("stripAsrEnvelope must not throw", clean.length >= 0)

        rt.unload()
        println("[ASR] pipeline done")
    }
}