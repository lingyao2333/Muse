// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// HostAPI.kt — Sprint 33+ + Sprint 34+ example_plugin 暴露的 host_* C 回调 JNA interface
//
// example_plugin.cpp 提供 host_log + host_secure_store + host_schedule 的 stub 实现
// (记录调用 + 同步 invoke callback),通过 JNA Native.register + 这个 interface,
// Kotlin 测试代码可以模拟 Muse 端:
//   - plugin 调 host_log → JNA dispatch → Kotlin impl
//   - plugin 调 host_secure_store → JNA dispatch → Kotlin impl
//   - plugin 调 host_schedule → JNA dispatch → Kotlin impl(同步 invoke callback)
//
// 注:实际 Muse 端的 JnaHostAPIAdapter 也用同样的 interface 反射调外部 plugin
// (见 docs/Plugin-SPI-Protocol-Spec.md §3 host_* C 签名)

package com.muse.exampleplugin

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Pointer

/**
 * example_plugin 暴露的 host_* C 回调(per docs/Plugin-SPI-Protocol-Spec.md §3)
 *
 * Sprint 33+ 用法(在 emulator instrumented test 中):
 *   Native.register(HostAPI::class.java, NativeLibrary.getInstance("example_plugin"))
 *   // 现在 plugin 内部调 host_log → JNA dispatch → Kotlin 实现
 */
interface HostAPI : Library {

    /**
     * Plugin → Muse 日志记录
     * C-ABI:void host_log(int64_t host_handle, int level, const char* msg, int msg_len,
     *                    int kv_count, const char** kv_keys, const int* kv_keys_lens,
     *                    const char** kv_values, const int* kv_values_lens)
     */
    fun host_log(
        host_handle: Long,
        level: Int,
        msg: String?,
        msg_len: Int,
        kv_count: Int,
        kv_keys: Array<Any?>?,
        kv_keys_lens: IntArray?,
        kv_values: Array<Any?>?,
        kv_values_lens: IntArray?
    )

    /**
     * Plugin → Muse 安全存储
     * C-ABI:int host_secure_store(int64_t host_handle, const char* key, int key_len,
     *                          const uint8_t* value, int value_len)
     * @return 1=success, 0=fail
     */
    fun host_secure_store(
        host_handle: Long,
        key: String?,
        key_len: Int,
        value: ByteArray?,
        value_len: Int
    ): Int

    /**
     * Plugin → Muse 异步任务调度(Sprint 34+)
     *
     * C-ABI:
     *   int64_t host_schedule(int64_t host_handle, int delay_ms,
     *                         const char* task_json, int task_json_len,
     *                         void* user_data,
     *                         host_schedule_callback_t callback)
     *
     * @param host_handle   handle from Plugin_Init
     * @param delay_ms      延迟毫秒(0=立即,>0=延迟,负数=错误)
     * @param task_json     task descriptor JSON(见 Plugin-SPI-Protocol-Spec.md §4.12)
     * @param task_json_len task_json 字节数
     * @param user_data     opaque pointer(callback 时原样回传)
     * @param callback      C function pointer(Muse 异步完成后调用;可为 null)
     * @return schedule_id > 0 / 0(error) / -1(not implemented)
     */
    fun host_schedule(
        host_handle: Long,
        delay_ms: Int,
        task_json: String?,
        task_json_len: Int,
        user_data: Pointer?,
        callback: HostScheduleCallback?
    ): Long
}

/**
 * host_schedule 的 C function pointer 类型(JNA callback)
 *
 * 当 plugin 调 host_schedule 时,提供一个 callback 实例;
 * Muse 完成异步任务后会 invoke 此 callback 把 result 回传给 plugin。
 *
 * 例:
 * ```
 * val cb = HostScheduleCallback { userData, resultJson, resultJsonLen ->
 *     println("task completed: $resultJson")
 * }
 * hostApi.host_schedule(handle, 0, taskJson, len, null, cb)
 * ```
 */
fun interface HostScheduleCallback : Callback {
    /**
     * Muse → Plugin 异步任务完成回调
     *
     * @param user_data      opaque pointer(plugin 在 host_schedule 调用时传入)
     * @param result_json    result JSON(见 Plugin-SPI-Protocol-Spec.md §4.13)
     * @param result_json_len result_json 字节数
     */
    fun invoke(user_data: Pointer?, result_json: String?, result_json_len: Int)
}
