// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// JnaHongyuanDualModelClient — implements HongyuanDualModelClient over 鸿元 v45.29+ C-ABI
//
// v45.29 Sprint 26 重构:
// - JNA 签名改单 JSON 参:`HongyuanSDK_DualModelDecide(handle, inputJSON)`
//   对齐鸿元端实装(GrandSource/sdkshared/dual_model.go:90)
// - 输入 JSON:{ input, mode, privacy_level }
// - 输出 JSON(9 字段):{ should_delegate, strategy, confidence, reason,
//   fallback_rule, fallback_chain, matched_rule, intent, mode }
// - strategy snake_case → Muse Strategy 枚举映射
//   鸿元返 local_first / local_only / cloud_first 三种 HandoffStrategy
// - privacyLevel 走 Muse 端 PrivacyLevelEstimator 委托(鸿元端无此字段)
// - complexity 由 input.mode 启发式派生(conservative→SIMPLE, balanced→MEDIUM,
//   aggressive→COMPLEX;鸿元端也无此字段)
//
// 决策延迟预算 < 10ms(纯规则,不能调 LLM)。

package com.hongyuan.sdk.v45

import com.muse.protocol.hongyuan.ComplexityLevel
import com.muse.protocol.hongyuan.DualModelDecision
import com.muse.protocol.hongyuan.DualModelQuery
import com.muse.protocol.hongyuan.HongyuanDualModelClient
import com.muse.protocol.hongyuan.Strategy as MuseStrategy
import com.sun.jna.Pointer
import kotlinx.serialization.Serializable

/**
 * 鸿元 C-ABI DualModelDecide 输入 JSON 镜像
 *
 * 字段命名严格对齐鸿元 sdkshared/dual_model.go `decideRequestInput`:
 * - input: 自然语言查询
 * - mode: conservative / balanced / aggressive(默认 balanced)
 * - privacy_level: 0=Public 1=Internal 2=Sensitive 3=Private(默认 0)
 *
 * v45.29 Sprint 26:从 7 字段(Kotlin DualModelQuery)映射到 3 字段(C-ABI 输入)。
 *   - queryText → input
 *   - cloudEnabled / isOffline / requiresMemory / requiresTools 不在鸿元决策器消费,
 *     由 Muse InferenceRouter 在调 C-ABI 之前用 fallback 链管理
 *   - personaJson 暂不传(鸿元 classifier 用 privacy_level + input 自行分类 intent)
 */
@Serializable
internal data class DualModelDecideRequestJson(
    val input: String,
    val mode: String = "balanced",
    val privacy_level: Int = 0,
)

/**
 * 鸿元 C-ABI DualModelDecide 返回 JSON 镜像(9 字段)
 *
 * v45.29 Sprint 26:从 4 字段旧镜像(strategy/reason/privacyLevel/complexity)→
 * 9 字段新镜像,严格对齐鸿元 sdkshared/dual_model.go `decideResponseOutput`。
 */
@Serializable
internal data class DualModelDecideResponseJson(
    val should_delegate: Boolean = false,
    val strategy: String = "local_first",
    val confidence: Double = 0.0,
    val reason: String = "",
    val fallback_rule: String = "",
    val fallback_chain: List<String> = emptyList(),
    val matched_rule: String = "",
    val intent: String = "",
    val mode: String = "balanced",
)

/**
 * JNA-backed HongyuanDualModelClient
 *
 * @param native 鸿元 v45.29+ JNA interface(测试可注入 mock 实现)
 * @param handle 鸿元 SDK instance handle
 * @param privacyEstimator 隐私等级计算委托(可空,默认 DefaultPrivacyLevelEstimator)
 */
