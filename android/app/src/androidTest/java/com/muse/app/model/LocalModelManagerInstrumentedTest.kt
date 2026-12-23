// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// LocalModelManagerInstrumentedTest — Sprint 42 重命名 + 简化
//
// 跑法(在 Muse/android 下):
//   ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.muse.app.model.LocalModelManagerInstrumentedTest
//
// 验证 4 件核心事(纯 LocalModelManager,无 BYO):
//   1. listModels() 扫 filesDir/models/ 的 .gguf,过滤其他后缀,按 size desc
//   2. resolveModelPath() 走"选中 > 默认名 > 最大的 gguf"优先级
//   3. resolveModelPath() 过滤 < 100MB 的小文件
//   4. 删除模型 → setSelectedModel 引用被清掉
//
// Sprint 42 撤销:BYO-specific 测试(ApiKeyStore / PrivacySettingsStore / setByoConfig)
// 已删除。BYO 入口整个退出 Muse UI,MuseRemoteProvider 改调 MuseCloud 透明。
//
// 为什么需要真机:
//   - DataStore / SharedPreferences / ContentResolver 都要 Context

package com.muse.app.model

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.muse.local.LocalModelManager
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import javax.inject.Inject

@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class LocalModelManagerInstrumentedTest {

    @get:Rule
    var hiltRule = HiltAndroidRule(this)

    @Inject lateinit var localModelManager: LocalModelManager

    @Inject
    @dagger.hilt.android.qualifiers.ApplicationContext
    lateinit var context: Context

    @Before
    fun setUp() {
        hiltRule.inject()
        localModelManager.modelsDir.listFiles()?.forEach { it.delete() }
    }

    @After
    fun tearDown() {
        localModelManager.modelsDir.listFiles()?.forEach { it.delete() }
    }

    /** 用 ext4 sparse file,heap 不实际占用 200MB(避免 instrumentation OOM) */
    private fun sparseFile(name: String, sizeBytes: Long) {
        val f = File(localModelManager.modelsDir, name)
        f.createNewFile()
        RandomAccessFile(f, "rw").use { it.setLength(sizeBytes) }
    }

    /** 测试 1:listModels 扫 .gguf + 过滤非后缀 + size desc */
    @Test
    fun listModels_lists_gguf_only_and_sorted_desc() {
        sparseFile("a.gguf", 120_000_000)
        sparseFile("b.gguf", 200_000_000)
        sparseFile("c.gguf", 150_000_000)
        sparseFile("notes.txt", 10)

        val list = localModelManager.listModels()
        assertEquals("only .gguf should be listed", 3, list.size)
        assertEquals(
            "sorted by size desc: b(200M) > c(150M) > a(120M)",
            listOf("b.gguf", "c.gguf", "a.gguf"),
            list.map { it.name },
        )
    }

    /** 测试 2:resolveModelPath 4 优先级 */
    @Test
    fun resolveModelPath_priority_selected_then_default_then_largest() = runBlocking {
        sparseFile("qwen35-0.8b-q4_k_m.gguf", 120_000_000)
        sparseFile("tiny.gguf", 110_000_000)
        sparseFile("huge.gguf", 300_000_000)

        assertEquals(
            "no selection → default name",
            File(localModelManager.modelsDir, "qwen35-0.8b-q4_k_m.gguf").absolutePath,
            localModelManager.resolveModelPath(),
        )

        localModelManager.setSelectedModel("huge.gguf")
        assertEquals(
            "selection beats default",
            File(localModelManager.modelsDir, "huge.gguf").absolutePath,
            localModelManager.resolveModelPath(),
        )

        localModelManager.setSelectedModel("nonexistent.gguf")
        assertEquals(
            "selected missing → fallback to default",
            File(localModelManager.modelsDir, "qwen35-0.8b-q4_k_m.gguf").absolutePath,
            localModelManager.resolveModelPath(),
        )

        File(localModelManager.modelsDir, "qwen35-0.8b-q4_k_m.gguf").delete()
        File(localModelManager.modelsDir, "huge.gguf").delete()
        localModelManager.setSelectedModel("nonexistent.gguf")
        assertEquals(
            "no default → largest wins",
            File(localModelManager.modelsDir, "tiny.gguf").absolutePath,
            localModelManager.resolveModelPath(),
        )
    }

    /** 测试 3:resolveModelPath 过滤 < 100MB */
    @Test
    fun resolveModelPath_filters_tiny_files() = runBlocking {
        sparseFile("tiny.gguf", 50_000_000)
        assertNull("no model >= 100MB → null", localModelManager.resolveModelPath())
    }

    /** 测试 4:deleteModel 联动清选中 */
    @Test
    fun deleteModel_clears_selection_if_was_selected() = runBlocking {
        val f = File(localModelManager.modelsDir, "doomed.gguf")
        sparseFile("doomed.gguf", 150_000_000)
        localModelManager.setSelectedModel("doomed.gguf")
        assertEquals(f.absolutePath, localModelManager.resolveModelPath())

        val del = localModelManager.deleteModel("doomed.gguf")
        assertTrue("delete must succeed", del.isSuccess)
        assertFalse("file must be gone", f.exists())
        val sel = localModelManager.selectedModelName.first()
        assertNull("selection cleared after deleting the selected model", sel)
    }

    /**
     * 测试 5:投影器与语音包文件不得出现在聊天模型列表里,
     * 也不得被 resolveModelPath 选中。
     *
     * 背景(2026-10 修):此前只排除了 ASR 包,聊天侧的 mmproj 投影器
     * (约 200MB,大于 100MB 阈值)会:
     *  - 出现在设置页"可选聊天模型"列表里,用户误选 → 聊天直接加载失败;
     *  - 在"取最大 gguf"兜底分支里被选中。
     * 随包内置视觉投影器后这两个隐患从"理论"变成"必然",故加此回归。
     */
    @Test
    fun projector_and_asr_files_are_not_chat_models() = runBlocking {
        sparseFile("qwen35-0.8b-q4_k_m.gguf", 532_000_000)
        sparseFile("qwen35-0.8b-mmproj.gguf", 205_000_000)
        sparseFile("qwen3-asr-06b-q8.gguf", 804_000_000)
        sparseFile("qwen3-asr-06b-mmproj.gguf", 209_000_000)

        val listed = localModelManager.listModels().map { it.name }
        assertEquals("only the real chat model is listed", listOf("qwen35-0.8b-q4_k_m.gguf"), listed)

        assertEquals(
            "projector / ASR must never be picked as the chat model",
            File(localModelManager.modelsDir, "qwen35-0.8b-q4_k_m.gguf").absolutePath,
            localModelManager.resolveModelPath(),
        )
    }

    /**
     * 测试 6:默认模型按归一化前缀识别,容忍量化后缀写法差异。
     *
     * 同一个 0.8B 实测出现过 q4_k_m / q4km / q3ks / 无后缀等文件名,
     * 以及 qwen3.5 的点号写法,都应该被认成默认模型,
     * 否则会掉到"取最大 gguf"的兜底分支上(那正是本次修复要消除的隐患)。
     */
    @Test
    fun default_model_matched_by_normalized_prefix() = runBlocking {
        sparseFile("qwen35-0.8b-q4km.gguf", 300_000_000)
        sparseFile("other-model.gguf", 500_000_000)

        assertEquals(
            "default 0.8B wins over a larger non-default model",
            File(localModelManager.modelsDir, "qwen35-0.8b-q4km.gguf").absolutePath,
            localModelManager.resolveModelPath(),
        )
    }
}