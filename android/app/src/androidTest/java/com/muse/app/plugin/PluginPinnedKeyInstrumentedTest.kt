// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PluginPinnedKeyInstrumentedTest — B1:验证 pin 公钥已非占位 + 验签拒绝不匹配公钥

package com.muse.app.plugin

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.muse.app.hostapi.PLUGIN_PINNED_PUBKEY_HEX
import com.muse.plugin.Artifact
import com.muse.plugin.ErrorCode
import com.muse.plugin.PluginException
import com.muse.plugin.PluginManifest
import com.muse.plugin.verify.VerifyOptions
import com.muse.plugin.verify.VerifyUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PluginPinnedKeyInstrumentedTest {

    private fun manifest(pubKeyHex: String, artifactBytes: ByteArray): PluginManifest {
        val sha = VerifyUtil.sha256(artifactBytes)
        return PluginManifest(
            name = "test-plugin",
            version = "1.0.0",
            minHostVersion = "1.0.0",
            gitCommit = "abc1234",
            buildTime = "2026-12-23T00:00:00Z",
            artifact = Artifact(
                filename = "libtest.so",
                sha256 = sha,
                ed25519Sig = "0".repeat(128),
                ed25519PubKey = pubKeyHex,
                sizeBytes = artifactBytes.size.toLong(),
                platform = "android-x86_64",
            ),
            capabilities = listOf("infer"),
        )
    }

    @Test
    fun pinned_pubkey_is_real_not_all_zero() {
        assertEquals("pinned pubkey must be 64 hex chars", 64, PLUGIN_PINNED_PUBKEY_HEX.length)
        assertTrue("pinned pubkey must be hex", PLUGIN_PINNED_PUBKEY_HEX.matches(Regex("^[0-9a-f]{64}$")))
        assertFalse(
            "pinned pubkey must not be all-zero placeholder",
            PLUGIN_PINNED_PUBKEY_HEX.all { it == '0' },
        )
    }

    @Test
    fun verify_rejects_manifest_with_different_pubkey() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val f = File(ctx.cacheDir, "b1-artifact.so")
        val bytes = "fake-plugin-so".toByteArray()
        f.writeBytes(bytes)
        val wrongKey = "11".repeat(32)
        val m = manifest(wrongKey, bytes)
        try {
            VerifyUtil.verifyArtifact(
                m,
                f.absolutePath,
                VerifyOptions(
                    pinnedPublicKeyHex = PLUGIN_PINNED_PUBKEY_HEX,
                    currentPlatform = null,
                    skipEd25519Verify = true,
                ),
            )
            fail("manifest with wrong pubkey must be rejected")
        } catch (e: PluginException) {
            assertEquals(ErrorCode.PLUGIN_SIGNATURE_INVALID, e.errorCode)
        } finally {
            f.delete()
        }
    }

    @Test
    fun verify_accepts_matching_pubkey_and_hash() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val f = File(ctx.cacheDir, "b1-artifact-ok.so")
        val bytes = "fake-plugin-so-ok".toByteArray()
        f.writeBytes(bytes)
        val m = manifest(PLUGIN_PINNED_PUBKEY_HEX, bytes)
        try {
            VerifyUtil.verifyArtifact(
                m,
                f.absolutePath,
                VerifyOptions(
                    pinnedPublicKeyHex = PLUGIN_PINNED_PUBKEY_HEX,
                    currentPlatform = null,
                    skipEd25519Verify = true,
                ),
            )
        } finally {
            f.delete()
        }
    }
}
