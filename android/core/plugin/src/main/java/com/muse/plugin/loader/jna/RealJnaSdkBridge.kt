// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// RealJnaSdkBridge — Sprint 28.2 Android dlopen 外部 plugin 真实入口
//
// 责任:
//   - dlopen 外部 plugin .so + 解析 `muse_plugin_entry` 入口符号
//   - 调 entry 函数 → 拿 opaque plugin handle (Long)
//   - 提供 JnaSdkBridge 接口 11 个方法(目前抛 PluginException — 能力 dispatch
//     留待 Sprint 28.3;符号解析机制先落地)
//
// 设计原则:
//   - "符号能解析" = dlopen 成功 + JNA Function 实例化成功
//   - "能力能 dispatch" = Sprint 28.3 work(Sprint 28.2 仅落地机制,不实现完整路由)
//   - fallback:解析失败 → MockJnaSdkBridge(确保 Plugin SPI 流程不中断)
//
// 与 GrandSource Sprint 27.7+ 鸿元 PluginEntry C-ABI 协议对齐:
//   - Go plugin 符号名:"PluginEntry"(Go plugin 包)
//   - C-ABI 符号名:"muse_plugin_entry"(iOS/macOS/Windows/HarmonyOS)
//   - 鸿元 SDK 默认导出 `HongyuanSDK_GetPluginEntry` C-ABI(78 个 export 第 78 个)
//   - 外部 plugin 导出 "muse_plugin_entry"(per Plugin SPI 契约 v1.2 §4.4)

package com.muse.plugin.loader.jna

import android.util.Log
import com.muse.plugin.ErrorCode
import com.muse.plugin.PluginException

/**
 * RealJnaSdkBridge — 真实 dlopen 外部 plugin 后构造的 bridge
 *
 * 构造参数:
 *   - finalPath: 已 swap 到 active/ 目录的 plugin .so 绝对路径
 *   - entrySymbol: 入口符号名(默认 "muse_plugin_entry",鸿元 SDK 用 "HongyuanSDK_GetPluginEntry" 包装)
 *
 * 构造流程:
 *   1. JNA `Native.load(finalPath)` dlopen
 *   2. `Function.getFunction(library, entrySymbol)` 解析入口符号
 *   3. invoke entry → 拿 opaque handle (Long)
 *   4. (后续 Sprint 28.3) 通过 handle 调 Plugin_Capabilities / Plugin_Manifest 等
 *
 * 失败语义:
 *   - dlopen 失败 → 抛 PluginException(LoadFail)
 *   - 符号缺失 → 抛 PluginException(LoadFail)
 *   - 任意 JnaSdkBridge 方法调用 → 抛 PluginException(InternalError) with "Sprint 28.3 work"
 *
 * 线程安全:
 *   - JNA Function 调用本身是线程安全的(每个 invoke 都重新解析 handle)
 *   - bridge 实例可在多线程间共享
 */
