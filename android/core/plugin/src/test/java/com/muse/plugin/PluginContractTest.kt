// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Kotlin 侧契约单元测试
// Sprint 27.1:验证 Manifest 序列化 / Capability 接口 / 版本兼容

package com.muse.plugin

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PluginManifestTest {

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    @Test
    fun `manifest JSON roundtrip preserves all fields`() {
        val original = PluginManifest(
            name = "grandsource-inference",
            version = "45.30.0",
            minHostVersion = "1.0.0",
            maxHostVersion = "2.0.0",
            gitCommit = "abc1234",
            buildTime = "2026-09-15T10:00:00Z",
            artifact = Artifact(
                filename = "libgrandsource.so",
                sha256 = "a".repeat(64),
                ed25519Sig = "b".repeat(128),
                ed25519PubKey = "c".repeat(64),
                sizeBytes = 12345678L,
                platform = Platform.ANDROID_ARM64.string
            ),
            capabilities = listOf("infer", "memory_store", "decide", "rsil1_iterate")
        )

        val encoded = json.encodeToString(original)
        val decoded = json.decodeFromString<PluginManifest>(encoded)

        assertEquals(original.name, decoded.name)
        assertEquals(original.version, decoded.version)
        assertEquals(original.minHostVersion, decoded.minHostVersion)
        assertEquals(original.maxHostVersion, decoded.maxHostVersion)
        assertEquals(original.gitCommit, decoded.gitCommit)
        assertEquals(original.buildTime, decoded.buildTime)
        assertEquals(original.artifact.sha256, decoded.artifact.sha256)
        assertEquals(original.artifact.ed25519Sig, decoded.artifact.ed25519Sig)
        assertEquals(original.capabilities, decoded.capabilities)
    }

    @Test
    fun `artifact rejects invalid sha256 length`() {
        try {
            Artifact(
                filename = "test.so",
                sha256 = "abc",  // too short
                ed25519Sig = "b".repeat(128),
                ed25519PubKey = "c".repeat(64),
                sizeBytes = 1024L,
                platform = "android-arm64"
            )
            fail("should have thrown")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("sha256"))
        }
    }

    @Test
    fun `artifact rejects invalid ed25519 sig length`() {
        try {
            Artifact(
                filename = "test.so",
                sha256 = "a".repeat(64),
                ed25519Sig = "short",
                ed25519PubKey = "c".repeat(64),
                sizeBytes = 1024L,
                platform = "android-arm64"
            )
            fail("should have thrown")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("ed25519_sig"))
        }
    }

    @Test
    fun `manifest rejects unknown capability`() {
        try {
            PluginManifest(
                name = "test",
                version = "1.0.0",
                minHostVersion = "1.0.0",
                gitCommit = "abc",
                buildTime = "2026-01-01T00:00:00Z",
                artifact = validArtifact(),
                capabilities = listOf("unknown_capability")
            )
            fail("should have thrown")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("unknown capability"))
        }
    }

    @Test
    fun `manifest rejects empty capabilities`() {
        try {
            PluginManifest(
                name = "test",
                version = "1.0.0",
                minHostVersion = "1.0.0",
                gitCommit = "abc",
                buildTime = "2026-01-01T00:00:00Z",
                artifact = validArtifact(),
                capabilities = emptyList()
            )
            fail("should have thrown")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("capabilities must not be empty"))
        }
    }

    @Test
    fun `platform enum strings match Go side`() {
        assertEquals("android-arm64", Platform.ANDROID_ARM64.string)
        assertEquals("android-x86_64", Platform.ANDROID_X86_64.string)
        assertEquals("ios-arm64", Platform.IOS_ARM64.string)
        assertEquals("darwin-universal", Platform.MACOS_UNIVERSAL.string)
        assertEquals("linux-amd64", Platform.LINUX_AMD64.string)
        assertEquals("windows-amd64", Platform.WINDOWS_AMD64.string)
        assertEquals("harmonyos-arm64", Platform.HARMONYOS_ARM64.string)
    }

    private fun validArtifact() = Artifact(
        filename = "test.so",
        sha256 = "a".repeat(64),
        ed25519Sig = "b".repeat(128),
        ed25519PubKey = "c".repeat(64),
        sizeBytes = 1024L,
        platform = "android-arm64"
    )
}

