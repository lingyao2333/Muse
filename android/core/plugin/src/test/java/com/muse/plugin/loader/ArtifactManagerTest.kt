// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ArtifactManager 单元测试
// Sprint 27.3:验证 atomic swap + 回滚机制

package com.muse.plugin.loader

import com.muse.plugin.Artifact
import com.muse.plugin.PluginManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArtifactManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var manager: ArtifactManager

    @Before
    fun setup() {
        manager = ArtifactManager(tempFolder.root, maxRollbackVersions = 2)
    }

    private fun makeManifest(version: String, sha256: String = "abc"): PluginManifest {
        return PluginManifest(
            name = "test-plugin",
            version = version,
            minHostVersion = "1.0.0",
            gitCommit = "abc1234",
            buildTime = "2026-09-15T10:00:00Z",
            artifact = Artifact(
                filename = "libtest.so",
                sha256 = sha256,
                ed25519Sig = "0".repeat(128),
                ed25519PubKey = "0".repeat(64),
                sizeBytes = 100L,
                platform = "android-arm64"
            ),
            capabilities = listOf("infer")
        )
    }

    private fun writeArtifact(content: String = "test content"): java.io.File {
        val file = tempFolder.newFile("incoming-${System.nanoTime()}.so")
        file.writeText(content)
        return file
    }

    @Test
    fun `swap moves artifact to active dir`() {
        val manifest = makeManifest("1.0.0", "x".repeat(64))
        val src = writeArtifact()
        val finalPath = manager.swap(manifest, src.absolutePath)

        val finalFile = java.io.File(finalPath)
        assertTrue("file should exist", finalFile.exists())
        assertEquals("test content", finalFile.readText())
        assertTrue(finalPath.contains("active"))
    }

    @Test
    fun `swap with same sha256 is idempotent`() {
        val content = "same content"
        val sha = com.muse.plugin.verify.VerifyUtil.sha256(content.toByteArray())
        val manifest = makeManifest("1.0.0", sha)
        val src1 = writeArtifact(content)
        val src2 = writeArtifact(content)  // 第二个相同内容

        val path1 = manager.swap(manifest, src1.absolutePath)
        val path2 = manager.swap(manifest, src2.absolutePath)

        assertEquals("same sha256 should yield same path", path1, path2)
    }

    @Test
    fun `swap with different sha256 backs up old version`() {
        val content1 = "version 1 content"
        val sha1 = com.muse.plugin.verify.VerifyUtil.sha256(content1.toByteArray())
        val manifest1 = makeManifest("1.0.0", sha1)
        val src1 = writeArtifact(content1)
        manager.swap(manifest1, src1.absolutePath)

        val content2 = "version 2 content"
        val sha2 = com.muse.plugin.verify.VerifyUtil.sha256(content2.toByteArray())
        val manifest2 = makeManifest("1.0.0", sha2)
        val src2 = writeArtifact(content2)
        manager.swap(manifest2, src2.absolutePath)

        // active 应该有新版本
        val activeFiles = manager.listActive()
        assertEquals(1, activeFiles.size)
        assertEquals("1.0.0", activeFiles[0].version)

        // rollback 应该有老版本
        val rollbackFiles = manager.listRollback()
        assertEquals(1, rollbackFiles.size)
    }

    @Test
    fun `rollback dir respects maxRollbackVersions`() {
        // 写入 3 个版本,maxRollbackVersions=2,应该清理最老的
        for (i in 1..3) {
            val content = "content v$i"
            val sha = com.muse.plugin.verify.VerifyUtil.sha256(content.toByteArray())
            val manifest = makeManifest("1.0.${i}", sha)
            val src = writeArtifact(content)
            manager.swap(manifest, src.absolutePath)
        }

        // rollback 最多 2 个
        val rollbackFiles = manager.listRollback()
        assertTrue("rollback should respect limit, got ${rollbackFiles.size}", rollbackFiles.size <= 2)
    }

    @Test
    fun `active config is written after swap`() {
        val content = "content"
        val sha = com.muse.plugin.verify.VerifyUtil.sha256(content.toByteArray())
        val manifest = makeManifest("1.0.0", sha)
        val src = writeArtifact(content)
        manager.swap(manifest, src.absolutePath)

        val activeConfig = manager.readActiveConfig()
        assertNotNull("active config should be written", activeConfig)
        assertEquals("test-plugin", activeConfig!!.name)
        assertEquals("1.0.0", activeConfig.version)
    }

    @Test
    fun `uninstall removes active version`() {
        val manifest = makeManifest("1.0.0", "x".repeat(64))
        val src = writeArtifact()
        manager.swap(manifest, src.absolutePath)

        assertTrue("uninstall should return true", manager.uninstall(manifest))
        assertFalse("active should be empty after uninstall",
            manager.listActive().any { it.version == "1.0.0" })
    }

    @Test
    fun `uninstall nonexistent returns false`() {
        val manifest = makeManifest("9.9.9", "x".repeat(64))
        assertFalse(manager.uninstall(manifest))
    }
}
