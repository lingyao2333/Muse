// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SensitiveTextGate — 内容敏感门禁(在 prompt 离开设备之前拦一道)
//
// 为什么定义在 protocol 而不是直接用 HongyuanDualModelClient:
//   core:inference 只依赖 core:protocol,不该拖进 core:hongyuan(要 JNA + SDK handle)。
//   这里给一个窄接口,由 app 层用真实的基座 client 实现,测试时可替换成假实现。
//
// 基座侧的实情(2026-10-10 逐层核实):
//   HongyuanSDK_DualModelDecide → Router.Decide → ruleEngine.CheckRules
//   内置"隐私敏感词"规则(密码/身份证/银行卡/验证码/社保/房产证),
//   命中返回 should_delegate=false,即**不委派云端**。
//   注意语义:基座做的是**路由决策**,不是内容改写 ——
//   敏感文本不是"洗干净再发",而是"根本不发",这对隐私更正确。
//   基座的 `core/redact` 是真正的 PII 脱敏(正则→<REDACTED>),但**未导出到 C-ABI**,
//   JNI 调不到,所以本层拿不到脱敏后的文本。
package com.muse.protocol

/** 门禁判定结果 */
data class SensitiveVerdict(
    /** true = 内容含敏感信息,应当留在本地 */
    val isSensitive: Boolean,
    /** 命中的规则名 / 判定理由,用于日志与 UI 提示 */
    val reason: String = "",
    /** 决策不可用(SDK 未加载等)。true 时上层按"不敏感"处理 */
    val degraded: Boolean = false,
) {
    companion object {
        /** 门禁不可用时的保守放行 */
        fun unavailable(reason: String) =
            SensitiveVerdict(isSensitive = false, reason = reason, degraded = true)
    }
}

interface SensitiveTextGate {
    /**
     * 判断文本是否含敏感信息。
     *
     * 实现方**不得**抛异常 —— 不可用时返回 [SensitiveVerdict.unavailable]。
     */
    suspend fun check(text: String): SensitiveVerdict
}