class VersionMatcherTest {

    @Test
    fun `same version is compatible`() {
        val manifest = makeManifest(minHostVersion = "1.0.0", maxHostVersion = "2.0.0")
        assertTrue(VersionMatcher.isCompatible("1.5.0", manifest))
    }

    @Test
    fun `lower muse version is incompatible`() {
        val manifest = makeManifest(minHostVersion = "1.5.0")
        assertFalse(VersionMatcher.isCompatible("1.4.99", manifest))
    }

    @Test
    fun `higher muse version within max is compatible`() {
        val manifest = makeManifest(minHostVersion = "1.0.0", maxHostVersion = "2.0.0")
        assertTrue(VersionMatcher.isCompatible("1.99.99", manifest))
    }

    @Test
    fun `higher muse version above max is incompatible`() {
        val manifest = makeManifest(minHostVersion = "1.0.0", maxHostVersion = "2.0.0")
        assertFalse(VersionMatcher.isCompatible("2.0.1", manifest))
    }

    @Test
    fun `null max_host_version means unlimited`() {
        val manifest = makeManifest(minHostVersion = "1.0.0", maxHostVersion = null)
        assertTrue(VersionMatcher.isCompatible("99.99.99", manifest))
    }

    @Test
    fun `needsUpdate detects major upgrade`() {
        assertTrue(VersionMatcher.needsUpdate("1.9.9", "2.0.0"))
        assertFalse(VersionMatcher.needsUpdate("2.0.0", "1.9.9"))
    }

    @Test
    fun `needsUpdate detects minor upgrade`() {
        assertTrue(VersionMatcher.needsUpdate("1.0.9", "1.1.0"))
        assertFalse(VersionMatcher.needsUpdate("1.1.0", "1.0.9"))
    }

    @Test
    fun `needsUpdate detects patch upgrade`() {
        assertTrue(VersionMatcher.needsUpdate("1.0.0", "1.0.1"))
        assertFalse(VersionMatcher.needsUpdate("1.0.1", "1.0.0"))
    }

    @Test
    fun `needsUpdate returns false for same version`() {
        assertFalse(VersionMatcher.needsUpdate("1.0.0", "1.0.0"))
    }

    private fun makeManifest(
        minHostVersion: String,
        maxHostVersion: String? = null
    ) = PluginManifest(
        name = "test",
        version = "1.0.0",
        minHostVersion = minHostVersion,
        maxHostVersion = maxHostVersion,
        gitCommit = "abc",
        buildTime = "2026-01-01T00:00:00Z",
        artifact = Artifact(
            filename = "test.so",
            sha256 = "a".repeat(64),
            ed25519Sig = "b".repeat(128),
            ed25519PubKey = "c".repeat(64),
            sizeBytes = 1024L,
            platform = "android-arm64"
        ),
        capabilities = listOf("infer")
    )
}

class CapabilityMockTest {

    @Test
    fun `mock inference capability satisfies interface`() {
        val cap = MockInferenceCapability()
        val asCap: Capability = cap
        assertEquals("infer", asCap.name)
        assertEquals("1.0", asCap.version)
    }
}

/** 测试用 mock Capability */
private class MockInferenceCapability : InferenceCapability {
    override val name = "infer"
    override val version = "1.0"

    override suspend fun infer(req: InferenceRequest): InferenceResponse =
        InferenceResponse(
            id = req.id,
            model = req.model,
            content = "mock response for ${req.messages.size} messages"
        )
}