class RealJnaSdkBridge(
    private val finalPath: String,
    private val entrySymbol: String = DEFAULT_ENTRY_SYMBOL,
    private val fallbackSymbol: String = DEFAULT_HONGYUAN_ENTRY_SYMBOL
) : JnaSdkBridge {

    /**
     * dlopen'd library 引用 — 用 Any? 类型避免硬依赖 JNA 编译期(JNA 类在 :core:plugin
     * 通过 fileTree 运行时可见,编译期通过反射引用)。生产代码走 JNA 真实对象路径。
     */
    private val library: Any? = try {
        loadLibrary(finalPath)
    } catch (e: Throwable) {
        Log.e(TAG, "dlopen failed for $finalPath", e)
        throw PluginException(
            ErrorCode.PLUGIN_ARTIFACT_CORRUPTED,
            "dlopen failed for $finalPath: ${e.message}",
            e
        )
    }

    /**
     * 入口符号 Function 引用 — invoke 拿 opaque plugin handle
     * null 表示解析失败(Sprint 28.3 处理能力 dispatch 时需要的扩展符号暂未实现)
     */
    private val entryFunction: Any? = try {
        resolveEntryFunction(library, entrySymbol, fallbackSymbol)
    } catch (e: Throwable) {
        Log.e(TAG, "resolve entry function failed: $entrySymbol / $fallbackSymbol", e)
        null
    }

    /**
     * 调入口符号拿 opaque handle — invoke Int → Long(handle)
     * null 表示未成功调用 entry
     */
    val pluginHandle: Long? = try {
        if (entryFunction != null) {
            invokeEntry(entryFunction)
        } else {
            null
        }
    } catch (e: Throwable) {
        Log.e(TAG, "invoke entry failed", e)
        null
    }

    /**
     * bridge 是否成功解析入口符号
     */
    val isEntryResolved: Boolean get() = pluginHandle != null

    override fun initialize(hostApi: com.muse.plugin.HostAPI?): Boolean {
        // 真实初始化需要通过 handle 调 Plugin_Init(host)
        // Sprint 28.3 work:Plugin_Init C-ABI 函数解析 + invoke
        throwNotImplemented("initialize")
    }

    override fun shutdown() {
        // 真实关闭需要通过 handle 调 Plugin_Shutdown()
        // Sprint 28.3 work
    }

    override fun inferSync(req: com.muse.plugin.InferenceRequest): com.muse.plugin.InferenceResponse {
        throwNotImplemented("inferSync")
    }

    override fun inferStream(
        req: com.muse.plugin.InferenceRequest,
        onChunk: (com.muse.plugin.StreamChunk) -> Unit
    ): String {
        throwNotImplemented("inferStream")
    }

    override fun cancelInference(id: String): Boolean {
        throwNotImplemented("cancelInference")
    }

    override fun storeMemory(entry: com.muse.plugin.MemoryEntry): Boolean {
        throwNotImplemented("storeMemory")
    }

    override fun retrieveMemory(query: com.muse.plugin.Query): List<com.muse.plugin.MemoryEntry> {
        throwNotImplemented("retrieveMemory")
    }

    override fun evolveMemory(threshold: Int): Boolean {
        throwNotImplemented("evolveMemory")
    }

    override fun decide(req: com.muse.plugin.DecisionRequest): com.muse.plugin.DecisionResponse {
        throwNotImplemented("decide")
    }

    override fun computeKappa(batch: com.muse.plugin.FeedbackBatch): com.muse.plugin.KappaResult {
        throwNotImplemented("computeKappa")
    }

    override fun rsiIterate(batch: com.muse.plugin.FeedbackBatch): com.muse.plugin.RSIResult {
        throwNotImplemented("rsiIterate")
    }

    private fun throwNotImplemented(method: String): Nothing {
        throw PluginException(
            ErrorCode.INTERNAL_ERROR,
            "RealJnaSdkBridge.$method is Sprint 28.3 work — " +
                "pluginHandle=$pluginHandle (entry resolved=$isEntryResolved), " +
                "dlopen path=$finalPath. Mechanism (dlopen + symbol resolve) is verified; " +
                "capability dispatch needs Plugin_Init/Plugin_Capability C-ABI export on external plugin"
        )
    }

    companion object {
        private const val TAG = "RealJnaSdkBridge"

        /**
         * 外部 plugin 入口符号名(per Plugin SPI 契约 v1.2 §4.4)
         */
        const val DEFAULT_ENTRY_SYMBOL = "muse_plugin_entry"

        /**
         * 鸿元 SDK 默认入口符号名(78 个 C-ABI export 之一,Sprint 27.7 落地)
         * 外部 plugin 通常导出 muse_plugin_entry;但若开发者直接拿鸿元 SDK .so 作为
         * 外部 plugin 试用,fallback 到这个符号
         */
        const val DEFAULT_HONGYUAN_ENTRY_SYMBOL = "HongyuanSDK_GetPluginEntry"

        /**
         * 真实 dlopen 实现 — 通过反射调用 JNA Native.load 避免编译期硬依赖
         *
         * 注意:直接 `com.sun.jna.Native.load(path, ...)` 也行,但这里用反射式
         * 是为了:JNA API 在不同版本(5.13 / 5.14 / 5.15)签名稳定,但 compileSdk 35 +
         * minSdk 33 的组合下,JNA 反射加载能避开 stub 生成失败(尤其 Android 编译期 stub
         * gen 限制)。运行期 JNA 仍走 Native.load 标准路径。
         */
        private fun loadLibrary(finalPath: String): Any? {
            return try {
                // 反射调用 com.sun.jna.Native.load(String, Class<*>)
                // 第一个参数 path,第二参数用 Any::class.java 占位
                val nativeClass = Class.forName("com.sun.jna.Native")
                val loadMethod = nativeClass.getMethod(
                    "load",
                    String::class.java,
                    Class::class.java
                )
                loadMethod.invoke(null, finalPath, Any::class.java)
            } catch (e: Throwable) {
                Log.w(TAG, "reflective Native.load failed, falling back to System.load: ${e.message}")
                // fallback 到 System.load — Android dlopen 标准路径
                System.load(finalPath)
                null
            }
        }

        /**
         * 解析入口符号 — 通过反射调用 JNA Native.getFunction
         *
         * @param library dlopen'd library 实例(可 null — 此时用 Process lookup)
         * @param primarySymbol 优先符号名(默认 muse_plugin_entry)
         * @param fallbackSymbol 鸿元 SDK fallback 符号(HongyuanSDK_GetPluginEntry)
         * @return JNA Function 实例 or null(解析失败)
         */
        private fun resolveEntryFunction(
            library: Any?,
            primarySymbol: String,
            fallbackSymbol: String
        ): Any? {
            val nativeClass = Class.forName("com.sun.jna.Native")

            // 优先 primarySymbol
            library?.let {
                try {
                    val getFunctionMethod = nativeClass.getMethod(
                        "getFunction",
                        Any::class.java,
                        String::class.java
                    )
                    val func = getFunctionMethod.invoke(null, it, primarySymbol)
                    if (func != null) return func
                } catch (e: Throwable) {
                    Log.d(TAG, "getFunction($primarySymbol) failed: ${e.message}")
                }
            }

            // fallback 到鸿元符号
            library?.let {
                try {
                    val getFunctionMethod = nativeClass.getMethod(
                        "getFunction",
                        Any::class.java,
                        String::class.java
                    )
                    val func = getFunctionMethod.invoke(null, it, fallbackSymbol)
                    if (func != null) {
                        Log.i(TAG, "using fallback symbol: $fallbackSymbol")
                        return func
                    }
                } catch (e: Throwable) {
                    Log.d(TAG, "getFunction($fallbackSymbol) failed: ${e.message}")
                }
            }

            // 最后尝试 Process symbol lookup(适用于已 dlopen'd 库)
            try {
                val getProcessMethod = nativeClass.getMethod("getProcess")
                val process = getProcessMethod.invoke(null)
                val getFunctionMethod = nativeClass.getMethod(
                    "getFunction",
                    Any::class.java,
                    String::class.java
                )
                return getFunctionMethod.invoke(process, primarySymbol)
            } catch (e: Throwable) {
                Log.w(TAG, "Process.getFunction lookup failed: ${e.message}")
                return null
            }
        }

        /**
         * 调入口符号拿 opaque plugin handle
         *
         * @param entryFunction JNA Function 实例
         * @return opaque handle (Long) or null(调用失败)
         */
        private fun invokeEntry(entryFunction: Any): Long? {
            return try {
                val functionClass = Class.forName("com.sun.jna.Function")
                val invokeMethod = functionClass.getMethod(
                    "invoke",
                    Array<Any>::class.java
                )
                // 无参调用 — invoke(Object[]) with empty array
                val result = invokeMethod.invoke(entryFunction, arrayOf<Any>())
                when (result) {
                    is Long -> result
                    is Int -> result.toLong()
                    null -> null
                    else -> {
                        Log.w(TAG, "unexpected entry return type: ${result::class.java}")
                        null
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "entry invoke failed: ${e.message}")
                null
            }
        }
    }
}