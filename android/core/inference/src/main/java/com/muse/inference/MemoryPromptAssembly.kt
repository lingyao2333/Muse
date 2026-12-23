// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemoryPromptAssembly — 记忆注入的 prompt 组装
//
// 为什么从 FastPathBackend 私有方法抽出来:
//   记忆注入格式是**产品级可变量**,不是实现细节。同一批记忆用不同格式呈现给
//   端侧模型,端到端效果差异显著。把它抽成可枚举的格式后,生产链路与评测
//   链路共用同一份实现 —— 评测结论不会因为"复刻模板漂移"而失真。
//
// 格式沿革(全部是真实存在过的格式,不是为评测编的):
//   - KEY_VALUE : Sprint 51 之前的生产格式
//                 "## 记忆上下文" / "- [salience] key = value"
//   - DIALOGUE  : Sprint 51 至今的生产格式(Sprint 51 commit 5a9690b)
//                 "## 此前对话摘要" / "用户: …" "助手: …"
//   - FLAT_FACT : 实验格式,只给事实句不带助手轮,用于隔离"轮次结构"这一个变量
//
// 端到端评测见 papers/memory-personality-paper/。

package com.muse.inference

import com.muse.memory.repo.PersonaProfile
import com.muse.protocol.MemoryItem
import com.muse.protocol.PersonaType

/**
 * 记忆注入格式
 *
 * @property DIALOGUE 生产默认(Sprint 51 起)
 * @property KEY_VALUE Sprint 51 之前的机器格式
 * @property FLAT_FACT 扁平事实列表
 */
enum class MemoryInjectionFormat {
    DIALOGUE,
    KEY_VALUE,
    FLAT_FACT,
}

/**
 * Prompt 组装 —— 记忆注入的唯一事实来源
 *
 * 生产调用方:[com.muse.inference.FastPathBackend]
 * 评测调用方:`MemoryUtilityInstrumentedTest`(core:inference androidTest)
 */
internal object MemoryPromptAssembly {

    /**
     * 组装 prompt(5 段:法规硬规则 / 角色 / 记忆上下文 / 用户输入)
     *
     * @param personaType 当前人格(写进"角色"段)
     * @param userInput 用户输入(写进"用户输入"段)
     * @param memoryContext 记忆条目(按调用方给定的顺序注入)
     * @param format 记忆块格式,生产走默认 [MemoryInjectionFormat.DIALOGUE]
     */
    fun build(
        personaType: PersonaType,
        userInput: String,
        memoryContext: List<MemoryItem>,
        format: MemoryInjectionFormat = MemoryInjectionFormat.DIALOGUE,
        personaProfile: PersonaProfile? = null,
        systemContext: List<MemoryItem> = emptyList(),
    ): String = buildString {
        // 1. 法规合规硬规则(不可变)
        appendLine("# 灵犀 Muse · 你的 AI 第二大脑")
        appendLine()

        appendLine("## 法规合规硬规则(不可变)")
        appendLine("1. 所有回复代表 Muse,不是真人。")
        appendLine("2. 不提供医疗诊断、法律意见、心理咨询专业结论。")
        appendLine("3. 不涉及未成年人色情、暴力、毒品。")
        appendLine("4. 自杀/自残关键词 → 推 010-82951332 心理热线。")
        // 规则 5("由 AI 生成"标识)由 ChatScreen 消息气泡的 UI 徽标负责 ——
        // Sprint 51 实测:写进 prompt 会让模型把水印复述进正文,与徽标重复
        appendLine()

        // 2. 角色
        appendLine("## 角色")
        appendLine("Persona: ${personaType.name}")
        if (personaProfile != null && personaProfile.hasContent()) {
            appendLine("## 人格画像")
            if (personaProfile.style.isNotBlank()) appendLine("- 风格: ${personaProfile.style}")
            if (personaProfile.preferences.isNotBlank()) appendLine("- 偏好: ${personaProfile.preferences}")
            if (personaProfile.boundaries.isNotBlank()) appendLine("- 边界: ${personaProfile.boundaries}")
        }
        appendLine()

        // 2.5 系统记忆(记忆 4.1:system: 命名空间,全局/跨人格事实)
        if (systemContext.isNotEmpty()) {
            appendLine("## 系统记忆")
            systemContext.forEach { item -> appendLine("- ${item.value}") }
            appendLine()
        }

        // 3. 记忆上下文
        if (memoryContext.isNotEmpty()) {
            when (format) {
                MemoryInjectionFormat.DIALOGUE -> {
                    appendLine("## 此前对话摘要")
                    memoryContext.forEach { item ->
                        val idx = item.value.indexOf(" → ")
                        if (idx > 0) {
                            appendLine("用户: ${item.value.substring(0, idx)}")
                            appendLine("助手: ${item.value.substring(idx + 3)}")
                        } else {
                            appendLine("- ${item.value}")
                        }
                    }
                }

                MemoryInjectionFormat.KEY_VALUE -> {
                    appendLine("## 记忆上下文")
                    memoryContext.forEach { item ->
                        appendLine("- [${item.salience}] ${item.key} = ${item.value}")
                    }
                }

                MemoryInjectionFormat.FLAT_FACT -> {
                    appendLine("## 记忆")
                    memoryContext.forEach { item ->
                        val idx = item.value.indexOf(" → ")
                        if (idx > 0) {
                            appendLine("- ${item.value.substring(0, idx)}")
                        } else {
                            appendLine("- ${item.value}")
                        }
                    }
                }
            }
            appendLine()
        }

        // 4. 用户输入
        appendLine("## 用户输入")
        appendLine(userInput)
    }
}
