// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseLocalProviderVisionPromptTest — 视觉问句抽取的确定性回归
//
// 背景(2026-10-12 真机截图实锤):传空问句时视觉模型自由发挥,把状态栏时间
// 读成 "7:23"(截图实际 6:50)。根因有两条,这里锁住第二条:
//   1. 问句为空 → 已在 MuseLocalProvider.DEFAULT_VISION_PROMPT 修掉
//   2. 用户随图打的字**根本没进模型** —— ChatViewModel 注入的
//      "[用户附带了一张图片]"占位标记原样传下去,模型看不到真实问题
//
// 本测试只覆盖 prompt 字符串处理(纯函数,无需模型/设备,JVM 秒级),
// 模型实际行为由 MuseVisionPromptInstrumentedTest 在真机上目视核对。

package com.muse.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MuseLocalProviderVisionPromptTest {

    /** 复刻 FastPathBackend.buildPrompt 的实际形状(法规 + 角色 + 记忆 + 用户输入) */
    private fun buildPromptLikeProduction(userInput: String): String = buildString {
        appendLine("# 灵犀 Muse · 你的 AI 第二大脑")
        appendLine()
        appendLine("## 法规合规硬规则(不可变)")
        appendLine("1. 所有回复代表 Muse,不是真人。")
        appendLine()
        appendLine("## 角色")
        appendLine("Persona: MASTER")
        appendLine()
        appendLine("## 此前对话摘要")
        appendLine("用户: 我喜欢深色主题")
        appendLine("助手: 记住了")
        appendLine()
        appendLine("## 用户输入")
        appendLine(userInput)
    }

    @Test
    fun `切出用户输入段时剥掉法规角色记忆前缀`() {
        val prompt = buildPromptLikeProduction("这张图里是什么?")
        val userInput = prompt.userInputOnly()

        assertEquals("这张图里是什么?", userInput)
        // 前缀里的角色名和记忆绝不能混进视觉问句
        assertFalse("法规/角色前缀泄漏进用户输入", userInput.contains("法规合规"))
        assertFalse("记忆上下文泄漏进用户输入", userInput.contains("深色主题"))
    }

    @Test
    fun `剥掉带文字的图片占位标记后留下用户原话`() {
        val input = "这张图里是什么?\n[用户附带了一张图片]"
        val stripped = input.stripAttachmentMarkers()

        assertEquals("这张图里是什么?", stripped)
        assertFalse("占位标记残留", stripped.contains("[用户"))
    }

    @Test
    fun `剥掉纯图片占位标记后为空`() {
        val input = "[用户发送了一张图片]"
        assertEquals("", input.stripAttachmentMarkers())
    }

    @Test
    fun `语音占位标记带时长也能剥掉`() {
        val input = "帮我总结一下\n[用户附带了一段语音:5.0 秒]"
        val stripped = input.stripAttachmentMarkers()
        assertEquals("帮我总结一下", stripped)
    }

    @Test
    fun `默认视觉提示词非空且禁止编造具体数字`() {
        val p = DEFAULT_VISION_PROMPT
        assertTrue("默认提示词不得为空 —— 空串会让模型自由发挥", p.isNotBlank())
        assertTrue("必须明令看不清就说看不清", p.contains("看不清"))
        assertTrue("必须禁止猜测具体文字数字", p.contains("不要猜测"))
    }

    @Test
    fun `prompt 里没有用户输入标题时原样返回而不是变成空串`() {
        // 防御:标题缺失时 substringAfterLast 的 default 必须生效,
        // 否则会静默返回空串 → 又退回"空提示词幻觉"的老坑。
        val prompt = "没有标题的一段裸文本"
        assertEquals(prompt, prompt.userInputOnly())
    }
}