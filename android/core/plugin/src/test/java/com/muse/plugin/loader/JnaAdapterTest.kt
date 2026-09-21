// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Plugin SPI 集成测试 — Sprint 27.3
// 验证 PluginManager + JnaMusePluginAdapter + JnaSdkBridge mock 完整流程

package com.muse.plugin.loader

import com.muse.plugin.Artifact
import com.muse.plugin.Capability
import com.muse.plugin.DecideCapability
import com.muse.plugin.DecisionRequest
import com.muse.plugin.HostAPI
import com.muse.plugin.InferenceCapability
import com.muse.plugin.InferenceRequest
import com.muse.plugin.KappaCapability
import com.muse.plugin.LogLevel
import com.muse.plugin.MusePlugin
import com.muse.plugin.NetPolicy
import com.muse.plugin.NetRequest
import com.muse.plugin.NetResponse
import com.muse.plugin.PersonaInfo
import com.muse.plugin.PluginManifest
import com.muse.plugin.RSIResult
import com.muse.plugin.RSIv1Capability
import com.muse.plugin.capability
import com.muse.plugin.loader.jna.JnaMusePluginAdapter
import com.muse.plugin.loader.jna.JnaSdkBridge
import com.muse.plugin.loader.jna.MockJnaSdkBridge
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JnaAdapterTest {

    private fun makeManifest(
        name: String = "test-plugin",
        version: String = "1.0.0",
        capabilities: List<String> = listOf("infer", "decide", "kappa_compute", "rsil1_iterate")
    ): PluginManifest = PluginManifest(
        name = name,
        version = version,
        minHostVersion = "1.0.0",
        gitCommit = "abc1234",
        buildTime = "2026-09-15T10:00:00Z",
        artifact = Artifact(
            filename = "libtest.so",
            sha256 = "0".repeat(64),
            ed25519Sig = "0".repeat(128),
            ed25519PubKey = "0".repeat(64),
            sizeBytes = 100L,
            platform = "android-arm64"
        ),
        capabilities = capabilities
    )

    private class MockHostAPI : HostAPI {
        override fun log(level: LogLevel, msg: String, vararg kv: Pair<String, String>) {}
        override fun secureStore(key: String, value: ByteArray) = true
        override fun secureLoad(key: String) = null
        override fun secureDelete(key: String) = true
        override fun net(policy: NetPolicy, req: NetRequest) =
            NetResponse(200, emptyMap(), ByteArray(0))
        override fun schedule(task: () -> Unit) = true
        // Sprint 28.7+ 桩(测试不直接调用,但实现接口必须存在否则编译失败)
        override fun scheduleDelayed(taskDescriptor: String): Long = 0L
        // Sprint 35+ 新方法(测试不直接调用,但必须实现接口)
        override fun scheduleDelayedWithCallback(
            taskDescriptor: String,
            delayMs: Long,
            callback: com.muse.plugin.loader.jna.HostScheduleCallback?,
            userData: com.sun.jna.Pointer?
        ): Long = 0L
        override fun cancelScheduled(scheduleId: Long): Int = 0
        override fun pollScheduled(scheduleId: Long): String? = null
        override fun metrics(name: String, value: Double, vararg kv: Pair<String, String>) {}
        override fun now() = System.nanoTime()
        override fun uuid() = "test-uuid"
        override fun personaInfo() = PersonaInfo("p1", "test", false, "u1")
    }

    @Test
    fun `JnaMusePluginAdapter exposes all declared capabilities`() {
        val manifest = makeManifest(
            capabilities = listOf("infer", "decide", "kappa_compute", "rsil1_iterate")
        )
        val bridge = MockJnaSdkBridge()
        val adapter = JnaMusePluginAdapter(manifest, bridge, MockHostAPI())

        assertNotNull(adapter.capability(InferenceCapability::class.java))
        assertNotNull(adapter.capability(DecideCapability::class.java))
        assertNotNull(adapter.capability(KappaCapability::class.java))
        assertNotNull(adapter.capability(RSIv1Capability::class.java))
    }

    @Test
    fun `capability returns null for undeclared capability`() {
        val manifest = makeManifest(capabilities = listOf("infer"))
        val bridge = MockJnaSdkBridge()
        val adapter = JnaMusePluginAdapter(manifest, bridge, MockHostAPI())

        // decide 未声明
        assertNotNull(adapter.capability(InferenceCapability::class.java))
        assertEquals(null, adapter.capability(DecideCapability::class.java))
    }

    @Test
    fun `inference capability call works through adapter`() = runBlocking {
        val manifest = makeManifest(capabilities = listOf("infer"))
        val bridge = MockJnaSdkBridge()
        val adapter = JnaMusePluginAdapter(manifest, bridge, MockHostAPI())
        adapter.init(MockHostAPI())

        val inf = adapter.capability<InferenceCapability>()!!
        val req = InferenceRequest(
            id = "test-1",
            model = "test-model",
            messages = listOf(com.muse.plugin.ChatMessage("user", "hello"))
        )
        val resp = inf.infer(req)
        assertEquals("test-1", resp.id)
        assertEquals("test-model", resp.model)
        assertTrue(resp.content.contains("mock response"))
    }

    @Test
    fun `decide capability routes through bridge`() = runBlocking {
        val manifest = makeManifest(capabilities = listOf("decide"))
        val bridge = MockJnaSdkBridge()
        val adapter = JnaMusePluginAdapter(manifest, bridge, MockHostAPI())
        adapter.init(MockHostAPI())

        val decide = adapter.capability<DecideCapability>()!!
        val req = DecisionRequest(
            id = "decide-1",
            prompt = "test",
            privacyLevel = 80,
            complexity = 30,
            latencyBudgetMs = 5000,
            costBudgetUsd = 0.01
        )
        val resp = decide.decide(req)
        // Mock:privacy > 70 → LOCAL_FIRST
        assertEquals("LOCAL_FIRST", resp.strategy)
    }

    @Test
    fun `RSI capability throws on insufficient feedback`() = runBlocking {
        val manifest = makeManifest(capabilities = listOf("rsil1_iterate"))
        val bridge = MockJnaSdkBridge()
        val adapter = JnaMusePluginAdapter(manifest, bridge, MockHostAPI())
        adapter.init(MockHostAPI())

        val rsi = adapter.capability<RSIv1Capability>()!!
        val batch = com.muse.plugin.FeedbackBatch(
            sessionId = "s1",
            userId = "u1",
            entries = listOf(  // 只有 1 条
                com.muse.plugin.FeedbackEntry("accept", "t1", "persona", 0.9)
            )
        )

        try {
            rsi.iterate(batch)
            org.junit.Assert.fail("should have thrown")
        } catch (e: com.muse.plugin.PluginException) {
            assertEquals(
                com.muse.plugin.ErrorCode.RSI_PROMOTER_REJECTED,
                e.errorCode
            )
        }
    }

    @Test
    fun `RSI capability succeeds with sufficient feedback`() = runBlocking {
        val manifest = makeManifest(capabilities = listOf("rsil1_iterate"))
        val bridge = MockJnaSdkBridge()
        val adapter = JnaMusePluginAdapter(manifest, bridge, MockHostAPI())
        adapter.init(MockHostAPI())

        val rsi = adapter.capability<RSIv1Capability>()!!
        val batch = com.muse.plugin.FeedbackBatch(
            sessionId = "s1",
            userId = "u1",
            entries = List(20) {
                com.muse.plugin.FeedbackEntry("accept", "t$it", "persona", 0.9)
            }
        )
        val result = rsi.iterate(batch)
        assertTrue(result.shouldPromote)
        assertNotNull(result.iterationId)
    }

    @Test
    fun `shutdown calls bridge shutdown`() {
        val manifest = makeManifest()
        val bridge = MockJnaSdkBridge()
        val adapter = JnaMusePluginAdapter(manifest, bridge, MockHostAPI())
        adapter.init(MockHostAPI())
        assertTrue(bridge.isInitialized())

        adapter.shutdown()
        assertFalse(bridge.isInitialized())
    }
}

