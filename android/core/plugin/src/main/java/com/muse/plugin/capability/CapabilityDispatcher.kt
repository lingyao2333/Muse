// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// CapabilityDispatcher — Sprint 36+ capability dispatch 抽象接口
//
// 目标:替换 RealJnaSdkBridge 中"cap_name 字符串 + build input + invoke + parse output"
// 4 步散落的 if/else 分支为统一接口,使新增 capability 不需要修改 bridge 主体。
//
// 设计:
//   - interface 用 SAM(fun interface),lambda 直接传
//   - 每个 capability 一个 dispatcher 实例(持有 build + parse 逻辑)
//   - RealJnaSdkBridge 维护 Map<String, CapabilityDispatcher>(Sprint 36+ 引入)
//   - PluginManager.get(capName) → dispatcher(可选 Sprint 36+ 后期)
//
// 用法示例:
//   val dispatcher = CapabilityDispatcher { inputJson ->
//       val req = parseInferenceRequest(inputJson)
//       val resp = doInference(req)
//       buildInferenceResponse(resp)
//   }
//   bridge.registerDispatcher("infer", dispatcher)
//
// 调用路径:
//   bridge.inferSync(req)
//     → dispatcherFor("infer").dispatch(buildInferenceRequest(req))
//     → parseInferenceResponse(output, req)
//     (dispatcher 内部已经做完 round-trip,无需 bridge 再 parse)
//
// 注:这是 Sprint 36+ 抽象层的 v1,后续会扩展:
//   - 异步 dispatcher:CapabilityDispatcherAsync(suspend fun dispatch(...))
//   - 流式 dispatcher:CapabilityDispatcherStream
//   - 错误映射:dispatcher 自带错误码 → PluginException 转换

package com.muse.plugin.capability

/**
 * Capability dispatcher — 单 capability 端到端 input → output 抽象
 *
 * 每个实现负责一个 capability 的完整 round-trip:
 *   - build input JSON(从 typed request)
 *   - invoke underlying Capability_Invoke(inputJson)
 *   - parse output JSON(到 typed response)
 *
 * 替换 RealJnaSdkBridge 里"invokeOrThrow + buildXxx + parseXxx"3 处独立方法的散落模式。
 *
 * @see com.muse.plugin.loader.jna.RealJnaSdkBridge 用 Map<String, CapabilityDispatcher> 替代直接 invoke
 */
fun interface CapabilityDispatcher {
    /**
     * 端到端:接收 typed request,返 typed response
     *
     * 注意:此函数签名是 typed input → typed output(不是 String → String)。
     * bridge 内部统一处理 JSON marshal/unmarshal,dispatcher 只关心业务逻辑。
     *
     * 但 v1 简化:dispatcher 接受 String(inputJson),返 String(outputJson) —
     * 这样 dispatcher 可以直接走 JnaPluginContract.callCapability,
     * bridge 不需要重新设计 build/parse 路径。
     *
     * @param inputJson input JSON(由 bridge 序列化)
     * @return output JSON(由 dispatcher 调用 plugin 后返回)
     */
    fun dispatch(inputJson: String): String
}

/**
 * Capability 名字常量 — 对齐 Plugin-SPI-Protocol-Spec.md §4
 *
 * 把 capability 名字从 hardcoded String 提到常量,避免 typo。
 */
object CapabilityNames {
    const val INFER = "infer"
    const val INFER_STREAM = "infer_stream"
    const val CANCEL = "cancel"
    const val MEMORY_STORE = "memory_store"
    const val MEMORY_RETRIEVE = "memory_retrieve"
    const val MEMORY_EVOLVE = "memory_evolve"
    const val DECIDE = "decide"
    const val KAPPA_COMPUTE = "kappa_compute"
    const val RSIL1_ITERATE = "rsil1_iterate"
    const val LORA_TRAIN = "lora_train"
    const val LORA_APPLY = "lora_apply"

    /** 全部 capability 名字(用于 PluginManager 注册表初始化) */
    val ALL: List<String> = listOf(
        INFER, INFER_STREAM, CANCEL,
        MEMORY_STORE, MEMORY_RETRIEVE, MEMORY_EVOLVE,
        DECIDE, KAPPA_COMPUTE, RSIL1_ITERATE,
        LORA_TRAIN, LORA_APPLY
    )
}