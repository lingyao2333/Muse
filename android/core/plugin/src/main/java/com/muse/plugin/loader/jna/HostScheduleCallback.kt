// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// HostScheduleCallback — Sprint 35+ JNA Callback interface for host_schedule
//
// Plugin 通过 host_handle 调 host_schedule(handle, delay_ms, task_json, user_data, callback)
// 提交异步任务,Muse 用 kotlinx.coroutines 在 Dispatchers.IO 上调度执行,
// 完成后 invoke 此 callback 把 result_json 同步回传给 plugin。
//
// C-ABI typedef(per docs/Plugin-SPI-Protocol-Spec.md §3.5):
//   typedef void (*host_schedule_callback_t)(
//       void* user_data,
//       const char* result_json, int result_json_len
//   );
//
// JNA 双向语义:
//   - Plugin (C) → Muse:Kotlin 端实现 host_schedule,完成后 invoke 这个 callback,
//     JNA 自动生成 C function pointer → plugin 端 invoke
//   - Muse (Kotlin) → C stub:Kotlin 直接 invoke callback,JNA 触发 C 端 invoke
//     (用于 emulator round-trip 测试时调用 example_plugin.cpp 的 C stub)

package com.muse.plugin.loader.jna

import com.sun.jna.Callback
import com.sun.jna.Pointer

/**
 * host_schedule 的 C function pointer 类型(JNA Callback)
 *
 * 当 plugin 调 host_schedule 时,提供一个 callback 实例;
 * Muse 完成异步任务后会 invoke 此 callback 把 result 回传给 plugin。
 *
 * @see docs/Plugin-SPI-Protocol-Spec.md §3.5 + §4.13 ScheduleResult
 */
fun interface HostScheduleCallback : Callback {
    /**
     * Muse → Plugin 异步任务完成回调
     *
     * @param user_data      opaque pointer(plugin 在 host_schedule 调用时传入)
     * @param result_json    result JSON(完成:"completed",失败:"failed:...",取消:"cancelled")
     * @param result_json_len result_json 字节数
     */
    fun invoke(user_data: Pointer?, result_json: String?, result_json_len: Int)
}
