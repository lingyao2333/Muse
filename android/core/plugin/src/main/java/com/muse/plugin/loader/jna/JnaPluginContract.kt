// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// JnaPluginContract — Sprint 28.3 Plugin C-ABI 契约
//
// 外部 plugin 必须导出的 C-ABI 函数(per Plugin SPI 架构 v1.2 §4.4 + Sprint 28.3):
//
//   void* muse_plugin_entry()                    ← 入口符号,返回 opaque plugin handle
//   const char* Plugin_Manifest(void* handle)    ← JSON manifest (name/version/capabilities/artifact)
//   const char* Plugin_Capabilities(void* handle) ← JSON array of capability keys ["infer", "decide", ...]
//   int Plugin_Init(void* handle, void* host_api_handle) ← 0=success; host_api_handle=0 表示 host api 未注入
//   int Plugin_Shutdown(void* handle)            ← 0=success
//   const char* Capability_Invoke(void* handle, const char* cap_name, const char* input_json)
//                                                 ← 统一 dispatch,input/output 都是 JSON
//
// 设计动机:
//   - Capability_Invoke 统一入口 — plugin 作者只需实现一个 dispatch 函数
//     (vs 每个 capability 名都要单独导出)
//   - 所有调用通过 opaque handle — plugin 内部可用 handle 索引状态
//   - HostAPI 暂以 0 占位 — Sprint 28.4+ 实现 HostAPI 注入(类似 sdkshared/host_api.go)
//
// 反射式 JNA 调用说明:同 RealJnaSdkBridge,用 Class.forName + getMethod + invoke
//   避免编译期硬依赖,且兼容 JNA 5.14+ 在 Android 上的 stub 生成限制

package com.muse.plugin.loader.jna

import android.util.Log
import com.muse.plugin.ErrorCode
import com.muse.plugin.PluginException

/**
 * JnaPluginContract — 加载并反射式调用外部 plugin 的 C-ABI 契约
 *
 * 构造时反射解析以下符号(muse_plugin_entry 已由 RealJnaSdkBridge 解析):
 *   - Plugin_Manifest
 *   - Plugin_Capabilities
 *   - Plugin_Init
 *   - Plugin_Shutdown
 *   - Capability_Invoke
 *
 * 构造参数:
 *   - library: dlopen'd library handle(从 RealJnaSdkBridge 传来)
 *   - pluginHandle: opaque plugin handle(从 muse_plugin_entry invoke 拿)
 *
 * 失败语义:
 *   - 任一必需符号缺失 → throw PluginException(LoadFail)
 *   - 符号解析失败 → throw PluginException(LoadFail)
 *
 * 线程安全:
 *   - 所有反射调用的 Function 对象是线程安全的(JNA 保证)
 *   - pluginHandle 由 plugin 自己保证线程安全(Muse 端不修改)
 */
