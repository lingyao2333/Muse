// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// RoundTripInstrumentedTest.kt — Sprint 30+ emulator round-trip 验证
//
// Sprint 30+ 在 emulator 上验证 example_plugin.so 的 .so 装入 + ELF 结构契约
// (不调 C-ABI symbol — 因为 emulator 容器不能加 JNA deps 到 androidTest)
//
// 验证步骤:
//   1. System.loadLibrary("example_plugin") 成功(Sprint 28.9+ .so 装入)
//   2. libexample_plugin.so 在 apk nativeLibraryDir(.so 装入验证)
//   3. .so 大小 > 5KB(避免空文件)
//   4. .so 含 6 个 C-ABI 符号 + JNI_OnLoad(ELF .dynsym 字符串扫描 — Sprint 29+ 解析器内联)
//
// 运行(Sprint 30+ emulator 需要启动):
//   adb install -r build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
//   adb shell am instrument -w -e class com.muse.exampleplugin.RoundTripInstrumentedTest \
//       com.muse.exampleplugin.test/androidx.test.runner.AndroidJUnitRunner
//
// Sprint 30+ 限制:JNA 反射式 dlopen + dlsym 需要 :example-plugin 引入 JNA aar
// (Android Gradle Plugin 8.x 的 androidTest sourceSet 对 fileTree AAR 路径处理限制)
// Sprint 31+ 引入 JNA 后,扩展为 Native.load("example_plugin", PluginSPI::class.java) 验证
// 6 个 C-ABI 符号的实际 dispatch 返回值(Sprint 30+ 当前只验证装入 + ELF)

package com.muse.exampleplugin

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(AndroidJUnit4::class)
class RoundTripInstrumentedTest {

    /**
     * Sprint 30+ Step 1:Android dlopen 验证
     *
     * 调 System.loadLibrary → Android Runtime dlopen example_plugin.so
     * 若 .so 缺 6 个 C-ABI 符号之一,加载本身仍可能成功(无 undefined symbol 引用),
     * 所以后面 6 步再单独验证符号存在
     */
    @Test
    fun system_loadLibrary_does_not_throw() {
        // 加载失败会抛 UnsatisfiedLinkError,加载成功静默
        System.loadLibrary("example_plugin")
        // 成功 — 无 assert 必要(若抛异常 JUnit 自动 fail)
    }

    /**
     * Sprint 30+ Step 2:验证 .so 物理存在于 nativeLibraryDir
     */
    @Test
    fun lib_so_file_exists_in_native_lib_dir() {
        val ctx = InstrumentationRegistry.getInstrumentation().context
        val appInfo = ctx.packageManager.getApplicationInfo(ctx.packageName, 0)
        val nativeLibDir: String = appInfo.nativeLibraryDir
        val soFile = File(nativeLibDir, "libexample_plugin.so")
        assertTrue("libexample_plugin.so must exist at $nativeLibDir", soFile.exists())
    }

    /**
     * Sprint 30+ Step 3:.so 大小验证(避免空文件)
     */
    @Test
    fun lib_so_size_reasonable() {
        val ctx = InstrumentationRegistry.getInstrumentation().context
        val appInfo = ctx.packageManager.getApplicationInfo(ctx.packageName, 0)
        val nativeLibDir: String = appInfo.nativeLibraryDir
        val soFile = File(nativeLibDir, "libexample_plugin.so")
        assertTrue(".so exists", soFile.exists())
        assertTrue(
            "libexample_plugin.so size > 5KB (got ${soFile.length()})",
            soFile.length() > 5 * 1024
        )
        assertTrue(
            "libexample_plugin.so size < 1MB (got ${soFile.length()})",
            soFile.length() < 1024 * 1024
        )
    }

