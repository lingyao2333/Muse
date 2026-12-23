// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// DownloadPackInstrumentedTest — 端侧按需下载的端到端验证
//
// 验证 LocalModelManager.downloadPack 的三件事:
//   ① 文件真的落盘到 models 目录
//   ② 落盘用的是**清单里的规范名**,不是 URL 末段
//      ← 这条是语音链路能不能起来的关键:上游发 `Qwen3-ASR-0.6B-Q8_0.gguf`,
//        清单用 `qwen3-asr-06b-q8.gguf`;按 URL 末段命名会导致 isInstalled 永远 false
//   ③ 主模型 + 投影器都在 → isInstalled 为 true
//
// 依赖:宿主机的 mock GGUF 服务器 + adb reverse(见 android/scripts/mock_gguf_server.py)。
// 服务器不在时**跳过**而不是失败 —— 这类下发测试依赖外部环境,不该拖红全仓回归。
//
// 跑法:
//   python android/scripts/mock_gguf_server.py --port 8099
//   adb reverse tcp:8099 tcp:8099
//   ./gradlew :core:local:connectedDebugAndroidTest \
//     -Pandroid.testInstrumentationRunnerArguments.class=com.muse.local.DownloadPackInstrumentedTest

package com.muse.local

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlinx.coroutines.runBlocking

@RunWith(AndroidJUnit4::class)
class DownloadPackInstrumentedTest {

    /**
     * 宿主机地址候选。
     *
     * 两条路都可能通,取决于环境:
     *  - 127.0.0.1:走 `adb reverse tcp:8099 tcp:8099`(真机常规做法)
     *  - 10.0.2.2:模拟器专有的宿主机回环别名(本机这个模拟器上 adb reverse 不生效,
     *    实测 nc 直连 127.0.0.1 被拒、10.0.2.2 200 OK)
     *  - 10.0.3.2:Genymotion 的别名
     *
     * 端口可用 instrumentation 参数覆盖:
     *   -Pandroid.testInstrumentationRunnerArguments.port=8099
     */
    private val port: String =
        InstrumentationRegistry.getArguments().getString("port") ?: "8099"

    private val hostCandidates = listOf("127.0.0.1", "10.0.2.2", "10.0.3.2")

    /** 找出第一个能连通的宿主机地址;都不通返回 null */
    private fun reachableHost(): String? = hostCandidates.firstOrNull { host ->
        runCatching {
            val conn = URL("http://$host:$port/health").openConnection() as HttpURLConnection
            conn.connectTimeout = 2000
            conn.readTimeout = 2000
            conn.requestMethod = "GET"
            conn.inputStream.use { it.readBytes() }
            conn.responseCode == 200
        }.getOrDefault(false)
    }

    @Test
    fun downloadPack_savesWithCanonicalNames_andCountsAsInstalled() = runBlocking {
        val instr = InstrumentationRegistry.getInstrumentation()
        val manager = LocalModelManager(instr.targetContext)

        val host = reachableHost()
        if (host == null) {
            println("[DL-SKIP] mock GGUF server 未就绪" +
                "(需 python scripts/mock_gguf_server.py --port $port,并保证设备能访问宿主机的 $port)," +
                "跳过")
            return@runBlocking
        }
        println("[DL] 使用宿主机地址 $host:$port")

        val pack = AsrModelPack(
            id = "mock-asr",
            displayName = "Mock 语音包",
            modelFileName = "mock-asr-model.gguf",
            projectorFileName = "mock-asr-model-mmproj.gguf",
            approximateBytes = 101L * 1024 * 1024,
            modelUrl = "http://$host:$port/gguf/upstream-name-model.gguf",   // 刻意与规范名不同
            projectorUrl = "http://$host:$port/gguf/upstream-name-mmproj.gguf",
        )

        // 清理:上一个用例可能留下了同名文件
        File(manager.modelsDir, pack.modelFileName).delete()
        File(manager.modelsDir, pack.projectorFileName!!).delete()

        val result = manager.downloadPack(pack)
        assertTrue("下载应成功: ${result.exceptionOrNull()?.message}", result.isSuccess)

        // ① 落盘
        val modelFile = File(manager.modelsDir, pack.modelFileName)
        val projFile = File(manager.modelsDir, pack.projectorFileName!!)
        assertTrue("主模型应落盘为规范名 ${pack.modelFileName}", modelFile.isFile)
        assertTrue("投影器应落盘为规范名 ${pack.projectorFileName}", projFile.isFile)

        // ② 不能按 URL 末段命名
        assertFalse(
            "不得按 URL 末段命名(那正是'下完了却装不上'的成因)",
            File(manager.modelsDir, "upstream-name-model.gguf").exists(),
        )

        // ③ 装齐了才算装上
        assertTrue("两个文件都在 → isInstalled 为 true", pack.isInstalled(manager.modelsDir))
        assertTrue("管理器视角也应判定为已安装", manager.isPackInstalled(pack))

        // 清理,别把 200MB 假模型留在设备上
        modelFile.delete()
        projFile.delete()
    }
}
