// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ModelSettingsInstrumentedTest — Sprint 41 模型设置页真机验证
//
// 跑法(在 Muse/android 下):
//   ./gradlew :app:connectedDebugAndroidTest --tests ModelSettingsInstrumentedTest
//
// 验证 4 件核心事:
//   1. ApiKeyStore.save("key") → load() 拿回原文;SharedPreferences 是密文 base64
//   2. PrivacySettingsStore.setByoConfig / config — DataStore 持久化往返
//   3. LocalModelManager.listModels() 扫 filesDir/models/ 的 .gguf;
//      resolveModelPath() 走"选中 > 默认名 > 最大的 gguf"优先级
//   4. 删除模型 → setSelectedModel 引用被清掉
//
// 为什么需要真机:
//   - ApiKeyStore 用 Android Keystore(JVM 单测跑不了 Bionic KeyChain)
//   - DataStore / SharedPreferences / ContentResolver 都要 Context

package com.muse.app.model

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.muse.local.LocalModelManager
import com.muse.remote.ApiKeyStore
import com.muse.remote.ByoConfig
import com.muse.remote.PrivacySettingsStore
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class ModelSettingsInstrumentedTest {

    @get:Rule
    var hiltRule = HiltAndroidRule(this)

    @Inject lateinit var apiKeyStore: ApiKeyStore
    @Inject lateinit var privacySettingsStore: PrivacySettingsStore
    @Inject lateinit var localModelManager: LocalModelManager

    @Inject
    @dagger.hilt.android.qualifiers.ApplicationContext
    lateinit var context: Context

    @Before
    fun setUp() {
        hiltRule.inject()
        apiKeyStore.clear()
        runBlocking { privacySettingsStore.setByoConfig("", "") }
        localModelManager.modelsDir.listFiles()?.forEach { it.delete() }
    }

    @After
    fun tearDown() {
        apiKeyStore.clear()
        runBlocking { privacySettingsStore.setByoConfig("", "") }
        localModelManager.modelsDir.listFiles()?.forEach { it.delete() }
    }

    /** 测试 1:ApiKeyStore AES-256-GCM 加密 round-trip + SharedPreferences 是密文 */
    @Test
    fun apiKeyStore_encrypts_and_decrypts_round_trip() = runBlocking {
        val plaintext = "sk-test-key-1234abcdef"
        assertFalse("pre-condition: no key", apiKeyStore.hasKey())

        apiKeyStore.save(plaintext)
        assertTrue("after save: has key", apiKeyStore.hasKey())

        val prefs = context.getSharedPreferences("byo_api_key", Context.MODE_PRIVATE)
        val ctRaw = prefs.getString("ct", null)
        val ivRaw = prefs.getString("iv", null)
        assertNotNull("ct must be present", ctRaw)
        assertNotNull("iv must be present", ivRaw)
        assertFalse("ct must not contain plaintext", ctRaw!!.contains("sk-test"))
        assertFalse("iv must not contain plaintext", ivRaw!!.contains("sk-test"))

        val loaded = apiKeyStore.load()
        assertEquals("decrypt must return original plaintext", plaintext, loaded)
    }

    /** 测试 2:空白 save() 等同 clear() */
    @Test
    fun apiKeyStore_blank_save_clears() {
        apiKeyStore.save("non-empty")
        assertTrue(apiKeyStore.hasKey())
        apiKeyStore.save("")
        assertFalse("blank save should clear", apiKeyStore.hasKey())
        assertNull(apiKeyStore.load())
    }

    /** 测试 3:PrivacySettingsStore setByoConfig 持久化往返 */
    @Test
    fun privacySettingsStore_persists_byo_config() = runBlocking {
        privacySettingsStore.setByoConfig(
            baseUrl = "https://api.openai.com",
            modelName = "gpt-4o-mini",
        )
        val cfg: ByoConfig = privacySettingsStore.config.first()
        assertEquals("https://api.openai.com", cfg.baseUrl)
        assertEquals("gpt-4o-mini", cfg.modelName)

        privacySettingsStore.setByoConfig(
            baseUrl = "  http://localhost:11434/v1  ",
            modelName = "  llama3.2  ",
        )
        val cfg2 = privacySettingsStore.config.first()
        assertEquals("http://localhost:11434/v1", cfg2.baseUrl)
        assertEquals("llama3.2", cfg2.modelName)
    }

    /** 测试 4:LocalModelManager.listModels() 扫 .gguf + 过滤其他后缀 */
    @Test
    fun localModelManager_lists_gguf_only_and_sorted_desc() {
        // 仪器测试 heap ~201MB,writeBytes 200M+ 数组会 OOM → 用 RandomAccessFile.setLength() sparse file
        // ext4 上 ftruncate 不真的 alloc,File.length() 仍返回 setLength 值
        fun sparseFile(name: String, sizeBytes: Long) {
            val f = File(localModelManager.modelsDir, name)
            f.createNewFile()
            RandomAccessFile(f, "rw").use { it.setLength(sizeBytes) }
        }
        sparseFile("a.gguf", 120_000_000)
        sparseFile("b.gguf", 200_000_000)
        sparseFile("c.gguf", 150_000_000)
        File(localModelManager.modelsDir, "notes.txt").writeBytes(ByteArray(10))

        val list = localModelManager.listModels()
        assertEquals("only .gguf should be listed", 3, list.size)
        assertEquals(
            "sorted by size desc: b(200M) > c(150M) > a(120M)",
            listOf("b.gguf", "c.gguf", "a.gguf"),
            list.map { it.name },
        )
    }

    /** 测试 5:resolveModelPath() 走「选中 > 默认名 > 最大」优先级 */
    @Test
    fun resolveModelPath_priority_selected_then_default_then_largest() = runBlocking {
        fun sparseFile(name: String, sizeBytes: Long) {
            val f = File(localModelManager.modelsDir, name)
            f.createNewFile()
            RandomAccessFile(f, "rw").use { it.setLength(sizeBytes) }
        }
        // sparse file 避免 200MB+ ByteArray OOM
        sparseFile("dflash2-qwen38-27b-Q4_K_M.gguf", 120_000_000)
        sparseFile("tiny.gguf", 110_000_000)
        sparseFile("huge.gguf", 300_000_000)

        assertEquals(
            "no selection → default name",
            File(localModelManager.modelsDir, "dflash2-qwen38-27b-Q4_K_M.gguf").absolutePath,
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
            File(localModelManager.modelsDir, "dflash2-qwen38-27b-Q4_K_M.gguf").absolutePath,
            localModelManager.resolveModelPath(),
        )

        File(localModelManager.modelsDir, "dflash2-qwen38-27b-Q4_K_M.gguf").delete()
        File(localModelManager.modelsDir, "huge.gguf").delete()
        localModelManager.setSelectedModel("nonexistent.gguf")
        assertEquals(
            "no default → largest wins",
            File(localModelManager.modelsDir, "tiny.gguf").absolutePath,
            localModelManager.resolveModelPath(),
        )
    }

    /** 测试 6:resolveModelPath() 过滤 < 100MB 的小文件 */
    @Test
    fun resolveModelPath_filters_tiny_files() = runBlocking {
        File(localModelManager.modelsDir, "tiny.gguf").writeBytes(ByteArray(50_000_000))
        assertNull("no model >= 100MB → null", localModelManager.resolveModelPath())
    }

    /** 测试 7:deleteModel 清除选中引用 */
    @Test
    fun deleteModel_clears_selection_if_was_selected() = runBlocking {
        val f = File(localModelManager.modelsDir, "doomed.gguf")
        f.writeBytes(ByteArray(150_000_000))
        localModelManager.setSelectedModel("doomed.gguf")
        assertEquals(f.absolutePath, localModelManager.resolveModelPath())

        val del = localModelManager.deleteModel("doomed.gguf")
        assertTrue("delete must succeed", del.isSuccess)
        assertFalse("file must be gone", f.exists())
        val sel = localModelManager.selectedModelName.first()
        assertNull("selection cleared after deleting the selected model", sel)
    }
}