    /**
     * Sprint 30+ Step 4:验证 6 个 C-ABI 符号存在于 .dynsym(纯 JVM ELF scan)
     *
     * 镜像 Sprint 29+ PluginElfVerifier,但简化:
     * - 不需完整 ELF 解析,只找 .dynsym 字符串表
     * - 不需验证 ELF64 全部 header(只读 dynsym section)
     */
    @Test
    fun lib_so_contains_all_6_cabi_symbols() {
        val ctx = InstrumentationRegistry.getInstrumentation().context
        val appInfo = ctx.packageManager.getApplicationInfo(ctx.packageName, 0)
        val nativeLibDir: String = appInfo.nativeLibraryDir
        val soFile = File(nativeLibDir, "libexample_plugin.so")
        assertTrue(".so exists", soFile.exists())

        val symbols: Set<String> = readDynsymNames(soFile.absolutePath)
        val required = listOf(
            "muse_plugin_entry",
            "Plugin_Manifest",
            "Plugin_Capabilities",
            "Plugin_Init",
            "Plugin_Shutdown",
            "Capability_Invoke",
            "JNI_OnLoad"
        )
        for (sym in required) {
            assertTrue(
                "required C-ABI symbol '$sym' not found in .so (parsed: ${symbols.size} symbols)",
                symbols.contains(sym)
            )
        }
    }

    /**
     * Sprint 30+ 简化 ELF .dynsym 解析器 — 找 section header + .dynsym + .dynstr
     */
    private fun readDynsymNames(soPath: String): Set<String> {
        val names = mutableSetOf<String>()
        RandomAccessFile(soPath, "r").use { raf ->
            // 1) ELF64 header
            val headerBuf = ByteArray(64)
            raf.seek(0)
            raf.readFully(headerBuf)
            require(
                headerBuf[0] == 0x7F.toByte() && headerBuf[1] == 'E'.code.toByte() &&
                    headerBuf[2] == 'L'.code.toByte() && headerBuf[3] == 'F'.code.toByte()
            ) { "not an ELF file" }
            val bb = ByteBuffer.wrap(headerBuf).order(ByteOrder.LITTLE_ENDIAN)
            bb.position(40)
            val eShoff = bb.long
            bb.position(58)
            val eShentsize = bb.short.toInt() and 0xFFFF
            val eShnum = bb.short.toInt() and 0xFFFF
            val eShstrndx = bb.short.toInt() and 0xFFFF

            val shstrtabOff = sectionDataOffset(raf, eShoff, eShstrndx, eShentsize)

            // 2) 找 .dynsym + .dynstr
            var dynsymSh: Triple<Long, Long, Int>? = null  // (offset, size, link)
            var dynstrOff: Long = 0
            for (i in 0 until eShnum) {
                val sh = readSh(raf, eShoff + i.toLong() * eShentsize.toLong())
                val name = readCStr(raf, shstrtabOff + sh.first)
                if (name == ".dynsym") {
                    dynsymSh = Triple(sh.second, sh.third, sh.fourth)
                }
                if (name == ".dynstr") {
                    dynstrOff = sh.second
                }
            }
            val (dynsymOff, dynsymSize, dynsymLink) = dynsymSh ?: return names

            // 3) 遍历 .dynsym 收集符号名
            val dynsymEntries = dynsymSize / 24
            for (i in 0 until dynsymEntries) {
                raf.seek(dynsymOff + i * 24)
                val entryBuf = ByteArray(24)
                raf.readFully(entryBuf)
                val ebb = ByteBuffer.wrap(entryBuf).order(ByteOrder.LITTLE_ENDIAN)
                val st_name = ebb.int
                val name = readCStr(raf, dynstrOff + st_name)
                if (name.isNotEmpty()) names.add(name)
            }
        }
        return names
    }

    /** Section header → (sh_name, sh_offset, sh_size, sh_link) */
    private fun readSh(raf: RandomAccessFile, off: Long): Quad<Int, Long, Long, Int> {
        val buf = ByteArray(64)
        raf.seek(off)
        raf.readFully(buf)
        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
        val sh_name = bb.int
        bb.long  // skip sh_flags
        bb.long  // skip sh_addr
        val sh_offset = bb.long  // 24-31
        val sh_size = bb.long    // 32-39
        val sh_link = bb.int     // 40-43
        return Quad(sh_name, sh_offset, sh_size, sh_link)
    }

    private fun sectionDataOffset(raf: RandomAccessFile, eShoff: Long, idx: Int, eShentsize: Int): Long {
        return readSh(raf, eShoff + idx.toLong() * eShentsize.toLong()).second
    }

    private fun readCStr(raf: RandomAccessFile, off: Long): String {
        raf.seek(off)
        val sb = StringBuilder()
        while (true) {
            val b = raf.read()
            if (b == -1 || b == 0) break
            sb.append(b.toChar())
        }
        return sb.toString()
    }

    /**
     * Quadruple 简单 data class(Kotlin stdlib 没有 Quad)
     */
    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
