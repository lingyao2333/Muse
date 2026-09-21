// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// HostAPI.kt — Sprint 33+ example_plugin 暴露的 host_* C 回调 JNA interface
//
// example_plugin.cpp 提供 host_log + host_secure_store 的 stub 实现(记录调用),
// 通过 JNA Native.register + 这个 interface,Kotlin 测试代码可以模拟 Muse 端:
//   - plugin 调 host_log → JNA dispatch → Kotlin impl
//   - plugin 调 host_secure_store → JNA dispatch → Kotlin impl
//
// 注:实际 Muse 端的 JnaHostAPIAdapter 也用同样的 interface 反射调外部 plugin
// (见 docs/Plugin-SPI-Protocol-Spec.md §3.1 host_log C 签名)

package com.muse.exampleplugin

import com.sun.jna.Library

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
}