class JnaPluginContract(
    private val library: Any?,
    val pluginHandle: Long
) {
    /**
     * 反射式解析的 Plugin_Manifest Function
     * 签名:(handle: Long) -> String (JSON manifest)
     */
    private val manifestFunc: Any? = resolveFunction("Plugin_Manifest")

    /**
     * Plugin_Capabilities:(handle: Long) -> String (JSON array)
     */
    private val capabilitiesFunc: Any? = resolveFunction("Plugin_Capabilities")

    /**
     * Plugin_Init:(handle: Long, host_api: Long) -> Int
     */
    private val initFunc: Any? = resolveFunction("Plugin_Init")

    /**
     * Plugin_Shutdown:(handle: Long) -> Int
     */
    private val shutdownFunc: Any? = resolveFunction("Plugin_Shutdown")

    /**
     * Capability_Invoke:(handle: Long, cap_name: String, input_json: String) -> String
     */
    private val invokeFunc: Any? = resolveFunction("Capability_Invoke")

    /**
     * 是否成功解析所有必需符号
     */
    val isContractComplete: Boolean
        get() = manifestFunc != null &&
                capabilitiesFunc != null &&
                initFunc != null &&
                shutdownFunc != null &&
                invokeFunc != null

    init {
        if (!isContractComplete) {
            val missing = buildList {
                if (manifestFunc == null) add("Plugin_Manifest")
                if (capabilitiesFunc == null) add("Plugin_Capabilities")
                if (initFunc == null) add("Plugin_Init")
                if (shutdownFunc == null) add("Plugin_Shutdown")
                if (invokeFunc == null) add("Capability_Invoke")
            }
            throw PluginException(
                ErrorCode.PLUGIN_ARTIFACT_CORRUPTED,
                "Plugin C-ABI contract incomplete — missing symbols: $missing. " +
                "Plugin must export all 5 C-ABI functions per Plugin SPI v1.2 §4.4."
            )
        }
        Log.i(TAG, "JnaPluginContract loaded: all 5 C-ABI symbols resolved " +
            "(manifest/capabilities/init/shutdown/invoke)")
    }

    /**
     * 调 Plugin_Manifest(handle) → JSON manifest string
     */
    fun callManifest(): String? = invokeLongStringFunction(manifestFunc, pluginHandle)

    /**
     * 调 Plugin_Capabilities(handle) → JSON array string
     */
    fun callCapabilities(): String? = invokeLongStringFunction(capabilitiesFunc, pluginHandle)

    /**
     * 调 Plugin_Init(handle, host_api_handle)
     *
     * @param hostApiHandle opaque HostAPI handle(0 = 未注入)
     * @return 0 表示成功,非 0 表示错误码
     */
    fun callInit(hostApiHandle: Long = 0L): Int =
        invokeIntFunction(initFunc, pluginHandle, hostApiHandle) ?: -1

    /**
     * 调 Plugin_Shutdown(handle)
     */
    fun callShutdown(): Int =
        invokeIntFunction(shutdownFunc, pluginHandle) ?: -1

    /**
     * 调 Capability_Invoke(handle, cap_name, input_json) → output JSON string
     */
    fun callCapability(capName: String, inputJson: String): String? =
        invokeLongStringStringFunction(invokeFunc, pluginHandle, capName, inputJson)

    private fun resolveFunction(symbolName: String): Any? {
        return try {
            val nativeClass = Class.forName("com.sun.jna.Native")
            library?.let {
                val getFunctionMethod = nativeClass.getMethod(
                    "getFunction",
                    Any::class.java,
                    String::class.java
                )
                val func = getFunctionMethod.invoke(null, it, symbolName)
                if (func != null) {
                    Log.d(TAG, "resolved $symbolName")
                    return func
                }
            }
            // Process symbol lookup fallback(已 dlopen'd lib)
            val getProcessMethod = nativeClass.getMethod("getProcess")
            val process = getProcessMethod.invoke(null)
            val getFunctionMethod = nativeClass.getMethod(
                "getFunction",
                Any::class.java,
                String::class.java
            )
            getFunctionMethod.invoke(process, symbolName).also {
                Log.d(TAG, "resolved $symbolName (via Process lookup)")
            }
        } catch (e: Throwable) {
            Log.w(TAG, "failed to resolve $symbolName: ${e.message}")
            null
        }
    }

    private fun invokeLongStringFunction(func: Any?, vararg args: Any): String? {
        if (func == null) return null
        return try {
            val functionClass = Class.forName("com.sun.jna.Function")
            val invokeMethod = functionClass.getMethod("invoke", Array<Any>::class.java)
            val argsArray = arrayOf<Any>(*args)
            val result = invokeMethod.invoke(func, argsArray)
            result?.toString()
        } catch (e: Throwable) {
            Log.w(TAG, "invoke failed: ${e.message}")
            null
        }
    }

    private fun invokeIntFunction(func: Any?, vararg args: Any): Int? {
        if (func == null) return null
        return try {
            val functionClass = Class.forName("com.sun.jna.Function")
            val invokeMethod = functionClass.getMethod("invoke", Array<Any>::class.java)
            val argsArray = arrayOf<Any>(*args)
            val result = invokeMethod.invoke(func, argsArray)
            when (result) {
                is Int -> result
                is Long -> result.toInt()
                null -> null
                else -> null
            }
        } catch (e: Throwable) {
            Log.w(TAG, "invoke failed: ${e.message}")
            null
        }
    }

    private fun invokeLongStringStringFunction(
        func: Any?,
        handle: Long,
        str1: String,
        str2: String
    ): String? {
        if (func == null) return null
        return try {
            val functionClass = Class.forName("com.sun.jna.Function")
            val invokeMethod = functionClass.getMethod(
                "invoke",
                Array<Any>::class.java,
                Class.forName("[Ljava.lang.Object;")
            )
            // JNA Pointer for String conversion — use simple Object[] with WString/Object
            // For maximum portability, use raw String (JNA 5.x auto-converts String -> const char*)
            val argsArray = arrayOf<Any>(handle, str1, str2)
            val result = invokeMethod.invoke(func, argsArray)
            result?.toString()
        } catch (e: Throwable) {
            Log.w(TAG, "invoke Capability_Invoke failed: ${e.message}")
            null
        }
    }

    companion object {
        private const val TAG = "JnaPluginContract"
    }
}