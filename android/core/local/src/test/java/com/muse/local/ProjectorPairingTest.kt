// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ProjectorPairingTest — 投影器配对规则的确定性回归
//
// 背景(2026-10):视觉投影器存在两套互不相同的命名 ——
//   · 本地约定:  <模型名去扩展名>-mmproj.gguf
//   · 上游发布:  mmproj-<model>.gguf(lmstudio-community / bartowski,实测 197.7MiB 那个)
// 按 URL 下载时文件名由 URL 末段决定,拿不到本地约定名,于是"下载了投影器却用不上"。
// resolveProjectorFile 因此加了第三条兜底:同目录唯一一个非语音包的 mmproj 文件。
//
// 这里锁住三条规则(纯文件规则,JVM 秒级,不碰模型):
//   ① 显式指定优先(ASR 包)
//   ② 本地约定名优先于兜底
//   ③ 兜底只在"恰好一个候选"时生效 —— 两个候选时宁可不配,退化成纯文本模型
//
// 模型实际能否出图由 MuseVisionPromptInstrumentedTest 在真机目视核对。

package com.muse.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProjectorPairingTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** 造一个够大的假投影器(规则里有 >1024 字节的门槛) */
    private fun projector(dir: File, name: String): File =
        File(dir, name).apply { writeBytes(ByteArray(2048)) }

    private fun model(dir: File, name: String): File =
        File(dir, name).apply { writeBytes(ByteArray(2048)) }

    /** ① 显式指定优先于一切 */
    @Test
    fun explicitNameWins() {
        val dir = tmp.newFolder()
        val m = model(dir, "chat.gguf")
        projector(dir, "chat-mmproj.gguf")
        val asr = projector(dir, "qwen3-asr-06b-mmproj.gguf")

        assertEquals(
            "显式指定必须命中 ASR 包投影器",
            asr.absolutePath,
            resolveProjectorFile(m, "qwen3-asr-06b-mmproj.gguf")?.absolutePath,
        )
    }

    /** ② 本地约定名优先于兜底 */
    @Test
    fun localConventionBeatsFallback() {
        val dir = tmp.newFolder()
        val m = model(dir, "Qwen3.5-0.8B-Q4_K_M.gguf")
        val convention = projector(dir, "Qwen3.5-0.8B-Q4_K_M-mmproj.gguf")
        projector(dir, "mmproj-Qwen3.5-0.8B-BF16.gguf")

        assertEquals(
            "约定名优先",
            convention.absolutePath,
            resolveProjectorFile(m, null)?.absolutePath,
        )
    }

    /** ③ 兜底:上游发布名 mmproj-<model>.gguf 也能配上 */
    @Test
    fun fallbackPicksSingleUpstreamNamedProjector() {
        val dir = tmp.newFolder()
        val m = model(dir, "Qwen3.5-0.8B-Q4_K_M.gguf")
        val upstream = projector(dir, "mmproj-Qwen3.5-0.8B-BF16.gguf")

        assertEquals(
            "上游发布名应通过兜底配上",
            upstream.absolutePath,
            resolveProjectorFile(m, null)?.absolutePath,
        )
    }

    /** ④ 候选不唯一时不猜 —— 宁可不配,退化成纯文本模型 */
    @Test
    fun fallbackRefusesWhenAmbiguous() {
        val dir = tmp.newFolder()
        val m = model(dir, "chat.gguf")
        projector(dir, "mmproj-a.gguf")
        projector(dir, "mmproj-b.gguf")

        assertNull(
            "两个候选时不得瞎配",
            resolveProjectorFile(m, null),
        )
    }

    /** ⑤ 语音包投影器不参与兜底候选(它是 ASR 的,不是聊天模型的) */
    @Test
    fun asrProjectorIsNotAFallbackCandidate() {
        val dir = tmp.newFolder()
        val m = model(dir, "chat.gguf")
        // 只放 ASR 投影器 → 兜底不得把它配给聊天模型
        projector(dir, "qwen3-asr-06b-mmproj.gguf")

        assertNull(
            "语音包投影器不得被配给聊天模型",
            resolveProjectorFile(m, null),
        )
    }
}
