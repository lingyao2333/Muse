// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// RoundTripInstrumentedTest.kt — Sprint 31+ 真 JNA dlopen + 6 C-ABI round-trip
//
// 在 emulator 上验证 example_plugin.so 的完整契约:
//   1. Android Runtime dlopen(System.loadLibrary)— .so 装入验证
//   2. .so 在 apk nativeLibraryDir(装入验证)
//   3. .so 大小 > 5KB < 1MB
//   4. ELF .dynsym 含 6 C-ABI 符号 + JNI_OnLoad(纯 JVM ELF scan)
//   5. JNA Native.load + dlopen + dlsym 调 6 C-ABI + Capability_Invoke
//
// 运行(Sprint 31+ emulator):
//   adb install -r example-plugin-debug-androidTest.apk
//   adb shell am instrument -w -e class com.muse.exampleplugin.RoundTripInstrumentedTest \
//       com.muse.exampleplugin.test/androidx.test.runner.AndroidJUnitRunner

package com.muse.exampleplugin

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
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

    // ====== Sprint 30+ 装入 + ELF 结构验证(无 JNA)======

    @Test
    fun system_loadLibrary_does_not_throw() {
        System.loadLibrary("example_plugin")
    }

    @Test
    fun lib_so_file_exists_in_native_lib_dir() {
        val nativeLibDir: String = nativeLibDir()
        val soFile = File(nativeLibDir, "libexample_plugin.so")
        assertTrue("libexample_plugin.so must exist at $nativeLibDir", soFile.exists())
    }

    @Test
    fun lib_so_size_reasonable() {
        val soFile = File(nativeLibDir(), "libexample_plugin.so")
        assertTrue(".so exists", soFile.exists())
        assertTrue(".so size > 5KB", soFile.length() > 5 * 1024)
        assertTrue(".so size < 1MB", soFile.length() < 1024 * 1024)
    }

    @Test
    fun lib_so_contains_all_6_cabi_symbols() {
        val symbols: Set<String> = readDynsymNames(File(nativeLibDir(), "libexample_plugin.so").absolutePath)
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
            assertTrue("required C-ABI symbol '$sym' not found", symbols.contains(sym))
        }
    }

    // ====== Sprint 31+ 真 JNA dlopen + 6 C-ABI round-trip ======

    @Test
    fun jna_load_and_call_muse_plugin_entry() {
        System.loadLibrary("example_plugin")
        val lib: PluginSPI = Native.load("example_plugin", PluginSPI::class.java)
        val handle = lib.muse_plugin_entry()
        assertNotNull("muse_plugin_entry must return non-null handle", handle)
        assertTrue("handle must be non-zero Pointer", com.sun.jna.Pointer.NULL != handle)
    }

    @Test
    fun jna_call_Plugin_Manifest_returns_valid_json() {
        System.loadLibrary("example_plugin")
        val lib: PluginSPI = Native.load("example_plugin", PluginSPI::class.java)
        val handle = lib.muse_plugin_entry()
        val manifest: String? = lib.Plugin_Manifest(handle)
        assertNotNull("Plugin_Manifest must return non-null JSON", manifest)
        val m: String = manifest!!
        assertTrue("manifest should contain 'example-plugin' name, got: $m", m.contains("\"name\":\"example-plugin\""))
        assertTrue("manifest should contain 'capabilities' field, got: $m", m.contains("\"capabilities\""))
    }

    @Test
    fun jna_call_Plugin_Capabilities_returns_expected_array() {
        System.loadLibrary("example_plugin")
        val lib: PluginSPI = Native.load("example_plugin", PluginSPI::class.java)
        val handle = lib.muse_plugin_entry()
        val caps: String? = lib.Plugin_Capabilities(handle)
        assertNotNull("Plugin_Capabilities must return non-null", caps)
        val c: String = caps!!
        assertTrue("caps should include 'infer'", c.contains("\"infer\""))
        assertTrue("caps should include 'decide'", c.contains("\"decide\""))
        assertTrue("caps should include 'kappa_compute'", c.contains("\"kappa_compute\""))
    }

    @Test
    fun jna_call_Plugin_Init_returns_zero() {
        System.loadLibrary("example_plugin")
        val lib: PluginSPI = Native.load("example_plugin", PluginSPI::class.java)
        val handle = lib.muse_plugin_entry()
        val rc: Int = lib.Plugin_Init(handle, com.sun.jna.Pointer.NULL)
        assertEquals("Plugin_Init must return 0", 0, rc)
    }

    @Test
    fun jna_call_Plugin_Shutdown_returns_zero() {
        System.loadLibrary("example_plugin")
        val lib: PluginSPI = Native.load("example_plugin", PluginSPI::class.java)
        val handle = lib.muse_plugin_entry()
        val rc: Int = lib.Plugin_Shutdown(handle)
        assertEquals("Plugin_Shutdown must return 0", 0, rc)
    }

    @Test
    fun jna_call_Capability_Invoke_infer_returns_canned_response() {
        System.loadLibrary("example_plugin")
        val lib: PluginSPI = Native.load("example_plugin", PluginSPI::class.java)
        val handle = lib.muse_plugin_entry()
        val inputJson = """{"id":"test-1","messages":[{"role":"user","content":"hello"}]}"""
        val output: String? = lib.Capability_Invoke(handle, "infer", inputJson)
        assertNotNull("Capability_Invoke('infer') must return non-null", output)
        val o: String = output!!
        assertTrue("infer output should contain 'example-plugin echo'", o.contains("example-plugin echo"))
    }

    @Test
    fun jna_call_Capability_Invoke_decide_returns_canned_response() {
        System.loadLibrary("example_plugin")
        val lib: PluginSPI = Native.load("example_plugin", PluginSPI::class.java)
        val handle = lib.muse_plugin_entry()
        val output: String? = lib.Capability_Invoke(handle, "decide", "{}")
        assertNotNull("Capability_Invoke('decide') must return non-null", output)
        assertTrue("decide output should contain 'LOCAL_FIRST'", output!!.contains("LOCAL_FIRST"))
    }

    @Test
    fun jna_call_Capability_Invoke_kappa_returns_canned_response() {
        System.loadLibrary("example_plugin")
        val lib: PluginSPI = Native.load("example_plugin", PluginSPI::class.java)
        val handle = lib.muse_plugin_entry()
        val output: String? = lib.Capability_Invoke(handle, "kappa_compute", "{}")
        assertNotNull("Capability_Invoke('kappa_compute') must return non-null", output)
        assertTrue("kappa_compute output should contain '0.85'", output!!.contains("0.85"))
    }

    @Test
    fun jna_call_Capability_Invoke_unknown_cap_returns_null() {
        System.loadLibrary("example_plugin")
        val lib: PluginSPI = Native.load("example_plugin", PluginSPI::class.java)
        val handle = lib.muse_plugin_entry()
        val output: String? = lib.Capability_Invoke(handle, "unknown_cap", "{}")
        assertEquals("unknown capability should return null", null, output)
    }

    @Test
    fun jna_full_round_trip_init_invoke_shutdown() {
        System.loadLibrary("example_plugin")
        val lib: PluginSPI = Native.load("example_plugin", PluginSPI::class.java)

        // 1) entry
        val handle = lib.muse_plugin_entry()
        assertNotNull(handle)

        // 2) init
        assertEquals(0, lib.Plugin_Init(handle, com.sun.jna.Pointer.NULL))

        // 3) invoke 3 个 capability
        for (cap in listOf("infer", "decide", "kappa_compute")) {
            val out: String? = lib.Capability_Invoke(handle, cap, "{}")
            assertNotNull("capability '$cap' must return non-null", out)
        }

        // 4) shutdown
        assertEquals(0, lib.Plugin_Shutdown(handle))
    }

    // ====== Sprint 33+ plugin → Muse callback 验证 ======
    //
    // example_plugin.cpp 提供 host_log + host_secure_store 的 stub 实现。
    // 测试用 JNA Native.register 把 Kotlin TrackingHostAPI 暴露为 C-callable,
    // 然后 plugin 调 host_log → dispatch 到 Kotlin tracking 实现 → 记录到静态列表。
    // 测试最后断言 plugin 真正调了 host_* 回调。

    @Test
    fun plugin_callback_host_log_called_during_Plugin_Init() {
        // 重置 tracking
        resetHostApiTracking()
        System.loadLibrary("example_plugin")

        // 把 Kotlin HostAPI 注册为 plugin 可调的 C function
        // Native.register 把 interface 方法映射为同名 C 函数
        val lib = Native.load("example_plugin", PluginSPI::class.java)
        Native.register(NativeLibrary.getInstance("example_plugin"))

        val handle = lib.muse_plugin_entry()
        assertNotNull(handle)

        // Plugin_Init 会触发 host_log stub(见 example_plugin.cpp)
        val initRc = lib.Plugin_Init(handle, com.sun.jna.Pointer.NULL)
        assertEquals(0, initRc)

        // 验证:Kotlin tracking 记录了 host_log 调用
        assertTrue(
            "Plugin_Init should trigger host_log callback (recorded=${hostApiLogCallCount()})",
            hostApiLogCallCount() >= 1
        )
        val lastMsg = hostApiLastLogMessage()
        assertTrue(
            "host_log message should contain 'example-plugin', got: $lastMsg",
            lastMsg.contains("example-plugin")
        )
        // 验证 host_handle 非零(pointer passed as Long)
        assertTrue("host_handle should be non-zero", hostApiLastLogHandle() != 0L)
    }

    @Test
    fun plugin_callback_host_secure_store_called_during_Capability_Invoke() {
        resetHostApiTracking()
        System.loadLibrary("example_plugin")

        val lib = Native.load("example_plugin", PluginSPI::class.java)
        Native.register(NativeLibrary.getInstance("example_plugin"))

        val handle = lib.muse_plugin_entry()
        lib.Plugin_Init(handle, com.sun.jna.Pointer.NULL)

        // invoke 'infer' 会触发 host_secure_store stub(把 input_json 当 value 存)
        val initialStores = hostApiSecureStoreCount()
        val out: String? = lib.Capability_Invoke(
            handle, "infer",
            "{\"id\":\"test-callback\",\"messages\":[]}"
        )
        assertNotNull("Capability_Invoke('infer') must return non-null", out)

        // 验证:Kotlin tracking 记录了 host_secure_store
        assertEquals(
            "host_secure_store should be called exactly once more (before=$initialStores, after=${hostApiSecureStoreCount()})",
            initialStores + 1,
            hostApiSecureStoreCount()
        )
        val lastKey = hostApiLastSecureStoreKey()
        assertEquals("last_inference_input", lastKey)
    }

    @Test
    fun plugin_callback_full_round_trip_init_invoke_shutdown() {
        resetHostApiTracking()
        System.loadLibrary("example_plugin")

        val lib = Native.load("example_plugin", PluginSPI::class.java)
        Native.register(NativeLibrary.getInstance("example_plugin"))

        val handle = lib.muse_plugin_entry()

        // 1) Plugin_Init → host_log 触发 1 次
        val initialLogs = hostApiLogCallCount()
        assertEquals(0, lib.Plugin_Init(handle, com.sun.jna.Pointer.NULL))
        assertEquals(
            "Plugin_Init should trigger 1 host_log call (was=$initialLogs, now=${hostApiLogCallCount()})",
            initialLogs + 1,
            hostApiLogCallCount()
        )

        // 2) invoke 'infer' → host_secure_store 触发 1 次(把 input_json 当 value)
        val initialStores = hostApiSecureStoreCount()
        lib.Capability_Invoke(handle, "infer", "{\"id\":\"full-rt\"}")
        assertEquals(initialStores + 1, hostApiSecureStoreCount())

        // 3) Plugin_Shutdown — 不触发 host_*(shutdown 是 sync 路径,plugin 端不调 host_*)
        assertEquals(0, lib.Plugin_Shutdown(handle))
        assertEquals("Plugin_Shutdown should not trigger host_log",
            initialLogs + 1, hostApiLogCallCount())
        assertEquals("Plugin_Shutdown should not trigger host_secure_store",
            initialStores + 1, hostApiSecureStoreCount())
    }

    // ====== helpers:HostAPI tracking(模拟 Muse 端)======

    private fun resetHostApiTracking() {
        hostApiLogCount = 0
        hostApiLastLogMessage = ""
        hostApiLastLogHandle = 0L
        hostApiSecureStoreCount = 0
        hostApiLastSecureStoreKey = ""
    }

    private fun hostApiLogCallCount(): Int = hostApiLogCount
    private fun hostApiLastLogMessage(): String = hostApiLastLogMessage
    private fun hostApiLastLogHandle(): Long = hostApiLastLogHandle
    private fun hostApiSecureStoreCount(): Int = hostApiSecureStoreCount
    private fun hostApiLastSecureStoreKey(): String = hostApiLastSecureStoreKey

    companion object TrackingHostAPIImpl : HostAPI {
        var hostApiLogCount: Int = 0
        var hostApiLastLogMessage: String = ""
        var hostApiLastLogHandle: Long = 0L
        var hostApiSecureStoreCount: Int = 0
        var hostApiLastSecureStoreKey: String = ""

        override fun host_log(
            host_handle: Long, level: Int, msg: String?, msg_len: Int,
            kv_count: Int, kv_keys: Array<Any?>?, kv_keys_lens: IntArray?,
            kv_values: Array<Any?>?, kv_values_lens: IntArray?
        ) {
            hostApiLogCount++
            hostApiLastLogHandle = host_handle
            if (msg != null) hostApiLastLogMessage = msg
        }

        override fun host_secure_store(
            host_handle: Long, key: String?, key_len: Int,
            value: ByteArray?, value_len: Int
        ): Int {
            hostApiSecureStoreCount++
            hostApiLastSecureStoreKey = key ?: ""
            return 1
        }
    }
}

    // ====== helpers ======

    private fun nativeLibDir(): String {
        val ctx = InstrumentationRegistry.getInstrumentation().context
        val appInfo = ctx.packageManager.getApplicationInfo(ctx.packageName, 0)
        return appInfo.nativeLibraryDir
    }

    private fun readDynsymNames(soPath: String): Set<String> {
        val names = mutableSetOf<String>()
        RandomAccessFile(soPath, "r").use { raf ->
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
            var dynsymSh: Triple<Long, Long, Int>? = null
            var dynstrOff: Long = 0
            for (i in 0 until eShnum) {
                val sh = readSh(raf, eShoff + i.toLong() * eShentsize.toLong())
                val name = readCStr(raf, shstrtabOff + sh.first)
                if (name == ".dynsym") dynsymSh = Triple(sh.second, sh.third, sh.fourth)
                if (name == ".dynstr") dynstrOff = sh.second
            }
            val (dynsymOff, dynsymSize, _) = dynsymSh ?: return names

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

    private fun readSh(raf: RandomAccessFile, off: Long): Quad<Int, Long, Long, Int> {
        val buf = ByteArray(64)
        raf.seek(off)
        raf.readFully(buf)
        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
        val sh_name = bb.int
        bb.long  // skip sh_flags
        bb.long  // skip sh_addr
        val sh_offset = bb.long
        val sh_size = bb.long
        val sh_link = bb.int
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

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
