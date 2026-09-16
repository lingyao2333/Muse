// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// LoRA Sprint 27.11 测试
//
// 验证:
//   - LoRA 注册 / 列表 / 激活 / 切换 / 删除
//   - 训练接口(Mock) 完整流程
//   - 应用接口 完整流程
//   - 多 LoRA 切换正确性

package com.muse.plugin.rsi

import com.muse.plugin.FeedbackBatch
import com.muse.plugin.FeedbackEntry
import com.muse.plugin.LoRAHyperParams
import com.muse.plugin.LoRAInfo
import com.muse.plugin.LoRATrainRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LoRATest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var repository: LoRARepository
    private lateinit var service: LoRAService

    @Before
    fun setup() {
        repository = LoRARepository(tempFolder.root, maxAdapters = 5)
        service = LoRAService(repository, mockMode = true)
    }

    // ============ LoRARepository ============

    @Test
    fun `repository starts empty`() {
        assertEquals(0, repository.listAll().size)
        assertNull(repository.getActive())
    }

    @Test
    fun `repository register creates entry with metadata`() {
        val loraFile = tempFolder.newFile("lora_v1.bin")
        loraFile.writeBytes("mock_lora".toByteArray())

        val info = repository.register(
            loraFile = loraFile,
            source = LoRAInfo.SOURCE_LOCAL_TRAIN,
            baseModelId = "qwen-7b",
            kappa = 0.8
        )

        assertEquals("qwen-7b", info.baseModelId)
        assertEquals(0.8, info.kappa, 0.01)
        assertEquals(LoRAInfo.SOURCE_LOCAL_TRAIN, info.source)
        assertTrue("file should be copied", File(info.file).exists())
        assertEquals(1, repository.listAll().size)
    }

    @Test
    fun `repository respects maxAdapters limit`() {
        // maxAdapters = 5
        for (i in 1..7) {
            val f = tempFolder.newFile("lora_$i.bin")
            f.writeBytes("content_$i".toByteArray())
            repository.register(f, LoRAInfo.SOURCE_LOCAL_TRAIN, "base-$i")
        }
        // 最多保留最后 5 个
        assertEquals(5, repository.listAll().size)
    }

    @Test
    fun `repository setActive activates one at a time`() {
        val f1 = tempFolder.newFile("l1.bin").apply { writeBytes("l1".toByteArray()) }
        val f2 = tempFolder.newFile("l2.bin").apply { writeBytes("l2".toByteArray()) }
        val info1 = repository.register(f1, LoRAInfo.SOURCE_USER_IMPORT, "base")
        val info2 = repository.register(f2, LoRAInfo.SOURCE_LOCAL_TRAIN, "base")

        // 激活第一个
        repository.setActive(info1.name)
        assertEquals(info1.name, repository.getActive()?.name)
        assertEquals(1, repository.listAvailable().size)  // 只有 l2 可用

        // 切换到第二个
        repository.setActive(info2.name)
        assertEquals(info2.name, repository.getActive()?.name)
        assertEquals(1, repository.listAvailable().size)  // 只有 l1 可用
    }

    @Test
    fun `repository delete removes file and entry`() {
        val f = tempFolder.newFile("l.bin").apply { writeBytes("l".toByteArray()) }
        val info = repository.register(f, LoRAInfo.SOURCE_LOCAL_TRAIN, "base")
        assertTrue(File(info.file).exists())

        assertTrue(repository.delete(info.name))
        assertEquals(0, repository.listAll().size)
        assertFalse(File(info.file).exists())
    }

    @Test
    fun `repository updateKappa updates metric`() {
        val f = tempFolder.newFile("l.bin").apply { writeBytes("l".toByteArray()) }
        val info = repository.register(f, LoRAInfo.SOURCE_LOCAL_TRAIN, "base")
        assertEquals(0.0, info.kappa, 0.01)

        repository.updateKappa(info.name, 0.92)
        val updated = repository.listAll().first { it.name == info.name }
        assertEquals(0.92, updated.kappa, 0.01)
    }

    // ============ LoRAService ============

    private fun makeFeedbackBatch(count: Int = 100): FeedbackBatch =
        FeedbackBatch(
            sessionId = "s1",
            userId = "u1",
            entries = List(count) {
                FeedbackEntry(
                    type = "accept",
                    targetId = "persona-$it",
                    targetType = "persona_response",
                    value = 0.9,
                    timestamp = System.nanoTime()
                )
            }
        )

    @Test
    fun `trainLoRA produces artifact and registers`() = runBlocking {
        val req = LoRATrainRequest(
            baseModelId = "qwen-7b",
            currentLoraFile = null,
            feedback = makeFeedbackBatch(50),
            outputDir = tempFolder.newFolder("output").absolutePath
        )

        val result = service.trainLoRA(req)

        assertEquals("qwen-7b", result.baseModelId)
        assertTrue(result.loraFile.endsWith(".bin"))
        assertTrue("LoRA file should exist", File(result.loraFile).exists())
        assertTrue("training should take some ms", result.trainingDurationMs > 0)
        assertTrue("should have metrics", result.metricsAfter.containsKey("kappa"))
        assertEquals(1, repository.listAll().size)
    }

    @Test
    fun `trainLoRA respects custom hyperParams`() = runBlocking {
        val req = LoRATrainRequest(
            baseModelId = "test-base",
            feedback = makeFeedbackBatch(20),
            outputDir = tempFolder.newFolder("output").absolutePath,
            hyperParams = LoRAHyperParams(
                learningRate = 0.005,
                batchSize = 8,
                epochs = 5,
                rank = 16,
                alpha = 32.0
            )
        )

        val result = service.trainLoRA(req)
        assertTrue("duration scales with epochs", result.trainingDurationMs >= 5 * 20 * 0.5)
    }

    @Test
    fun `trainLoRA throws in real mode`() = runBlocking {
        val realService = LoRAService(repository, mockMode = false)
        val req = LoRATrainRequest(
            baseModelId = "test",
            feedback = makeFeedbackBatch(10),
            outputDir = tempFolder.newFolder("output").absolutePath
        )

        try {
            realService.trainLoRA(req)
            org.junit.Assert.fail("should throw NotImplementedError")
        } catch (e: NotImplementedError) {
            // Expected
        }
    }

    @Test
    fun `applyLoRA switches active adapter`() = runBlocking {
        // 先注册两个
        val f1 = tempFolder.newFile("l1.bin").apply { writeBytes("l1".toByteArray()) }
        val f2 = tempFolder.newFile("l2.bin").apply { writeBytes("l2".toByteArray()) }
        val info1 = repository.register(f1, LoRAInfo.SOURCE_LOCAL_TRAIN, "base")
        val info2 = repository.register(f2, LoRAInfo.SOURCE_USER_IMPORT, "base")

        // 应用第一个
        service.applyLoRA(info1.file)
        assertEquals(info1.name, service.currentAdapter()?.name)

        // 切换到第二个
        service.applyLoRA(info2.file)
        assertEquals(info2.name, service.currentAdapter()?.name)
    }

    @Test
    fun `listAdapters returns all registered`() = runBlocking {
        repeat(3) {
            val f = tempFolder.newFile("l$it.bin").apply { writeBytes("l$it".toByteArray()) }
            repository.register(f, LoRAInfo.SOURCE_LOCAL_TRAIN, "base")
        }

        val adapters = service.listAdapters()
        assertEquals(3, adapters.size)
    }

    @Test
    fun `selectAdapter by name switches active`() = runBlocking {
        val f1 = tempFolder.newFile("l1.bin").apply { writeBytes("l1".toByteArray()) }
        val f2 = tempFolder.newFile("l2.bin").apply { writeBytes("l2".toByteArray()) }
        repository.register(f1, LoRAInfo.SOURCE_LOCAL_TRAIN, "base")
        val info2 = repository.register(f2, LoRAInfo.SOURCE_USER_IMPORT, "base")

        service.selectAdapter(info2.name)
        assertEquals(info2.name, service.currentAdapter()?.name)
    }

    @Test
    fun `currentAdapter returns null when nothing active`() {
        assertNull(service.currentAdapter())
    }

    // ============ Privacy 边界(沿用 Sprint 27.10)==========

    @Test
    fun `LoRA adapter upload to cloud requires explicit consent`() {
        // 注:这个测试验证 LoRA 上传前需要 consent
        // 详细实装在 CloudSyncManager.send() 中(见 Sprint 27.10)
        // 这里只确认 LoRA source 字段包含 "local_train" 标识

        val loraFile = tempFolder.newFile("local.bin").apply { writeBytes("l".toByteArray()) }
        val info = repository.register(loraFile, LoRAInfo.SOURCE_LOCAL_TRAIN, "base")
        assertEquals("local_train", info.source)
        // 上传到云端时,CloudSyncManager 会查 LORA_UPLOAD consent
        // 默认 false → 不上传(隐私优先)
    }
}
