// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PluginSPI.kt — Sprint 29+ JNA 反射式 interface 声明(参考实现)
//
// 注:Sprint 29+ JVM unit test 不能 dlopen Android NDK .so(bionic libc),
// 所以本接口的编译依赖(com.sun.jna)只在 emulator instrumented test 中需要。
// JVM unit test 编译时用 stub 类型,实际使用留 Sprint 30+ emulator 测试。
//
// Sprint 30+ emulator 上完整用法:
//   val lib = Native.load("example_plugin", PluginSPI::class.java)
//   val handle: Pointer = lib.muse_plugin_entry()
//   val manifest: String = lib.Plugin_Manifest(handle)

package com.muse.exampleplugin

// 用 stub Any 替代 JNA 类型,避免 :example-plugin JVM unit test 编译时依赖 JNA
// (Sprint 30+ emulator instrumented test 可加 JNA 依赖 + 真实 dlopen)
// 实际 JNA 类型:
//   import com.sun.jna.Library
//   import com.sun.jna.Native
//   import com.sun.jna.Pointer

/**
 * example_plugin C-ABI 6 符号的 JNA 接口声明(参考实现)
 *
 * 实际 JNA 类型在 emulator 上替换为:
 *   interface PluginSPI : com.sun.jna.Library {
 *       fun muse_plugin_entry(): com.sun.jna.Pointer
 *       fun Plugin_Manifest(handle: com.sun.jna.Pointer?): String?
 *       ...
 *   }
 */
interface PluginSPI {

    fun muse_plugin_entry(): Any
    fun Plugin_Manifest(handle: Any?): String?
    fun Plugin_Capabilities(handle: Any?): String?
    fun Plugin_Init(handle: Any?, host_api_handle: Any?): Int
    fun Plugin_Shutdown(handle: Any?): Int
    fun Capability_Invoke(handle: Any?, cap_name: String?, input_json: String?): String?
}
