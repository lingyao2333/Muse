// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemoryManagementUiInstrumentedTest — 记忆 4.1/4.2 管理 UI 真机/模拟器验证
//   列表展示 → 搜索过滤 → 删除 → 空态 → 人格画像保存落库

package com.muse.app.memory

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.muse.feature.settings.memory.MemoryManagementScreen
import com.muse.feature.settings.memory.MemoryManagementViewModel
import com.muse.memory.repo.MemoryRepository
import com.muse.memory.repo.PersonaProfileStore
import com.muse.persona.PersonaEngine
import com.muse.protocol.PersonaType
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import javax.inject.Inject

@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class MemoryManagementUiInstrumentedTest {

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createComposeRule()

    @Inject lateinit var memoryRepository: MemoryRepository
    @Inject lateinit var profileStore: PersonaProfileStore
    @Inject lateinit var personaEngine: PersonaEngine

    @Before
    fun setUp() {
        try {
            System.loadLibrary("sqlcipher")
        } catch (_: Throwable) {
        }
        hiltRule.inject()
        runBlocking {
            personaEngine.ensureInitialized()
            personaEngine.switchTo(PersonaType.MASTER, confirmed = true)
            memoryRepository.clearAll("persona-MASTER")
            memoryRepository.store(
                personaId = "persona-MASTER",
                key = "persona:MASTER:user.city",
                value = "测试记忆-上海虹桥",
                salience = 0.7f,
            )
        }
    }

    @Test
    fun memoryScreen_lists_searches_deletes_and_savesProfile() {
        val vm = MemoryManagementViewModel(memoryRepository, profileStore, personaEngine)
        composeRule.setContent { MemoryManagementScreen(viewModel = vm) }

        // 1) 列表展示
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("测试记忆-上海虹桥", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }

        // 2) 搜索无匹配 → 空态文案
        val searchField = composeRule.onNode(hasSetTextAction() and hasText("搜索记忆内容 / key"))
        searchField.performTextInput("不存在的关键词")
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("没有匹配的记忆").fetchSemanticsNodes().isNotEmpty()
        }
        searchField.performTextClearance()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("测试记忆-上海虹桥", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }

        // 3) 删除 → 列表清空
        composeRule.onAllNodesWithText("删除")[0].performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("当前人格还没有记忆").fetchSemanticsNodes().isNotEmpty()
        }

        // 4) 人格画像保存 → 落库
        composeRule.onNode(hasSetTextAction() and hasText("风格(如:简洁专业、耐心)"))
            .performTextInput("简洁")
        composeRule.onNodeWithText("保存人格画像").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("✓ 人格画像已保存", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        val saved = runBlocking { profileStore.load(PersonaType.MASTER) }
        assertEquals("简洁", saved.style)
    }
}