internal class JnaHongyuanDualModelClient(
    private val native: HongyuanV45Native,
    private val handle: Long,
    private val privacyEstimator: PrivacyLevelEstimator = DefaultPrivacyLevelEstimator,
) : HongyuanDualModelClient {

    override suspend fun decide(query: DualModelQuery): DualModelDecision {
        // 1. 组装 C-ABI 输入 JSON
        val inputJson = v45Json.encodeToString(
            DualModelDecideRequestJson.serializer(),
            DualModelDecideRequestJson(
                input = query.queryText,
                // personaJson 携带 PRIVATE 标识 → privacy_level 派 3
                // 否则默认 1(中性);Muse 端 estimator 不动,这里只做镜像翻译
                mode = "balanced",
                privacy_level = privacyLevelForQuery(query),
            ),
        )

        val ptr = native.HongyuanSDK_DualModelDecide(
            handle = handle,
            inputJSON = inputJson,
        ) ?: return offlineFallback(query, "鸿元 C-ABI 返回 null")

        val json = readCString(ptr) ?: return offlineFallback(query, "鸿元 C-ABI cstring null")

        return try {
            val r = v45Json.decodeFromString(
                DualModelDecideResponseJson.serializer(),
                json,
            )
            DualModelDecision(
                strategy = mapStrategy(r.strategy),
                reason = r.reason.ifBlank { "鸿元 matched_rule=${r.matched_rule}" },
                privacyLevel = privacyEstimator.estimate(query, parsePersonaType(query.personaJson))
                    .coerceIn(0, 3),
                complexity = mapComplexity(r.mode, query),
                fallbackChain = r.fallback_chain.mapNotNull { runCatching { mapStrategy(it) }.getOrNull() },
            )
        } catch (e: Exception) {
            offlineFallback(query, "JSON 解析失败: ${e.message?.take(100)}")
        }
    }

    /**
     * 解析 personaJson → PersonaType(为 estimator 提供 persona 上下文)
     *
     * personaJson 是鸿元/Muse 通用格式,简化提取 personaType 字段。
     * 解析失败 fallback 到 MASTER。
     */
    private fun parsePersonaType(personaJson: String): com.muse.protocol.PersonaType {
        val regex = Regex(""""personaType"\s*:\s*"([A-Z]+)"""")
        val raw = regex.find(personaJson)?.groupValues?.get(1) ?: return com.muse.protocol.PersonaType.MASTER
        return runCatching { com.muse.protocol.PersonaType.valueOf(raw) }
            .getOrDefault(com.muse.protocol.PersonaType.MASTER)
    }

    /**
     * 从 DualModelQuery 派生 privacy_level 给鸿元 classifier 消费
     *
     * 优先级:personaJson PRIVATE → 3 > 默认 1(Muse 业务策略)。
     * 与 estimator 不重复(estimator 算 Muse 端落库隐私等级,C-ABI 输入是给鸿元
     * audit field)。
     */
    private fun privacyLevelForQuery(query: DualModelQuery): Int {
        return if (parsePersonaType(query.personaJson) == com.muse.protocol.PersonaType.PRIVATE) 3 else 1
    }

    /**
     * 鸿元 HandoffStrategy 字符串(snake_case)→ Muse Strategy 枚举
     *
     * 鸿元端实装(GrandSource/core/dual_model/local_first.go:String()):
     *   - HandoffStrategyLocalFirst → "local_first"   → LOCAL_FIRST
     *   - HandoffStrategyLocalOnly  → "local_only"    → OFFLINE_ONLY
     *   - HandoffStrategyCloudFirst → "cloud_first"   → REMOTE_FIRST
     *
     * 注意:鸿元返 snake_case,**不是** PascalCase(Sprint 25 G 项之前的 Muse 端映射
     * "LocalFirst"/"OfflineFirst" 是错的)。所有无效字符串 fallback 到 HYBRID_AUTO。
     */
    private fun mapStrategy(s: String): MuseStrategy = when (s) {
        "local_first" -> MuseStrategy.LOCAL_FIRST
        "local_only" -> MuseStrategy.OFFLINE_ONLY
        "cloud_first" -> MuseStrategy.REMOTE_FIRST
        // 兼容旧 PascalCase(SDK 升级期间灰度,后续 sprint 移除)
        "LocalFirst", "OfflineFirst" -> MuseStrategy.LOCAL_FIRST
        "RemoteFirst", "OnlineFirst" -> MuseStrategy.REMOTE_FIRST
        "CacheOnly" -> MuseStrategy.CACHE_ONLY
        "HybridAuto", "Auto" -> MuseStrategy.HYBRID_AUTO
        "OfflineOnly", "Offline" -> MuseStrategy.OFFLINE_ONLY
        else -> MuseStrategy.HYBRID_AUTO
    }

    /**
     * 由鸿元 mode 字符串 + Muse query 派生 ComplexityLevel
     *
     * 鸿元端无 complexity 字段(只有 mode: conservative|balanced|aggressive)。
     * Muse 端派生规则:
     *   - mode = conservative → SIMPLE(本地优先,简单查询)
     *   - mode = aggressive   → COMPLEX(云端优先,可能多步推理)
     *   - mode = balanced     → 由 query.requiresTools 决定:
     *       requiresTools=true → COMPLEX
     *       requiresMemory=true && requiresTools=false → MEDIUM
     *       else → SIMPLE
     */
    private fun mapComplexity(mode: String, query: DualModelQuery): ComplexityLevel = when (mode) {
        "conservative" -> ComplexityLevel.SIMPLE
        "aggressive" -> ComplexityLevel.COMPLEX
        "balanced" -> when {
            query.requiresTools -> ComplexityLevel.COMPLEX
            query.requiresMemory -> ComplexityLevel.MEDIUM
            else -> ComplexityLevel.SIMPLE
        }
        else -> ComplexityLevel.MEDIUM
    }

    /**
     * 离线 fallback:任意外部失败 → OFFLINE_ONLY + reason 带错误信息
     */
    private fun offlineFallback(query: DualModelQuery, reason: String): DualModelDecision {
        return DualModelDecision(
            strategy = MuseStrategy.OFFLINE_ONLY,
            reason = reason,
            privacyLevel = privacyEstimator.estimate(query, parsePersonaType(query.personaJson))
                .coerceIn(0, 3),
            complexity = ComplexityLevel.SIMPLE,
        )
    }

    private fun readCString(p: Pointer?): String? {
        if (p == null) return null
        val s = p.getString(0, "UTF-8")
        if (native.HongyuanSDK_CStringIsOwned(p) != 0) native.HongyuanSDK_FreeCString(p)
        return s
    }
}

/**
 * 隐私等级估算接口(可注入,Muse 端业务策略)
 *
 * v45.29 Sprint 26:从 `com.muse.inference` 移到 `com.hongyuan.sdk.v45` —
 * JnaHongyuanDualModelClient 现在直接消费 estimator,InferenceRouterDualModelAdapter
 * 仍是 thin forward 但保留自己的 estimator 引用(异常 fallback 路径用)。
 */
fun interface PrivacyLevelEstimator {
    fun estimate(query: DualModelQuery, personaType: com.muse.protocol.PersonaType): Int
}

/**
 * 默认隐私等级估算:PRIVATE persona → 3,其他 → 1
 */
object DefaultPrivacyLevelEstimator : PrivacyLevelEstimator {
    override fun estimate(query: DualModelQuery, personaType: com.muse.protocol.PersonaType): Int {
        return when (personaType) {
            com.muse.protocol.PersonaType.PRIVATE -> 3
            else -> 1
        }
    }
}
