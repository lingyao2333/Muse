// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SandboxTest — 沙箱 smoke test 框架(Sprint 27.3)
//
// Android 实现:用独立进程跑 smoke_test executable
// - 通过 Runtime.exec() 启动子进程
// - 用 ProcessBuilder + redirected stdout/stderr
// - 检测 exit code 与超时
//
// 注意:Android 上"真正"的进程隔离需要 fork(),这在 NDK 下可行但复杂。
// Sprint 27.3 简化为:
//   - 子进程 + 自包含 smoke_test
//   - smoke_test 内部验证:能 dlopen、能调基础 capability
//   - 失败时 exit code != 0
//
// 5 平台统一接口,实装差异:
//   - Android:本文件(子进程)
//   - iOS:Sprint 27.5(GCD concurrent queue + 内存限制)
//   - macOS:Sprint 27.4(sandbox-exec)
//   - Linux:Sprint 27.4(bubblewrap)
//   - Windows:Sprint 27.4(Job Object)

package com.muse.plugin.loader

import android.util.Log
import com.muse.plugin.PluginManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File

/**
 * 沙箱 smoke test 结果
 */
data class SandboxTestResult(
    val passed: Boolean,
    val exitCode: Int,
    val output: String,
    val durationMs: Long,
    val rssPeakBytes: Long = 0
)

/**
 * SandboxTest 抽象基类
 */
abstract class SandboxTest(protected val timeoutMs: Long = 30_000L) {

    /**
     * 执行 smoke test
     */
    abstract suspend fun execute(manifest: PluginManifest, finalPath: String): SandboxTestResult

    /**
     * 通用 helper:解析输出中的关键指标
     */
    protected fun parseRssPeak(output: String): Long {
        val match = Regex("RSS_PEAK_BYTES=(\\d+)").find(output)
        return match?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    }
}

/**
 * AndroidProcessSandboxTest — Android 子进程沙箱
 *
 * 启动 smoke_test executable 作为子进程,捕获 exit code + output
 */
class AndroidProcessSandboxTest(
    private val smokeTestExecutable: String,
    private val workDir: File? = null
) : SandboxTest() {

    override suspend fun execute(manifest: PluginManifest, finalPath: String): SandboxTestResult =
        withContext(Dispatchers.IO) {
            val cmd = listOf(
                smokeTestExecutable,
                "--plugin", finalPath,
                "--version", manifest.version,
                "--name", manifest.name
            )

            val processBuilder = ProcessBuilder(cmd).apply {
                if (workDir != null) directory(workDir)
                redirectErrorStream(true)
            }

            val startMs = System.currentTimeMillis()
            try {
                val process = processBuilder.start()
                val output = withTimeout(timeoutMs) {
                    process.inputStream.bufferedReader().use { it.readText() }
                }
                val exitCode = withTimeout(timeoutMs) {
                    process.waitFor()
                }
                val duration = System.currentTimeMillis() - startMs
                val rss = parseRssPeak(output)

                SandboxTestResult(
                    passed = exitCode == 0,
                    exitCode = exitCode,
                    output = output,
                    durationMs = duration,
                    rssPeakBytes = rss
                )
            } catch (e: Exception) {
                val duration = System.currentTimeMillis() - startMs
                Log.e(TAG, "sandbox test failed: ${e.message}", e)
                SandboxTestResult(
                    passed = false,
                    exitCode = -1,
                    output = "exception: ${e.message}",
                    durationMs = duration
                )
            }
        }

    companion object {
        private const val TAG = "AndroidProcessSandboxTest"
    }
}

/**
 * InMemorySandboxTest — 内存 mock(用于单元测试 / 开发环境)
 *
 * 不启动子进程,直接执行一组断言
 */
class InMemorySandboxTest : SandboxTest(timeoutMs = 5_000L) {

    override suspend fun execute(manifest: PluginManifest, finalPath: String): SandboxTestResult {
        val startMs = System.currentTimeMillis()
        val output = buildString {
            appendLine("InMemorySandboxTest for ${manifest.name} v${manifest.version}")
            appendLine("artifact: $finalPath")
            appendLine("capabilities: ${manifest.capabilities.joinToString(", ")}")
            appendLine("RSS_PEAK_BYTES=0")

            // Mock:验证文件存在 + Manifest 字段合法
            val file = File(finalPath)
            if (!file.exists()) {
                appendLine("FAIL: artifact not found")
            } else if (manifest.capabilities.isEmpty()) {
                appendLine("FAIL: no capabilities")
            } else {
                appendLine("PASS")
            }
        }

        val passed = output.contains("PASS") && !output.contains("FAIL")
        val duration = System.currentTimeMillis() - startMs

        return SandboxTestResult(
            passed = passed,
            exitCode = if (passed) 0 else 1,
            output = output,
            durationMs = duration,
            rssPeakBytes = 0
        )
    }
}
