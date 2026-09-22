// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PluginManagerSinkTest — Sprint 40 PluginDelegateSink 接线测试
//
// 验证 activate/deactivate 触发 sink,dispatcher 路由到 plugin Capability_Invoke,
// sink 切换与 deactivate 清空等 6 个场景。

package com.muse.plugin

import com.muse.plugin.loader.PluginLoader
import com.muse.plugin.loader.jna.JnaSdkBridge
import com.muse.plugin.loader.jna.JnaMusePluginAdapter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PluginManagerSinkTest {

    private class RecordingSink : PluginDelegateSink {
        val activated = mutableListOf<String>()
        val deactivated = mutableListOf<String>()
        var lastDispatcher: ((String, String) -> String?)? = null

        override fun onActivated(
            plugin: MusePlugin,
            dispatcher: (capName: String, inputJson: String) -> String?
        ) {
            activated.add(plugin.manifest().name)
            lastDispatcher = dispatcher
        }

        override fun onDeactivated(plugin: MusePlugin) {
            deactivated.add(plugin.manifest().name)
            lastDispatcher = null
        }
    }

    private class MockBridge(
        private val responses: Map<String, String> = emptyMap(),
    ) : JnaSdkBridge {
        val calls = mutableListOf<Pair<String, String>>()
        override fun initialize(hostApi: HostAPI?): Boolean = true
        override fun shutdown() {}
        override fun inferSync(req: InferenceRequest): InferenceResponse = throw AssertionError("not used")
        override fun inferStream(req: InferenceRequest, onChunk: (StreamChunk) -> Unit): String = ""
        override fun cancelInference(id: String) = true
        override fun storeMemory(entry: MemoryEntry) = true
        override fun retrieveMemory(query: Query) = emptyList<MemoryEntry>()
        override fun evolveMemory(threshold: Int) = true
        override fun decide(req: DecisionRequest): DecisionResponse = throw AssertionError("not used")
        override fun computeKappa(batch: FeedbackBatch): KappaResult = throw AssertionError("not used")
        override fun rsiIterate(batch: FeedbackBatch): RSIResult = throw AssertionError("not used")
        override fun scheduleAsync(taskDescriptor: String): Long = 0L
        override fun pollScheduled(scheduleId: Long): String? = null
        override fun cancelScheduled(scheduleId: Long): Int = 0
        override fun callCapability(capName: String, inputJson: String): String? {
            calls.add(capName to inputJson)
            return responses[capName] ?: "{\"cap\":\"$capName\"}"
        }
    }

    private class FakePluginLoader(
        private val bridge: JnaSdkBridge,
    ) : PluginLoader {
        override fun verify(manifest: PluginManifest, artifactPath: String, opts: com.muse.plugin.verify.VerifyOptions) {}
        override fun swap(manifest: PluginManifest, artifactPath: String): String = artifactPath
        override suspend fun sandboxTest(manifest: PluginManifest, finalPath: String): Boolean = true
        override suspend fun activate(manifest: PluginManifest, finalPath: String): MusePlugin {
            val adapter = JnaMusePluginAdapter(manifest, bridge, hostApi = null)
            adapter.init(NoOpHostAPI)
            return adapter
        }

        override fun deactivate(plugin: MusePlugin) = plugin.shutdown()
        override fun uninstall(manifest: PluginManifest): Boolean = true
    }

    private object NoOpHostAPI : HostAPI {
        override fun log(level: LogLevel, msg: String, vararg kv: Pair<String, String>) {}
        override fun secureStore(key: String, value: ByteArray): Boolean = true
        override fun secureLoad(key: String): ByteArray? = null
        override fun secureDelete(key: String): Boolean = true
        override fun net(policy: NetPolicy, req: NetRequest): NetResponse =
            NetResponse(200, emptyMap(), ByteArray(0))
        override fun schedule(task: () -> Unit): Boolean { task(); return true }
        override fun scheduleDelayed(taskDescriptor: String): Long = 0L
        override fun scheduleDelayedWithCallback(
            taskDescriptor: String, delayMs: Long,
            callback: com.muse.plugin.loader.jna.HostScheduleCallback?, userData: com.sun.jna.Pointer?
        ): Long = 0L
        override fun cancelScheduled(scheduleId: Long): Int = 0
        override fun pollScheduled(scheduleId: Long): String? = null
        override fun metrics(name: String, value: Double, vararg kv: Pair<String, String>) {}
        override fun now(): Long = System.nanoTime()
        override fun uuid(): String = "00000000-0000-0000-0000-000000000000"
        override fun personaInfo(): PersonaInfo = PersonaInfo("p", "P", false, "u")
    }


    private fun manifest(name: String, caps: List<String>): PluginManifest =
        PluginManifest(
            name = name,
            version = "1.0.0",
            minHostVersion = "0.1.0",
            gitCommit = "test-commit",
            buildTime = "2026-09-22T00:00:00Z",
            artifact = Artifact(
                filename = "test.so",
                sha256 = "0".repeat(64),
                ed25519Sig = "0".repeat(128),
                ed25519PubKey = "0".repeat(64),
                sizeBytes = 1024,
                platform = "android-arm64",
            ),
            capabilities = caps,
        )

    private fun tempSoFile(): File {
        val f = File.createTempFile("test-plugin-", ".so")
        f.writeText("fake .so content for test")
        return f
    }

    @Test
    fun `activate invokes onActivated and dispatcher routes to plugin Capability_Invoke`() = runBlocking {
        val bridge = MockBridge(responses = mapOf("infer" to "{\"content\":\"hello-plugin\"}"))
        val m = manifest("test-plugin", listOf("infer"))
        val manager = PluginManager(FakePluginLoader(bridge))
        val sink = RecordingSink()
        manager.delegateSink = sink

        val so = tempSoFile()
        try {
            manager.activate(m, so.absolutePath, source = PluginSource.BUILTIN)
            assertEquals(listOf("test-plugin"), sink.activated)
            assertTrue(sink.deactivated.isEmpty())
            assertNotNull(sink.lastDispatcher)

            val output = sink.lastDispatcher!!.invoke("infer", "{\"prompt\":\"hi\"}")
            assertEquals("{\"content\":\"hello-plugin\"}", output)
            assertEquals(1, bridge.calls.size)
            assertEquals("infer" to "{\"prompt\":\"hi\"}", bridge.calls[0])
        } finally {
            manager.deactivate()
            assertTrue(so.delete())
        }
    }

    @Test
    fun `deactivate invokes onDeactivated and clears dispatcher`() = runBlocking {
        val bridge = MockBridge()
        val manager = PluginManager(FakePluginLoader(bridge))
        val sink = RecordingSink()
        manager.delegateSink = sink

        val so = tempSoFile()
        try {
            manager.activate(manifest("test-plugin", listOf("infer")), so.absolutePath)
            assertEquals(listOf("test-plugin"), sink.activated)
            assertNotNull(sink.lastDispatcher)
        } finally {
            manager.deactivate()
        }

        assertEquals(listOf("test-plugin"), sink.deactivated)
        assertNull(sink.lastDispatcher)
        assertTrue(so.delete())
    }

    @Test
    fun `activate without sink does not crash (no-op fallback)`() = runBlocking {
        val bridge = MockBridge()
        val manager = PluginManager(FakePluginLoader(bridge))

        val so = tempSoFile()
        try {
            manager.activate(manifest("test-plugin", listOf("infer")), so.absolutePath)
            assertEquals("test-plugin", manager.current()?.manifest()?.name)
        } finally {
            manager.deactivate()
            assertTrue(so.delete())
        }
    }

    @Test
    fun `dispatcher returns null for unsupported cap`() = runBlocking {
        val bridge = MockBridge()
        val m = manifest("test-plugin", listOf("infer"))
        val manager = PluginManager(FakePluginLoader(bridge))
        val sink = RecordingSink()
        manager.delegateSink = sink

        val so = tempSoFile()
        try {
            manager.activate(m, so.absolutePath)
            val output = sink.lastDispatcher!!.invoke("decide", "{}")
            assertNull(output)
            assertEquals(0, bridge.calls.size)
        } finally {
            manager.deactivate()
            assertTrue(so.delete())
        }
    }

    @Test
    fun `setDelegateSink can be replaced at runtime`() = runBlocking {
        val bridge = MockBridge()
        val manager = PluginManager(FakePluginLoader(bridge))
        val sinkA = RecordingSink()
        val sinkB = RecordingSink()
        manager.delegateSink = sinkA

        val so = tempSoFile()
        try {
            manager.activate(manifest("test-plugin", listOf("infer")), so.absolutePath)
            assertEquals(listOf("test-plugin"), sinkA.activated)
            assertEquals(0, sinkB.activated.size)

            manager.delegateSink = sinkB
            assertSame(sinkB, manager.delegateSink)
            manager.activate(manifest("test-plugin", listOf("infer")), so.absolutePath)
            assertEquals(listOf("test-plugin"), sinkB.activated)
        } finally {
            manager.deactivate()
            assertTrue(so.delete())
        }
    }
}
