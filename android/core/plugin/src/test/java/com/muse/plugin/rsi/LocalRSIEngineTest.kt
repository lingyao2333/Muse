// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// LocalRSIEngine 单元测试(架构对齐版本)
//
// Sprint 27.8 修正:LocalRSIEngine 只负责:
//   1) 收集 feedback
//   2) 调 Plugin RSIv1Capability.Iterate()  ← 编排在 GrandSource
//   3) 激活产物
//
// Promoter / Trainer / Signer 的实装和测试都迁移到了 GrandSource pkg/localrsi/。
// 这里只验证 Muse 端"薄包装"行为正确。

package com.muse.plugin.rsi

import com.muse.plugin.Artifact
import com.muse.plugin.Capability
import com.muse.plugin.HostAPI
import com.muse.plugin.LogLevel
import com.muse.plugin.MusePlugin
import com.muse.plugin.NetPolicy
import com.muse.plugin.NetRequest
import com.muse.plugin.NetResponse
import com.muse.plugin.PersonaInfo
import com.muse.plugin.Platform
import com.muse.plugin.PluginManifest
import com.muse.plugin.RSIResult
import com.muse.plugin.RSIv1Capability
import com.muse.plugin.capability
import com.muse.plugin.loader.ArtifactManager
import com.muse.plugin.loader.PluginLoader
import com.muse.plugin.verify.PinnedPublicKeyStore
import com.muse.plugin.verify.VerifyOptions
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

class LocalRSIEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var engine: LocalRSIEngine
    private lateinit var mockLoader: MockLoader
    private lateinit var mockKeyStore: MockKeyStore
    private lateinit var mockRsi: MockRSIv1Capability
    private lateinit var testCollector: FeedbackCollector

    private class MockKeyStore : PinnedPublicKeyStore {
        var pair: java.security.KeyPair? = null
        override fun getSdkTeamPublicKeyHex(): String? = null
        override fun setSdkTeamPublicKeyHex(hex: String) {}
        override fun getOrCreateLocalKeyPair(): java.security.KeyPair {
            if (pair == null) {
                pair = com.muse.plugin.verify.Ed25519Signer.generateKeyPair()
            }
            return pair!!
        }
        override fun getLocalPublicKeyHex(): String? =
            pair?.let { com.muse.plugin.verify.Ed25519Signer.publicKeyToHex(it.public) }
    }

    private class MockLoader(
        private val artifactManager: ArtifactManager
    ) : PluginLoader {
        override fun verify(manifest: PluginManifest, artifactPath: String, opts: VerifyOptions) {
            // 简化:Mock 跳过实际签名验证(Plugin 端已签过)
            // 生产实装会调用 VerifyUtil.verifyArtifact
        }
        override fun swap(manifest: PluginManifest, artifactPath: String): String =
            artifactManager.swap(manifest, artifactPath)
        override suspend fun sandboxTest(manifest: PluginManifest, finalPath: String) = true
        override suspend fun activate(manifest: PluginManifest, finalPath: String): MusePlugin =
            object : MusePlugin {
                override fun manifest() = manifest
                override fun init(host: HostAPI) = true
                override fun shutdown() {}
                override fun <T : Capability> capability(cls: Class<T>) = null
            }
        override fun deactivate(plugin: MusePlugin) {}
        override fun uninstall(manifest: PluginManifest) = artifactManager.uninstall(manifest)
    }

    /**
     * MockRSIv1Capability — 模拟 Plugin 端的 RSI 编排
     *
     * 这是架构对齐的关键:LocalRSIEngine 测试中,
     * MockRSIv1Capability 承担原本由 Muse 做的 Promoter+Trainer 决策。
     */
    private class MockRSIv1Capability : RSIv1Capability {
        override val name = "rsil1_iterate"
        override val version = "1.0"
        var lastBatch: com.muse.plugin.FeedbackBatch? = null
        var iterateResult: RSIResult = RSIResult(
            iterationId = "iter-test",
            shouldPromote = true,
            artifacts = emptyList(),
            metricsBefore = emptyMap(),
            metricsAfter = emptyMap(),
            durationMs = 100
        )

        override suspend fun iterate(batch: com.muse.plugin.FeedbackBatch): RSIResult {
            lastBatch = batch
            return iterateResult
        }
    }

    @Before
    fun setup() {
        mockLoader = MockLoader(ArtifactManager(tempFolder.root, maxRollbackVersions = 3))
        mockKeyStore = MockKeyStore()
        mockRsi = MockRSIv1Capability()
        val cacheDir = tempFolder.newFolder("rsi_feedback").apply { mkdirs() }
        testCollector = FeedbackCollector(
            context = null,
            cacheDirOverride = cacheDir
        )
        engine = LocalRSIEngine(
            context = null,
            loader = mockLoader,
            pinnedKeyStore = mockKeyStore,
            rsiCapability = mockRsi,
            config = RSIConfig.DEFAULT.copy(feedbackThreshold = 10),
            feedbackCollector = testCollector,
            artifactsDirOverride = tempFolder.newFolder("rsi_artifacts").apply { mkdirs() }
        )
    }

    @Test
    fun `disabled RSI returns Skipped`() = runBlocking {
        val disabledEngine = LocalRSIEngine(
            context = null,
            loader = mockLoader,
            pinnedKeyStore = mockKeyStore,
            rsiCapability = mockRsi,
            config = RSIConfig.DEFAULT.copy(enabled = false)
        )
        val result = disabledEngine.iterateOnce()
        assertTrue("expected Skipped, got $result", result is RSIEngineResult.Skipped)
        // disabled 不应该触发 Iterate 调用
        assertNull(mockRsi.lastBatch)
    }

    @Test
    fun `insufficient feedback still calls Iterate (Plugin decides promotion)`() = runBlocking {
        repeat(5) {
            testCollector.record(
                FeedbackType.ACCEPT,
                FeedbackTarget.PERSONA_RESPONSE,
                "persona-$it",
                0.9
            )
        }
        // 即使 feedback < threshold,引擎仍调 Iterate(Plugin 端做最终决策)
        // 这是架构对齐的好处:Plugin 决定,不 Muse 决定
        mockRsi.iterateResult = RSIResult(
            iterationId = "iter-few",
            shouldPromote = false,
            artifacts = emptyList(),
            metricsBefore = emptyMap(),
            metricsAfter = mapOf("overall" to 0.0),
            durationMs = 10
        )

        val result = engine.iterateOnce()
        assertNotNull("Plugin Iterate should have been called even with few feedback", mockRsi.lastBatch)
        assertEquals(5, mockRsi.lastBatch!!.entries.size)
        // Plugin 返回 shouldPromote=false → Muse 返回 Skipped
        assertTrue("expected Skipped, got $result", result is RSIEngineResult.Skipped)
    }

    @Test
    fun `iterateOnce calls Plugin Iterate with feedback batch`() = runBlocking {
        repeat(20) {
            testCollector.record(
                FeedbackType.ACCEPT,
                FeedbackTarget.PERSONA_RESPONSE,
                "persona-$it",
                0.9
            )
        }
        engine.iterateOnce()

        // 关键断言:Plugin Iterate 被调用了
        assertNotNull("Plugin Iterate should have been called", mockRsi.lastBatch)
        assertEquals(20, mockRsi.lastBatch!!.entries.size)
    }

    @Test
    fun `iterateOnce returns Skipped when Plugin Iterate returns shouldPromote=false with no artifacts`() = runBlocking {
        repeat(20) {
            testCollector.record(
                FeedbackType.ACCEPT,
                FeedbackTarget.PERSONA_RESPONSE,
                "persona-$it",
                0.9
            )
        }
        mockRsi.iterateResult = RSIResult(
            iterationId = "iter-test",
            shouldPromote = false,
            artifacts = emptyList(),
            metricsBefore = emptyMap(),
            metricsAfter = mapOf("overall" to 0.65),
            durationMs = 100
        )

        val result = engine.iterateOnce()
        assertTrue("expected Skipped, got $result", result is RSIEngineResult.Skipped)
    }

    @Test
    fun `iterateOnce returns Rejected when Plugin returns shouldPromote=false with artifacts`() = runBlocking {
        repeat(20) {
            testCollector.record(
                FeedbackType.ACCEPT,
                FeedbackTarget.PERSONA_RESPONSE,
                "persona-$it",
                0.9
            )
        }
        mockRsi.iterateResult = RSIResult(
            iterationId = "iter-test",
            shouldPromote = false,
            artifacts = listOf(
                Artifact(
                    filename = "model.tflite",
                    sha256 = "0".repeat(64),
                    ed25519Sig = "0".repeat(128),
                    ed25519PubKey = "0".repeat(64),
                    sizeBytes = 100L,
                    platform = Platform.ANDROID_ARM64.string
                )
            ),
            metricsBefore = emptyMap(),
            metricsAfter = mapOf("overall" to 0.65),
            durationMs = 100
        )

        val result = engine.iterateOnce()
        assertTrue("expected Rejected, got $result", result is RSIEngineResult.Rejected)
    }

    @Test
    fun `iterateOnce applies LoRA adapter when Plugin returns shouldPromote=true`() = runBlocking {
        repeat(20) {
            testCollector.record(
                FeedbackType.ACCEPT,
                FeedbackTarget.PERSONA_RESPONSE,
                "persona-$it",
                0.9
            )
        }
        // Plugin 返回 promoted(Sprint 27.8 修订:产物是 LoRA adapter)
        mockRsi.iterateResult = RSIResult(
            iterationId = "iter-promoted",
            shouldPromote = true,
            artifacts = listOf(
                Artifact(
                    filename = "lora_adapter_v2.bin",  // ← LoRA,不是完整模型
                    sha256 = "0".repeat(64),
                    ed25519Sig = "0".repeat(128),
                    ed25519PubKey = "0".repeat(64),
                    sizeBytes = 100L,
                    platform = Platform.ANDROID_ARM64.string
                )
            ),
            metricsBefore = mapOf("overall" to 0.70),
            metricsAfter = mapOf("overall" to 0.85),
            durationMs = 5000
        )

        val result = engine.iterateOnce()
        assertTrue("expected Promoted, got $result", result is RSIEngineResult.Promoted)
        val promoted = result as RSIEngineResult.Promoted
        assertEquals("iter-promoted", promoted.iterationId)
        // Sprint 27.8 修订:产物是 LoRA adapter 路径,不是版本号
        assertTrue("LoRA path should be populated: ${promoted.loraAdapter}",
            promoted.loraAdapter.contains("lora_adapter"))
    }

    @Test
    fun `default RSIConfig has cloudEnabled=false (privacy-first)`() {
        val cfg = RSIConfig.DEFAULT
        assertFalse("cloudEnabled should default to false (privacy-first)", cfg.cloudEnabled)
        assertNull("cloudSyncOptInAt should default to null", cfg.cloudSyncOptInAt)
        assertEquals("cloudEndpoint should default to empty", "", cfg.cloudEndpoint)
        assertTrue("cloudRequiresReauth should default to true", cfg.cloudRequiresReauth)
    }

    @Test
    fun `feedbackCount tracks accumulation`() = runBlocking {
        repeat(15) {
            testCollector.record(
                FeedbackType.ACCEPT,
                FeedbackTarget.PERSONA_RESPONSE,
                "p-$it",
                0.9
            )
        }
        assertEquals(15, engine.feedbackCount())
    }
}
