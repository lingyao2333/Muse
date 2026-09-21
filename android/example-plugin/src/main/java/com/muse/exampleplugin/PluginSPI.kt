// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PluginSPI.kt — Sprint 31+ 真 JNA 反射式 interface 声明
//
// Sprint 31+ emulator 上完整用法:
//   val lib: PluginSPI = Native.load("example_plugin", PluginSPI::class.java)
//   val handle: Pointer = lib.muse_plugin_entry()
//   val manifest: String = lib.Plugin_Manifest(handle)
//   lib.Plugin_Init(handle, Pointer.NULL) // host_api_handle=0 表示未注入

package com.muse.exampleplugin

import com.sun.jna.Library
import com.sun.jna.Pointer

/**
 * example_plugin C-ABI 6 符号的 JNA interface 声明(Sprint 31+)
 *
 * 必须 `extends Library`(com.sun.jna.Library)— JNA 自动把方法映射到
 * dlopen'd library 的同名 C 函数。
 */
interface PluginSPI : Library {

    /**
     * 入口符号 — 返回 opaque plugin handle(非 NULL)
     */
    fun muse_plugin_entry(): Pointer

    /**
     * 返回 manifest JSON 字符串(对齐 PluginManifest.kt 字段)
     * @return 静态字符串(生命周期 = .so 加载期间,Muse 端不需 free)
     */
    fun Plugin_Manifest(handle: Pointer?): String?

    /**
     * 返回 capabilities JSON array 字符串
     */
    fun Plugin_Capabilities(handle: Pointer?): String?

    /**
     * 初始化 plugin + 缓存 host_api_handle
     * @return 0 = 成功;非 0 = 错误码
     */
    fun Plugin_Init(handle: Pointer?, host_api_handle: Pointer?): Int

    /**
     * 关闭 plugin
     * @return 0 = 成功;非 0 = 错误码
     */
    fun Plugin_Shutdown(handle: Pointer?): Int

    /**
     * 统一 capability dispatch
     * @return output JSON;NULL = 不支持的 capability 或执行失败
     */
    fun Capability_Invoke(
        handle: Pointer?,
        cap_name: String?,
        input_json: String?
    ): String?

    // ====== Sprint 34+ test-only C-ABI getters(验证 C 端 host_* stub 被调用)======
    //
    // 注:JNA Native.register 拦截 C→Kotlin dispatch 基于 PLT/GOT 拦截。
    // 但 Plugin→host_* 的调用是 intra-library call(都在 example_plugin.so 内),
    // 不走 PLT,JNA 没法拦截 — C stub 总是被直接调用。
    // 为让 Kotlin 测试能验证"plugin→host_* dispatch 真的发生了",
    // example_plugin.cpp 暴露这些 getter 返回 C 端计数器 / 最近参数。

    /** 返回 host_log stub 被调用次数 */
    fun get_host_log_count(): Int

    /** 返回 host_secure_store stub 被调用次数 */
    fun get_host_secure_store_count(): Int

    /** 返回 host_schedule stub 被调用次数 */
    fun get_host_schedule_count(): Int

    /** 返回下一个要分配的 schedule_id */
    fun get_next_schedule_id(): Long

    /** 返回最近一次 host_schedule 调用的 delay_ms */
    fun get_last_host_schedule_delay_ms(): Int

    /** 返回最近一次 host_schedule invoke callback 次数 */
    fun get_last_host_schedule_callback_invoke_count(): Int

    // ====== Sprint 36+ host_now / host_uuid / host_metrics reverse round-trip ======

    /** 返回 host_now stub 被调用次数 */
    fun get_host_now_count(): Int

    /** 返回 host_uuid stub 被调用次数 */
    fun get_host_uuid_count(): Int

    /** 返回 host_metrics stub 被调用次数 */
    fun get_host_metrics_count(): Int

    // ====== Sprint 37+ host_secure_load / host_secure_delete / host_persona_info ======

    /** 返回 host_secure_load stub 被调用次数 */
    fun get_host_secure_load_count(): Int

    /** 返回 host_secure_delete stub 被调用次数 */
    fun get_host_secure_delete_count(): Int

    /** 返回 host_persona_info stub 被调用次数 */
    fun get_host_persona_info_count(): Int
}
