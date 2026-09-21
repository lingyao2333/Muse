// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PluginSPI.kt — Sprint 30+ JNA 反射式 interface 声明(stub Any,Sprint 31+ 真 JNA)
//
// Sprint 31+ 用法(在 emulator + JNA aar 依赖下):
//   val lib = Native.load("example_plugin", PluginSPI::class.java)
//   val handle = lib.muse_plugin_entry()
//   val manifest = lib.Plugin_Manifest(handle)
//
// Sprint 30+:JNA deps 暂未加到 :example-plugin(Sprint 31+ 才加),
// 所以当前 PluginSPI 用 stub Any 类型,interface 文档化,真实现留 Sprint 31+

package com.muse.exampleplugin

/**
 * example_plugin C-ABI 6 符号的 JNA interface 声明(参考实现)
 *
 * Sprint 31+:在 :example-plugin build.gradle.kts 加 JNA aar 依赖,然后
 * `import com.sun.jna.Library` + `import com.sun.jna.Pointer` 替换 stub 类型。
 */
interface PluginSPI {

    fun muse_plugin_entry(): Any
    fun Plugin_Manifest(handle: Any?): String?
    fun Plugin_Capabilities(handle: Any?): String?
    fun Plugin_Init(handle: Any?, host_api_handle: Any?): Int
    fun Plugin_Shutdown(handle: Any?): Int
    fun Capability_Invoke(handle: Any?, cap_name: String?, input_json: String?): String?
}
