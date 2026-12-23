// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// AsrPackInstallTest — 语音包"装没装上"的判定规则
//
// 背景(2026-10):语音包的**本地文件名与上游文件名不同** ——
//   上游 Qwen3-ASR-0.6B-Q8_0.gguf           → 本地 qwen3-asr-06b-q8.gguf
//   上游 mmproj-Qwen3-ASR-0.6B-Q8_0.gguf    → 本地 qwen3-asr-06b-mmproj.gguf
// 这不是随意命名:投影器靠"与主模型同族"约定配对,去掉量化后缀才对得上。
//
// 代价是:早先按 URL 末段命名落盘的下载,文件名对不上清单 → isInstalled 永远
// false → 语音链路永远起不来("下完了却用不了")。现在下载统一走
// LocalModelManager.downloadPack 按清单名落盘,本测试把这条约定钉死,
// 防止有人改回 URL 末段命名。
//
// 纯文件规则,JVM 秒级,不碰网络/模型。

package com.muse.local

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AsrPackInstallTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val pack = AsrModelCatalog.DEFAULT

    /** 清单里的规范名落地即视为已安装 */
    @Test
    fun installed_whenBothCanonicalFilesExist() {
        val dir = tmp.newFolder()
        File(dir, pack.modelFileName).writeBytes(ByteArray(2048))
        File(dir, pack.projectorFileName!!).writeBytes(ByteArray(2048))

        assertTrue("主模型 + 投影器都在 → 已安装", pack.isInstalled(dir))
    }

    /** 只装一半不算装上 —— 缺投影器会在推理时才炸 */
    @Test
    fun notInstalled_whenProjectorMissing() {
        val dir = tmp.newFolder()
        File(dir, pack.modelFileName).writeBytes(ByteArray(2048))

        assertFalse("缺投影器 → 未安装", pack.isInstalled(dir))
    }

    /**
     * 上游文件名**不算**已安装 —— 这正是"下完了却用不了"的成因,
     * 锁住这条规则以防有人把落盘名改回 URL 末段。
     */
    @Test
    fun notInstalled_whenUpstreamNamesUsed() {
        val dir = tmp.newFolder()
        File(dir, "Qwen3-ASR-0.6B-Q8_0.gguf").writeBytes(ByteArray(2048))
        File(dir, "mmproj-Qwen3-ASR-0.6B-Q8_0.gguf").writeBytes(ByteArray(2048))

        assertFalse(
            "上游文件名不满足清单约定 → 未安装(下载必须按清单名落盘)",
            pack.isInstalled(dir),
        )
    }

    /** 清单必须自带下载地址,否则"按需下载"这条路根本走不通 */
    @Test
    fun catalog_hasDownloadUrls() {
        assertNotNull("语音包必须有主模型下载地址", pack.modelUrl)
        assertNotNull("语音包必须有投影器下载地址", pack.projectorUrl)
        assertTrue(
            "主模型地址应为 hf-mirror 直链(HF 直连在当前网络超时)",
            pack.modelUrl!!.contains("hf-mirror.com"),
        )
    }
}
