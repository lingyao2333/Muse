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
}
