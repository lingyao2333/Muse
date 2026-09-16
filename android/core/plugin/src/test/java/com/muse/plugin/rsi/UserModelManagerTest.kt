// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// UserModelManager 单元测试
// Sprint 27.9:验证导入 / 列出 / 激活 / 删除流程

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
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UserModelManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var manager: UserModelManager
    private lateinit var mockLoader: MockLoader
    private lateinit var mockKeyStore: MockKeyStore
    private lateinit var cacheDir: File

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
            com.muse.plugin.verify.VerifyUtil.verifyArtifact(manifest, artifactPath, opts)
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

    @Before
    fun setup() {
        cacheDir = tempFolder.newFolder("user_imports").apply { mkdirs() }
        mockLoader = MockLoader(ArtifactManager(tempFolder.root, 3))
        mockKeyStore = MockKeyStore()
        manager = UserModelManager(
            context = null,
            loader = mockLoader,
            pinnedKeyStore = mockKeyStore,
            userImportsDirOverride = cacheDir
        )
    }

    private fun createModelFile(name: String, content: String = "test"): File {
        val file = tempFolder.newFile("incoming-${System.nanoTime()}.tflite")
        file.writeText(content)
        return file
    }

    @Test
    fun `list returns empty initially`() = runBlocking {
        assertEquals(0, manager.list().size)
        assertNull(manager.getActive())
    }

    @Test
    fun `importFile adds model to list`() = runBlocking {
        val src = createModelFile("model.tflite")
        val model = manager.importFile(src, ImportSource.FILE_PICKER)

        assertNotNull(model)
        assertEquals(1, manager.list().size)
        assertEquals(model.id, manager.list()[0].id)
    }

    @Test
    fun `importFile with duplicate sha256 throws`() = runBlocking {
        val src1 = createModelFile("model1.tflite", "same content")
        val src2 = createModelFile("model2.tflite", "same content")
        manager.importFile(src1, ImportSource.FILE_PICKER)

        try {
            manager.importFile(src2, ImportSource.URL)
            fail("should have thrown")
        } catch (e: com.muse.plugin.PluginException) {
            assertEquals(
                com.muse.plugin.ErrorCode.PLUGIN_ARTIFACT_CORRUPTED,
                e.errorCode
            )
        }
    }

    @Test
    fun `activate model sets activated flag`() = runBlocking {
        val src = createModelFile("model.tflite")
        val model = manager.importFile(src, ImportSource.AIRDROP)

        val activated = manager.activate(model.id)
        assertTrue(activated.activated)
        assertEquals(model.id, manager.getActive()?.id)
    }

    @Test
    fun `activate multiple times switches active`() = runBlocking {
        val src1 = createModelFile("m1.tflite", "content1")
        val src2 = createModelFile("m2.tflite", "content2")
        val m1 = manager.importFile(src1, ImportSource.FILE_PICKER)
        val m2 = manager.importFile(src2, ImportSource.URL)

        manager.activate(m1.id)
        assertEquals(m1.id, manager.getActive()?.id)

        manager.activate(m2.id)
        assertEquals(m2.id, manager.getActive()?.id)

        // m1 should no longer be activated
        val m1After = manager.list().first { it.id == m1.id }
        assertFalse(m1After.activated)
    }

    @Test
    fun `deactivate clears active flag`() = runBlocking {
        val src = createModelFile("model.tflite")
        val model = manager.importFile(src, ImportSource.SHARE_SHEET)

        manager.activate(model.id)
        assertEquals(model.id, manager.getActive()?.id)

        manager.deactivate(model.id)
        assertNull(manager.getActive())
    }

    @Test
    fun `delete removes model and file`() = runBlocking {
        val src = createModelFile("model.tflite")
        val model = manager.importFile(src, ImportSource.FILE_PICKER)
        val importedFile = File(model.filePath)
        assertTrue(importedFile.exists())

        assertTrue(manager.delete(model.id))
        assertEquals(0, manager.list().size)
        assertFalse(importedFile.exists())
    }

    @Test
    fun `updateKappa updates model metrics`() = runBlocking {
        val src = createModelFile("model.tflite")
        val model = manager.importFile(src, ImportSource.FILE_PICKER)

        assertTrue(manager.updateKappa(model.id, 0.85))
        val updated = manager.list().first { it.id == model.id }
        assertEquals(0.85, updated.kappa, 0.01)
        assertEquals(1, updated.trainingCount)
    }

    @Test
    fun `importFile with various extensions infers platform`() = runBlocking {
        // 每个文件内容不同(避免 sha256 重复触发)
        val mlmodelc = File(tempFolder.root, "test.mlmodelc").apply { writeText("mlmodelc-data") }
        val tflite = File(tempFolder.root, "test.tflite").apply { writeText("tflite-data") }
        val onnx = File(tempFolder.root, "test.onnx").apply { writeText("onnx-data") }

        val ml = manager.importFile(mlmodelc, ImportSource.FILE_PICKER)
        val tf = manager.importFile(tflite, ImportSource.FILE_PICKER)
        val on = manager.importFile(onnx, ImportSource.FILE_PICKER)

        assertEquals(Platform.IOS_ARM64.string, ml.platform)
        assertEquals(Platform.ANDROID_ARM64.string, tf.platform)
        assertEquals(Platform.LINUX_AMD64.string, on.platform)
    }

    @Test
    fun `importFile persists index across restarts`() = runBlocking {
        val src = createModelFile("model.tflite")
        manager.importFile(src, ImportSource.FILE_PICKER)

        // 模拟重启:新建 manager 读同一个 dir
        val manager2 = UserModelManager(
            context = null,
            loader = null,
            pinnedKeyStore = null,
            userImportsDirOverride = cacheDir
        )
        assertEquals(1, manager2.list().size)
    }
}
