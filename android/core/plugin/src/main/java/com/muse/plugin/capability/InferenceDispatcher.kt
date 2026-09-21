// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// InferenceDispatcher — Sprint 36+ "infer" capability dispatcher
//
// 替换 RealJnaSdkBridge.inferSync() 中 invokeOrThrow("infer", buildInferenceRequest(req))
// + parseInferenceResponse(...) 的两段式调用。
//
// 设计:dispatcher 持有 invoke lambda(默认走 JnaPluginContract.callCapability),
// 内部封装 try/catch + PluginException 转换。
//
// 注:为了简化 v1,dispatcher 只接受 String(inputJson) → String(outputJson);
// 后续 Sprint 36+ 后期会扩展为 typed request/response。

package com.muse.plugin.capability

import com.muse.plugin.ErrorCode
import com.muse.plugin.PluginException

/**
 * 通用 dispatcher base — 持有 invoke lambda,统一错误处理
 *
 * 子类只需传 invoke lambda,自动得到 PluginException(INTERNAL_ERROR) 包装
 *
 * @param capName capability 名字(用于错误信息)
 * @param invoke 实际 invoke 的 lambda((capName, inputJson) → outputJson?)
 */
abstract class AbstractCapabilityDispatcher(
    private val capName: String,
    private val invoke: (String, String) -> String?
) : CapabilityDispatcher {
    override fun dispatch(inputJson: String): String {
        return try {
            invoke(capName, inputJson)
                ?: throw PluginException(
                    ErrorCode.INTERNAL_ERROR,
                    "Capability_Invoke($capName) returned null"
                )
        } catch (e: PluginException) {
            throw e
        } catch (e: Throwable) {
            throw PluginException(
                ErrorCode.INTERNAL_ERROR,
                "$capName dispatch error: ${e.message}",
                e
            )
        }
    }
}

/**
 * "infer" capability dispatcher
 */
class InferenceDispatcher(
    invoke: (String, String) -> String?
) : AbstractCapabilityDispatcher(CapabilityNames.INFER, invoke)

/**
 * "decide" capability dispatcher
 */
class DecideDispatcher(
    invoke: (String, String) -> String?
) : AbstractCapabilityDispatcher(CapabilityNames.DECIDE, invoke)

/**
 * "kappa_compute" capability dispatcher
 */
class KappaDispatcher(
    invoke: (String, String) -> String?
) : AbstractCapabilityDispatcher(CapabilityNames.KAPPA_COMPUTE, invoke)

/**
 * "memory_store" capability dispatcher
 */
class MemoryStoreDispatcher(
    invoke: (String, String) -> String?
) : AbstractCapabilityDispatcher(CapabilityNames.MEMORY_STORE, invoke)

/**
 * "memory_retrieve" capability dispatcher
 */
class MemoryRetrieveDispatcher(
    invoke: (String, String) -> String?
) : AbstractCapabilityDispatcher(CapabilityNames.MEMORY_RETRIEVE, invoke)

/**
 * "memory_evolve" capability dispatcher
 */
class MemoryEvolveDispatcher(
    invoke: (String, String) -> String?
) : AbstractCapabilityDispatcher(CapabilityNames.MEMORY_EVOLVE, invoke)

/**
 * "rsil1_iterate" capability dispatcher
 */
class RSIIterateDispatcher(
    invoke: (String, String) -> String?
) : AbstractCapabilityDispatcher(CapabilityNames.RSIL1_ITERATE, invoke)

/**
 * "lora_train" capability dispatcher(Sprint 27.11+)
 */
class LoRATrainDispatcher(
    invoke: (String, String) -> String?
) : AbstractCapabilityDispatcher(CapabilityNames.LORA_TRAIN, invoke)

/**
 * "lora_apply" capability dispatcher(Sprint 27.11+)
 */
class LoRAApplyDispatcher(
    invoke: (String, String) -> String?
) : AbstractCapabilityDispatcher(CapabilityNames.LORA_APPLY, invoke)

/**
 * Dispatcher registry — 工厂:用 invoke lambda 构造完整 dispatcher map
 *
 * 用法:
 *   val registry = CapabilityDispatcherRegistry { capName, inputJson ->
 *       contract.callCapability(capName, inputJson)
 *   }
 *   registry.dispatch("infer", jsonInput)
 *   registry.get("decide") // 拿具体 dispatcher
 */
class CapabilityDispatcherRegistry(
    invoke: (String, String) -> String?
) {
    private val dispatchers: Map<String, CapabilityDispatcher> = mapOf(
        CapabilityNames.INFER to InferenceDispatcher(invoke),
        CapabilityNames.DECIDE to DecideDispatcher(invoke),
        CapabilityNames.KAPPA_COMPUTE to KappaDispatcher(invoke),
        CapabilityNames.MEMORY_STORE to MemoryStoreDispatcher(invoke),
        CapabilityNames.MEMORY_RETRIEVE to MemoryRetrieveDispatcher(invoke),
        CapabilityNames.MEMORY_EVOLVE to MemoryEvolveDispatcher(invoke),
        CapabilityNames.RSIL1_ITERATE to RSIIterateDispatcher(invoke),
        CapabilityNames.LORA_TRAIN to LoRATrainDispatcher(invoke),
        CapabilityNames.LORA_APPLY to LoRAApplyDispatcher(invoke)
    )

    /**
     * 取指定 cap 的 dispatcher
     */
    fun get(capName: String): CapabilityDispatcher? = dispatchers[capName]

    /**
     * 直接 dispatch(capName, inputJson)— 内部走 dispatcher
     */
    fun dispatch(capName: String, inputJson: String): String {
        val dispatcher = dispatchers[capName]
            ?: throw PluginException(
                ErrorCode.INTERNAL_ERROR,
                "no dispatcher for capability '$capName' (registered: ${dispatchers.keys})"
            )
        return dispatcher.dispatch(inputJson)
    }

    /**
     * 列出所有已注册的 capability 名(用于诊断)
     */
    fun registeredCapabilities(): Set<String> = dispatchers.keys
}