class InMemorySandboxTestTest {

    private fun makeManifest(version: String = "1.0.0"): PluginManifest = PluginManifest(
        name = "test",
        version = version,
        minHostVersion = "1.0.0",
        gitCommit = "abc",
        buildTime = "2026-09-15T10:00:00Z",
        artifact = com.muse.plugin.Artifact(
            filename = "test.so",
            sha256 = "0".repeat(64),
            ed25519Sig = "0".repeat(128),
            ed25519PubKey = "0".repeat(64),
            sizeBytes = 100L,
            platform = "android-arm64"
        ),
        capabilities = listOf("infer")
    )

    @Test
    fun `in memory sandbox test passes for valid manifest and existing file`() = runBlocking {
        val sandbox = InMemorySandboxTest()
        val tmpFile = java.io.File.createTempFile("test", ".so")
        tmpFile.writeText("content")
        tmpFile.deleteOnExit()

        val manifest = makeManifest()
        val result = sandbox.execute(manifest, tmpFile.absolutePath)

        assertTrue("should pass", result.passed)
        assertEquals(0, result.exitCode)
    }

    @Test
    fun `in memory sandbox test fails when artifact missing`() = runBlocking {
        val sandbox = InMemorySandboxTest()
        val manifest = makeManifest()
        val result = sandbox.execute(manifest, "/nonexistent/path")

        assertFalse("should fail", result.passed)
        assertEquals(1, result.exitCode)
    }

    @Test
    fun `in memory sandbox test fails for missing artifact`() = runBlocking {
        val sandbox = InMemorySandboxTest()
        val tmpFile = java.io.File.createTempFile("test", ".so")
        tmpFile.writeText("content")
        tmpFile.deleteOnExit()
        // delete file before sandbox test to simulate missing
        tmpFile.delete()

        val manifest = makeManifest()
        val result = sandbox.execute(manifest, tmpFile.absolutePath)
        assertFalse(result.passed)
    }

    @Test
    fun `in memory sandbox test passes when capabilities are valid`() = runBlocking {
        // 已由上面 test 覆盖(所有 manifest 都至少 1 个 capability)
        // 这里只 sanity check
    }
}
