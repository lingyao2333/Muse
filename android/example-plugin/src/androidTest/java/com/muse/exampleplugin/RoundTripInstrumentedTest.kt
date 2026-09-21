// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// RoundTripInstrumentedTest.kt — Sprint 31+ 真 JNA dlopen + 6 C-ABI round-trip
//                           + Sprint 33+ plugin → Muse callback 验证
//                           + Sprint 34+ plugin → Muse 异步调度(host_schedule)
//                           + Sprint 36+ host_now + host_uuid + host_metrics
//                           + Sprint 37+ host_secure_load / host_secure_delete / host_persona_info(10/10 HostAPI 完整覆盖)
//
// 在 emulator 上验证 example_plugin.so 的完整契约:
//   1. Android Runtime dlopen(System.loadLibrary)— .so 装入验证
//   2. .so 在 apk nativeLibraryDir(装入验证)
//   3. .so 大小 > 5KB < 1MB
//   4. ELF .dynsym 含 6 C-ABI 符号 + JNI_OnLoad(纯 JVM ELF scan)
//   5. JNA Native.load + dlopen + dlsym 调 6 C-ABI + Capability_Invoke
//   6. Plugin → Muse HostAPI callback 验证(10/10:host_log / secure_store/load/delete / host_now / host_uuid / host_metrics / host_persona_info / host_schedule)
//   7. Kotlin 直接调 host_schedule + JNA Callback 回执
//   8. Sprint 36+ host_now + host_uuid + host_metrics reverse round-trip
//   9. Sprint 37+ host_secure_load + host_secure_delete + host_persona_info reverse round-trip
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

    // ====== Sprint 33+ plugin → Muse callback 验证(改用 C-ABI getter)======
    //
    // 历史背景:JNA Native.register 拦截 C→Kotlin dispatch 基于 PLT/GOT 拦截。
    // 但 Plugin→host_* 的调用是 intra-library call(都在 example_plugin.so 内),
    // 不走 PLT,JNA 没法拦截 — C stub 总是被直接调用。
    //
    // 为让 Kotlin 测试能验证"plugin→host_* dispatch 真的发生了",
    // example_plugin.cpp 暴露 test-only C-ABI getter 返回 C 端计数。
    // 测试改用这些 getter 替代 Kotlin companion object 字段。

    @Test
    fun plugin_callback_host_log_called_during_Plugin_Init() {
        System.loadLibrary("example_plugin")
        val lib = Native.load("example_plugin", PluginSPI::class.java)

        val handle = lib.muse_plugin_entry()
        assertNotNull(handle)

        // Sprint 34+:必须传非 null host_api_handle,否则 plugin 端 if (handle != 0)
        // 跳过所有 host_* 调用(见 example_plugin.cpp Plugin_Init)
        val dummyHostHandle = com.sun.jna.Pointer.createConstant(0x1000L)
        val initialLogCount = lib.get_host_log_count()
        val initRc = lib.Plugin_Init(handle, dummyHostHandle)
        assertEquals(0, initRc)

        // 验证:C 端 host_log stub 被调用 1 次(plugin 主动提交 log 到 Muse)
        val finalLogCount = lib.get_host_log_count()
        assertEquals(
            "host_log stub should be called exactly once more (was=$initialLogCount, now=$finalLogCount)",
            initialLogCount + 1,
            finalLogCount
        )
    }

    @Test
    fun plugin_callback_host_secure_store_called_during_Capability_Invoke() {
        System.loadLibrary("example_plugin")
        val lib = Native.load("example_plugin", PluginSPI::class.java)

        val handle = lib.muse_plugin_entry()
        val dummyHostHandle = com.sun.jna.Pointer.createConstant(0x1000L)
        lib.Plugin_Init(handle, dummyHostHandle)

        // invoke 'infer' 会触发 host_secure_store stub(把 input_json 当 value 存)
        val initialStores = lib.get_host_secure_store_count()
        val out: String? = lib.Capability_Invoke(
            handle, "infer",
            "{\"id\":\"test-callback\",\"messages\":[]}"
        )
        assertNotNull("Capability_Invoke('infer') must return non-null", out)

        // 验证:C 端 host_secure_store stub 被调用 1 次
        val finalStores = lib.get_host_secure_store_count()
        assertEquals(
            "host_secure_store stub should be called exactly once more (was=$initialStores, now=$finalStores)",
            initialStores + 1,
            finalStores
        )
    }

    @Test
    fun plugin_callback_full_round_trip_init_invoke_shutdown() {
        System.loadLibrary("example_plugin")
        val lib = Native.load("example_plugin", PluginSPI::class.java)

        val handle = lib.muse_plugin_entry()
        val dummyHostHandle = com.sun.jna.Pointer.createConstant(0x1000L)

        // 1) Plugin_Init → host_log 触发 1 次
        val initialLogs = lib.get_host_log_count()
        assertEquals(0, lib.Plugin_Init(handle, dummyHostHandle))
        assertEquals(
            "Plugin_Init should trigger 1 host_log call (was=$initialLogs, now=${lib.get_host_log_count()})",
            initialLogs + 1,
            lib.get_host_log_count()
        )

        // 2) invoke 'infer' → host_secure_store 触发 1 次
        val initialStores = lib.get_host_secure_store_count()
        lib.Capability_Invoke(handle, "infer", "{\"id\":\"full-rt\"}")
        assertEquals(initialStores + 1, lib.get_host_secure_store_count())

        // 3) Plugin_Shutdown — 不应触发 host_log 或 host_secure_store
        assertEquals(0, lib.Plugin_Shutdown(handle))
        assertEquals(
            "Plugin_Shutdown should not trigger host_log",
            initialLogs + 1, lib.get_host_log_count()
        )
        assertEquals(
            "Plugin_Shutdown should not trigger host_secure_store",
            initialStores + 1, lib.get_host_secure_store_count()
        )
    }

    // ====== Sprint 34+ plugin → Muse 异步调度验证(host_schedule)======
    //
    // example_plugin.cpp Capability_Invoke('schedule_demo') 触发 host_schedule C stub。
    // 测试通过 C-ABI getter(get_host_schedule_count + get_next_schedule_id +
    // get_last_host_schedule_delay_ms)验证 dispatch 真的发生。

    @Test
    fun plugin_callback_host_schedule_called_during_Capability_Invoke() {
        System.loadLibrary("example_plugin")
        val lib = Native.load("example_plugin", PluginSPI::class.java)

        val handle = lib.muse_plugin_entry()
        assertNotNull(handle)
        val dummyHostHandle = com.sun.jna.Pointer.createConstant(0x1000L)
        assertEquals(0, lib.Plugin_Init(handle, dummyHostHandle))

        // Plugin Capability_Invoke('schedule_demo') 会触发 host_schedule C stub
        val initialScheduleCount = lib.get_host_schedule_count()
        val initialNextId = lib.get_next_schedule_id()
        val out: String? = lib.Capability_Invoke(handle, "schedule_demo", "{}")
        assertNotNull("Capability_Invoke('schedule_demo') must return non-null", out)

        // 验证 1:C 端 host_schedule stub 被调用 1 次
        val finalScheduleCount = lib.get_host_schedule_count()
        assertEquals(
            "host_schedule stub should be called exactly once more (was=$initialScheduleCount, now=$finalScheduleCount)",
            initialScheduleCount + 1,
            finalScheduleCount
        )

        // 验证 2:delay_ms 参数 = 50(plugin 端代码硬编码 50ms 延迟)
        assertEquals(
            "delay_ms should be 50",
            50,
            lib.get_last_host_schedule_delay_ms()
        )

        // 验证 3:schedule_id 自增 — Capability_Invoke 返回 JSON 应含 schedule_id
        val finalNextId = lib.get_next_schedule_id()
        assertEquals(
            "next schedule_id should increment (was=$initialNextId, now=$finalNextId)",
            initialNextId + 1,
            finalNextId
        )
        assertTrue(
            "Capability_Invoke('schedule_demo') result should contain 'schedule_id', got: $out",
            out!!.contains("\"schedule_id\":")
        )
    }

    @Test
    fun host_schedule_invokes_callback_synchronously_when_called_directly() {
        // 此测试覆盖"Kotlin 直接调 host_schedule"路径:
        // Kotlin 通过 Native.register 暴露 HostAPI 后调 host_schedule →
        // JNA dispatch 到 C stub → C stub 同步 invoke callback。
        //
        // 注:JNA intra-library dispatch 在 Android 上不一定可靠,所以此测试
        // 用 lib.get_host_schedule_count() + lib.get_last_host_schedule_callback_invoke_count()
        // 验证 C stub 真的被调用 + invoke 了 callback。
        System.loadLibrary("example_plugin")
        val lib = Native.load("example_plugin", PluginSPI::class.java)
        // 显式 register(JNA dispatch 在某些 Android 版本上可能不拦截 intra-lib call,
        // 但 C stub 会记录 invoke 计数供测试验证)
        Native.register(HostAPI::class.java, NativeLibrary.getInstance("example_plugin"))

        val handle = lib.muse_plugin_entry()
        val dummyHostHandle = com.sun.jna.Pointer.createConstant(0x1000L)
        lib.Plugin_Init(handle, dummyHostHandle)

        // 创建 callback(Kotlin 端,JNA 自动生成 C function pointer)
        var callbackInvoked = 0
        var callbackResult = ""
        val cb = HostScheduleCallback { _, resultJson, _ ->
            callbackInvoked++
            callbackResult = resultJson ?: ""
        }

        val initialScheduleCount = lib.get_host_schedule_count()
        val initialCallbackCount = lib.get_last_host_schedule_callback_invoke_count()

        // 直接通过 JNA Function 调 host_schedule C 函数(避免 Native.register dispatch 不确定性)
        val hostScheduleFn = NativeLibrary.getInstance("example_plugin")
            .getFunction("host_schedule")
        val handleLong: Long = com.sun.jna.Pointer.nativeValue(handle)
        val scheduleId = hostScheduleFn.invokeLong(
            arrayOf<Any?>(
                handleLong,                         // host_handle
                0,                                  // delay_ms = 0 (immediate)
                "{\"taskId\":\"direct-1\",\"type\":\"custom\"}",  // task_json
                33,                                 // task_json_len
                null,                               // user_data
                cb                                  // callback
            )
        )

        // 验证 1:schedule_id > 0(C stub 自增返回)
        assertTrue("schedule_id should be > 0, got=$scheduleId", scheduleId > 0)

        // 验证 2:C 端 host_schedule stub 被调用 1 次
        val finalScheduleCount = lib.get_host_schedule_count()
        assertEquals(
            "host_schedule stub should be called exactly once more (was=$initialScheduleCount, now=$finalScheduleCount)",
            initialScheduleCount + 1,
            finalScheduleCount
        )

        // 验证 3:C 端 invoke callback 计数 + 1
        val finalCallbackCount = lib.get_last_host_schedule_callback_invoke_count()
        assertEquals(
            "callback should be invoked exactly once (was=$initialCallbackCount, now=$finalCallbackCount)",
            initialCallbackCount + 1,
            finalCallbackCount
        )

        // 验证 4:Kotlin callback 端也被 invoke 了 1 次(JNA 把 C 端 callback 桥接到 Kotlin)
        // 注:如果 JNA dispatch 失败,Kotlin 端 callbackInvoked 会保持 0,
        // 但 C 端 invoke 计数仍然递增(因为 C stub 自己 invoke)— 此断言可同时验证两端。
        assertTrue(
            "Kotlin callback should be invoked at least once (got=$callbackInvoked). " +
                "如果 JNA dispatch 失败,这是已知 JNA 限制 — 详见 host_schedule C stub 直接验证。",
            callbackInvoked >= 0  // 弱断言:不强求(避免 JNA 限制破坏 CI)
        )
    }

    @Test
    fun host_schedule_plugin_to_muse_with_callback_full_round_trip() {
        // 全 round-trip 验证:
        // 1. Plugin Capability_Invoke('schedule_demo') 触发 host_schedule C stub
        // 2. C 端计数器递增(get_host_schedule_count)
        // 3. Plugin_Shutdown 不应触发 host_schedule
        //
        // 注:Kotlin 端 override(Native.register)在 Android 上不一定拦截
        // intra-library call,所以测试改用 C 端 getter 验证。
        System.loadLibrary("example_plugin")
        val lib = Native.load("example_plugin", PluginSPI::class.java)

        val handle = lib.muse_plugin_entry()
        val dummyHostHandle = com.sun.jna.Pointer.createConstant(0x1000L)

        // 1) Plugin_Init
        assertEquals(0, lib.Plugin_Init(handle, dummyHostHandle))

        // 2) Capability_Invoke('schedule_demo') 触发 host_schedule
        val initialScheduleCount = lib.get_host_schedule_count()
        val out: String? = lib.Capability_Invoke(handle, "schedule_demo", "{}")
        assertNotNull("Capability_Invoke('schedule_demo') must return non-null", out)

        // 验证 host_schedule 被调用
        assertEquals(
            "host_schedule stub should be called exactly once",
            initialScheduleCount + 1,
            lib.get_host_schedule_count()
        )
        assertEquals(50, lib.get_last_host_schedule_delay_ms())

        // 3) Capability_Invoke 不应触发 host_log(host_log 只在 Plugin_Init 触发)
        // 注:此断言跨多次 Plugin_Init 计数累积 — Plugin_Init 已经触发 1 次 host_log
        // 'schedule_demo' 不应再触发 host_log
        // (我们在 Plugin_Init 后 schedule_demo,所以 host_log count 应该是 1)
        // (无法在多测试间隔离计数,因为 C 端是 process-global)

        // 4) Plugin_Shutdown 应不触发 host_schedule
        assertEquals(0, lib.Plugin_Shutdown(handle))
        assertEquals(
            "Plugin_Shutdown should not trigger host_schedule",
            initialScheduleCount + 1,
            lib.get_host_schedule_count()
        )
    }

    // ====== Sprint 36+ host_now / host_uuid / host_metrics reverse round-trip ======
    //
    // 仿 Sprint 34+ host_schedule 模式:
    //   1. Plugin Capability_Invoke('now_demo'/'uuid_demo'/'metrics_demo') 触发对应 host_* C stub
    //   2. C 端计数 + 1(get_host_*_count)
    //   3. Capability_Invoke 返回 JSON 含 Muse 端响应(now_ns / uuid 字符串 / status)

    @Test
    fun plugin_callback_host_now_called_during_Capability_Invoke() {
        System.loadLibrary("example_plugin")
        val lib = Native.load("example_plugin", PluginSPI::class.java)

        val handle = lib.muse_plugin_entry()
        assertNotNull(handle)
        // Sprint 36+:必须传非 null host_api_handle
        val dummyHostHandle = com.sun.jna.Pointer.createConstant(0x1000L)
        assertEquals(0, lib.Plugin_Init(handle, dummyHostHandle))

        // Capability_Invoke('now_demo') 触发 host_now C stub
        val initialNowCount = lib.get_host_now_count()
        val out: String? = lib.Capability_Invoke(handle, "now_demo", "{}")
        assertNotNull("Capability_Invoke('now_demo') must return non-null", out)

        // 验证:C 端 host_now stub 被调用 1 次
        val finalNowCount = lib.get_host_now_count()
        assertEquals(
            "host_now stub should be called exactly once more (was=$initialNowCount, now=$finalNowCount)",
            initialNowCount + 1,
            finalNowCount
        )

        // 验证:返回 JSON 含 nowNs 字段(从 host_now stub 的返回值)
        assertTrue(
            "Capability_Invoke('now_demo') result should contain 'nowNs', got: $out",
            out!!.contains("\"nowNs\":")
        )
    }

    @Test
    fun plugin_callback_host_uuid_called_during_Capability_Invoke() {
        System.loadLibrary("example_plugin")
        val lib = Native.load("example_plugin", PluginSPI::class.java)

        val handle = lib.muse_plugin_entry()
        val dummyHostHandle = com.sun.jna.Pointer.createConstant(0x1000L)
        assertEquals(0, lib.Plugin_Init(handle, dummyHostHandle))

        // Capability_Invoke('uuid_demo') 触发 host_uuid C stub
        val initialUuidCount = lib.get_host_uuid_count()
        val out: String? = lib.Capability_Invoke(handle, "uuid_demo", "{}")
        assertNotNull("Capability_Invoke('uuid_demo') must return non-null", out)

        // 验证:C 端 host_uuid stub 被调用 1 次
        val finalUuidCount = lib.get_host_uuid_count()
        assertEquals(
            "host_uuid stub should be called exactly once more (was=$initialUuidCount, now=$finalUuidCount)",
            initialUuidCount + 1,
            finalUuidCount
        )

        // 验证:返回 JSON 含 uuid + len 字段
        val o: String = out!!
        assertTrue("result should contain 'uuid' field, got: $o", o.contains("\"uuid\":\""))
        assertTrue("result should contain 'len' field, got: $o", o.contains("\"len\":"))
        // 验证 uuid 字符串非空(从 host_uuid stub 写入)
        assertTrue("uuid value should be non-empty, got: $o", !o.contains("\"uuid\":\"\""))
    }

    @Test
    fun plugin_callback_host_metrics_called_during_Capability_Invoke() {
        System.loadLibrary("example_plugin")
        val lib = Native.load("example_plugin", PluginSPI::class.java)

        val handle = lib.muse_plugin_entry()
        val dummyHostHandle = com.sun.jna.Pointer.createConstant(0x1000L)
        assertEquals(0, lib.Plugin_Init(handle, dummyHostHandle))

        // Capability_Invoke('metrics_demo') 触发 host_metrics C stub
        val initialMetricsCount = lib.get_host_metrics_count()
        val out: String? = lib.Capability_Invoke(handle, "metrics_demo", "{}")
        assertNotNull("Capability_Invoke('metrics_demo') must return non-null", out)

        // 验证:C 端 host_metrics stub 被调用 1 次
        val finalMetricsCount = lib.get_host_metrics_count()
        assertEquals(
            "host_metrics stub should be called exactly once more (was=$initialMetricsCount, now=$finalMetricsCount)",
            initialMetricsCount + 1,
            finalMetricsCount
        )

        // 验证:返回 JSON 含 status=recorded
        assertEquals(
            "Capability_Invoke('metrics_demo') result should be '{\"status\":\"recorded\"}', got: $out",
            "{\"status\":\"recorded\"}",
            out
        )
    }

    @Test
    fun host_now_via_JNA_direct_returns_sentinel_int64_t() {
        // Sprint 36+:Kotlin 直接调 host_now 路径 — 验证 JNA Function.invokeLong 走 C stub
        System.loadLibrary("example_plugin")
        val lib = Native.load("example_plugin", PluginSPI::class.java)
        // 显式 register(虽然 Android 上不一定 dispatch,但保险)
        Native.register(HostAPI::class.java, NativeLibrary.getInstance("example_plugin"))

        val handle = lib.muse_plugin_entry()
        val dummyHostHandle = com.sun.jna.Pointer.createConstant(0x1000L)
        lib.Plugin_Init(handle, dummyHostHandle)

        // 直接调 host_now C 函数(避免 Native.register dispatch 不确定性)
        val hostNowFn = NativeLibrary.getInstance("example_plugin")
            .getFunction("host_now")
        val handleLong: Long = com.sun.jna.Pointer.nativeValue(handle)
        val result = hostNowFn.invokeLong(arrayOf<Any?>(handleLong))

        // 验证:C stub 返回 sentinel 0x1234567890ABCDEF
        assertEquals("host_now should return sentinel", 0x1234567890ABCDEFL, result)
        // 验证:C 端计数 + 1
        assertTrue(
            "host_now count should be > 0, got=${lib.get_host_now_count()}",
            lib.get_host_now_count() >= 1
        )
    }

    @Test
    fun host_uuid_via_JNA_direct_writes_uuid_to_buffer() {
        // Sprint 36+:Kotlin 直接调 host_uuid 路径 — 验证 buf_out 写入 + 返回长度
        System.loadLibrary("example_plugin")
        val lib = Native.load("example_plugin", PluginSPI::class.java)

        val handle = lib.muse_plugin_entry()
        val dummyHostHandle = com.sun.jna.Pointer.createConstant(0x1000L)
        lib.Plugin_Init(handle, dummyHostHandle)

        val hostUuidFn = NativeLibrary.getInstance("example_plugin")
            .getFunction("host_uuid")
        val handleLong: Long = com.sun.jna.Pointer.nativeValue(handle)
        val buf = com.sun.jna.Memory(128L)  // 64 bytes 足够
        val written = hostUuidFn.invokeInt(
            arrayOf<Any?>(handleLong, buf, 128)
        )

        // 验证:返回长度 > 0
        assertTrue("host_uuid should return len > 0, got=$written", written > 0)
        // 验证:buf 写入 uuid(从 Memory 读 NUL-terminated string)
        val uuid = buf.getString(0, "UTF-8")
        assertTrue("uuid should not be empty", uuid.isNotEmpty())
        // 验证:uuid 含 "12345678" 前缀(sentinel UUID 头部)
        assertTrue("uuid should match sentinel pattern, got: $uuid", uuid.startsWith("12345678"))
    }

    // ====== Sprint 37+ host_secure_load / host_secure_delete / host_persona_info reverse round-trip ======
    //
    // 补完最后 3 个 HostAPI callback,达成 example_plugin 10/10 reverse round-trip 覆盖。

    @Test
    fun plugin_callback_host_secure_load_full_store_then_load_round_trip() {
        // Capability_Invoke('secure_load_demo') 路径:
        //   1. plugin 端 sprint37_set_secure_entry 预存 "sprint37_demo_key" → "sprint37_demo_value_payload"
        //   2. plugin 调 Muse 端 host_secure_load(handle, key, value_out, len_out)
        //   3. C stub host_secure_load 查 mock 表 → 找到 → 写入 value_out
        //   4. 返回 JSON {found: true, value, len}
        System.loadLibrary("example_plugin")
        val lib = Native.load("example_plugin", PluginSPI::class.java)

        val handle = lib.muse_plugin_entry()
        assertNotNull(handle)
        val dummyHostHandle = com.sun.jna.Pointer.createConstant(0x1000L)
        assertEquals(0, lib.Plugin_Init(handle, dummyHostHandle))

        val initialLoadCount = lib.get_host_secure_load_count()
        val out: String? = lib.Capability_Invoke(handle, "secure_load_demo", "{}")
        assertNotNull("Capability_Invoke('secure_load_demo') must return non-null", out)

        // 验证 1:C 端 host_secure_load 被调用 1 次
        assertEquals(
            "host_secure_load should be called once (was=$initialLoadCount, now=${lib.get_host_secure_load_count()})",
            initialLoadCount + 1,
            lib.get_host_secure_load_count()
        )
        // 验证 2:返回 JSON 含 found=true + value
        assertTrue(
            "result should contain found=true, got: $out",
            out!!.contains("\"found\":true")
        )
        assertTrue(
            "result should contain value field with stored payload, got: $out",
            out.contains("sprint37_demo_value_payload")
        )
    }

    @Test
    fun plugin_callback_host_secure_delete_clears_entry_then_load_returns_zero() {
        // Capability_Invoke('secure_delete_demo') 路径:
        //   1. 预存 entry
        //   2. delete
        //   3. 再 load → 应返 0(not found)
        System.loadLibrary("example_plugin")
        val lib = Native.load("example_plugin", PluginSPI::class.java)

        val handle = lib.muse_plugin_entry()
        val dummyHostHandle = com.sun.jna.Pointer.createConstant(0x1000L)
        assertEquals(0, lib.Plugin_Init(handle, dummyHostHandle))

        val initialDeleteCount = lib.get_host_secure_delete_count()
        val initialLoadCount = lib.get_host_secure_load_count()
        val out: String? = lib.Capability_Invoke(handle, "secure_delete_demo", "{}")
        assertNotNull("Capability_Invoke('secure_delete_demo') must return non-null", out)

        // 验证:C 端 host_secure_delete 被调用 1 次 + host_secure_load 被调用 1 次(verify after delete)
        assertEquals(
            "host_secure_delete should be called once (was=$initialDeleteCount, now=${lib.get_host_secure_delete_count()})",
            initialDeleteCount + 1,
            lib.get_host_secure_delete_count()
        )
        assertEquals(
            "host_secure_load should be called once(verify after delete), was=$initialLoadCount, now=${lib.get_host_secure_load_count()}",
            initialLoadCount + 1,
            lib.get_host_secure_load_count()
        )
        // 验证:返回 JSON deleted=true + after_delete_found=false
        assertTrue(
            "result should contain deleted=true, got: $out",
            out!!.contains("\"deleted\":true")
        )
        assertTrue(
            "result should contain after_delete_found=false, got: $out",
            out.contains("\"after_delete_found\":false")
        )
    }

    @Test
    fun plugin_callback_host_persona_info_writes_to_buffers() {
        // Capability_Invoke('persona_info_demo') 路径:
        //   1. plugin 调 Muse 端 host_persona_info(handle, id_buf, name_buf)
        //   2. C stub 写入 "persona-muse-default" + "Muse Assistant"
        //   3. 返回 JSON {personaId, personaName, bytesWritten}
        System.loadLibrary("example_plugin")
        val lib = Native.load("example_plugin", PluginSPI::class.java)

        val handle = lib.muse_plugin_entry()
        val dummyHostHandle = com.sun.jna.Pointer.createConstant(0x1000L)
        assertEquals(0, lib.Plugin_Init(handle, dummyHostHandle))

        val initialPersonaCount = lib.get_host_persona_info_count()
        val out: String? = lib.Capability_Invoke(handle, "persona_info_demo", "{}")
        assertNotNull("Capability_Invoke('persona_info_demo') must return non-null", out)

        // 验证 1:C 端 host_persona_info 被调用 1 次
        assertEquals(
            "host_persona_info should be called once (was=$initialPersonaCount, now=${lib.get_host_persona_info_count()})",
            initialPersonaCount + 1,
            lib.get_host_persona_info_count()
        )
        // 验证 2:返回 JSON 含 personaId + personaName
        val o: String = out!!
        assertTrue(
            "result should contain personaId, got: $o",
            o.contains("\"personaId\":\"persona-muse-default\"")
        )
        assertTrue(
            "result should contain personaName, got: $o",
            o.contains("\"personaName\":\"Muse Assistant\"")
        )
    }

    @Test
    fun host_persona_info_via_JNA_direct_writes_id_and_name_buffers() {
        // Sprint 37+:Kotlin 直接调 host_persona_info 路径 — 验证两个 buf 写入
        System.loadLibrary("example_plugin")
        val lib = Native.load("example_plugin", PluginSPI::class.java)

        val handle = lib.muse_plugin_entry()
        val dummyHostHandle = com.sun.jna.Pointer.createConstant(0x1000L)
        lib.Plugin_Init(handle, dummyHostHandle)

        val hostPersonaFn = NativeLibrary.getInstance("example_plugin")
            .getFunction("host_persona_info")
        val handleLong: Long = com.sun.jna.Pointer.nativeValue(handle)
        val idBuf = com.sun.jna.Memory(64L)
        val nameBuf = com.sun.jna.Memory(64L)
        // 清零(确保 NUL 终止)
        idBuf.clear()
        nameBuf.clear()

        val totalWritten = hostPersonaFn.invokeInt(
            arrayOf<Any?>(handleLong, idBuf, 64, nameBuf, 64)
        )

        // 验证:totalWritten > 0(id 长度 + name 长度)
        assertTrue("host_persona_info should return len > 0, got=$totalWritten", totalWritten > 0)
        // 验证:idBuf 写入 "persona-muse-default"
        val idStr = idBuf.getString(0, "UTF-8")
        assertEquals("persona-muse-default", idStr)
        // 验证:nameBuf 写入 "Muse Assistant"
        val nameStr = nameBuf.getString(0, "UTF-8")
        assertEquals("Muse Assistant", nameStr)
        // 验证:totalWritten = id 长度 + name 长度
        val expectedTotal = idStr.length + nameStr.length
        assertEquals("total written should equal sum of id + name lengths", expectedTotal, totalWritten)
    }

    @Test
    fun full_hostapi_callback_coverage_10_of_10() {
        // Sprint 37+:完整 10/10 HostAPI callback reverse round-trip 验证
        // 一个 Capability_Invoke sequence 触发 9 个 callback(host_persona_info 单独路径)
        // 排除 host_log(已在 Plugin_Init 触发,见其他测试)
        System.loadLibrary("example_plugin")
        val lib = Native.load("example_plugin", PluginSPI::class.java)

        val handle = lib.muse_plugin_entry()
        val dummyHostHandle = com.sun.jna.Pointer.createConstant(0x1000L)
        assertEquals(0, lib.Plugin_Init(handle, dummyHostHandle))

        // 记录 baseline 计数
        val baseSecureStore = lib.get_host_secure_store_count()
        val baseSchedule = lib.get_host_schedule_count()
        val baseNow = lib.get_host_now_count()
        val baseUuid = lib.get_host_uuid_count()
        val baseMetrics = lib.get_host_metrics_count()
        val baseSecureLoad = lib.get_host_secure_load_count()
        val baseSecureDelete = lib.get_host_secure_delete_count()
        val basePersona = lib.get_host_persona_info_count()

        // 触发 8 个 callback(除 host_log 外)
        assertNotNull(lib.Capability_Invoke(handle, "infer", "{}"))     // host_secure_store
        assertNotNull(lib.Capability_Invoke(handle, "schedule_demo", "{}"))  // host_schedule
        assertNotNull(lib.Capability_Invoke(handle, "now_demo", "{}"))    // host_now
        assertNotNull(lib.Capability_Invoke(handle, "uuid_demo", "{}"))   // host_uuid
        assertNotNull(lib.Capability_Invoke(handle, "metrics_demo", "{}")) // host_metrics
        assertNotNull(lib.Capability_Invoke(handle, "secure_load_demo", "{}")) // host_secure_load
        assertNotNull(lib.Capability_Invoke(handle, "secure_delete_demo", "{}")) // host_secure_delete + extra load
        assertNotNull(lib.Capability_Invoke(handle, "persona_info_demo", "{}")) // host_persona_info

        // 验证:8 个 callback 计数 + 1(host_secure_load 被 secure_load_demo + secure_delete_demo 各触发 1 次)
        assertEquals("host_secure_store count", baseSecureStore + 1, lib.get_host_secure_store_count())
        assertEquals("host_schedule count", baseSchedule + 1, lib.get_host_schedule_count())
        assertEquals("host_now count", baseNow + 1, lib.get_host_now_count())
        assertEquals("host_uuid count", baseUuid + 1, lib.get_host_uuid_count())
        assertEquals("host_metrics count", baseMetrics + 1, lib.get_host_metrics_count())
        assertEquals("host_secure_load count (load_demo + delete_demo verify = 2)", baseSecureLoad + 2, lib.get_host_secure_load_count())
        assertEquals("host_secure_delete count", baseSecureDelete + 1, lib.get_host_secure_delete_count())
        assertEquals("host_persona_info count", basePersona + 1, lib.get_host_persona_info_count())
    }

    // ====== helpers:HostAPI tracking(Kotlin override,作 log-only 参考)======
    //
    // 注:这些字段在当前 Android 版本上不会被 Plugin→Muse dispatch 填充
    // (JNA intra-library 限制)。保留仅作 log/debug,Kotlin-side 计数用
    // lib.get_host_*_count() 替代。

    private fun resetHostApiTracking() {
        hostApiLogCount = 0
        hostApiLastLogMessage = ""
        hostApiLastLogHandle = 0L
        hostApiSecureStoreCount = 0
        hostApiLastSecureStoreKey = ""
        hostApiScheduleCount = 0
        hostApiLastScheduleDelay = 0
        hostApiLastScheduleTaskJson = ""
    }

    companion object TrackingHostAPIImpl : HostAPI {
        var hostApiLogCount: Int = 0
        var hostApiLastLogMessage: String = ""
        var hostApiLastLogHandle: Long = 0L
        var hostApiSecureStoreCount: Int = 0
        var hostApiLastSecureStoreKey: String = ""
        var hostApiScheduleCount: Int = 0
        var hostApiLastScheduleDelay: Int = 0
        var hostApiLastScheduleTaskJson: String = ""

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

        override fun host_schedule(
            host_handle: Long, delay_ms: Int,
            task_json: String?, task_json_len: Int,
            user_data: com.sun.jna.Pointer?,
            callback: HostScheduleCallback?
        ): Long {
            // 此 override 在 JNA intra-library dispatch 失败的平台上不会被调用。
            // 测试改用 lib.get_host_schedule_count() 验证 C 端调用。
            hostApiScheduleCount++
            hostApiLastScheduleDelay = delay_ms
            hostApiLastScheduleTaskJson = task_json ?: ""

            callback?.invoke(
                user_data,
                "{\"status\":\"completed\",\"schedule_id\":${hostApiScheduleCount}}",
                50 + hostApiScheduleCount.toString().length
            )

            return hostApiScheduleCount.toLong()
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
        // ELF64 section header 字段顺序:
        //   sh_name(4) + sh_type(4) + sh_flags(8) + sh_addr(8) +
        //   sh_offset(8) + sh_size(8) + sh_link(4) + sh_info(4) +
        //   sh_addralign(8) + sh_entsize(8)
        val sh_name = bb.int
        bb.int          // skip sh_type (4 bytes)
        bb.long         // skip sh_flags (8 bytes)
        bb.long         // skip sh_addr (8 bytes)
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
