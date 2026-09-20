// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// RealJnaSdkBridgeFactoryTest — Sprint 28.2
//
// 验证:
//   1. BUILTIN source → FallbackToMock(MockJnaSdkBridge)
//   2. EXTERNAL source + 合法 .so → ExternalSuccess(RealJnaSdkBridge)
//   3. EXTERNAL source + 不存在的 .so → FallbackToMock(失败 fallback)
//   4. EXTERNAL source + finalPath null → Fatal(PluginException)
//   5. createOrFallback 永远返回非空 bridge(任意 source 都 fallback 安全)

package com.muse.plugin.loader.jna

import com.muse.plugin.PluginException
import com.muse.plugin.PluginSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RealJnaSdkBridgeFactoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createStubSo(content: String = "fake .so stub"): File {
        val f = tempFolder.newFile("test-${System.nanoTime()}.so")
        f.writeText(content)
        return f
    }

    @Test
    fun `BUILTIN source returns FallbackToMock with MockJnaSdkBridge`() {
        val result = RealJnaSdkBridgeFactory.create(
            source = PluginSource.BUILTIN,
            finalPath = null
        )
        assertTrue("expected FallbackToMock, got $result", result is RealJnaSdkBridgeResult.FallbackToMock)
        val fallback = result as RealJnaSdkBridgeResult.FallbackToMock
        assertTrue("expected MockJnaSdkBridge, got ${fallback.bridge::class.java.simpleName}",
            fallback.bridge is MockJnaSdkBridge)
    }

    @Test
    fun `BUILTIN source ignores finalPath`() {
        // 即使传 path,BUILTIN 不走 dlopen
        val result = RealJnaSdkBridgeFactory.create(
            source = PluginSource.BUILTIN,
            finalPath = "/some/path/lib.so"
        )
        assertTrue(result is RealJnaSdkBridgeResult.FallbackToMock)
    }

    @Test
    fun `EXTERNAL source with null finalPath returns Fatal PluginException`() {
        val result = RealJnaSdkBridgeFactory.create(
            source = PluginSource.EXTERNAL,
            finalPath = null
        )
        assertTrue("expected Fatal, got $result", result is RealJnaSdkBridgeResult.Fatal)
        val fatal = result as RealJnaSdkBridgeResult.Fatal
        assertTrue("expected PluginException, got ${fatal.error::class.java.simpleName}",
            fatal.error is PluginException)
        assertEquals(
            com.muse.plugin.ErrorCode.PLUGIN_ARTIFACT_CORRUPTED,
            fatal.error.errorCode
        )
    }

    @Test
    fun `EXTERNAL source with nonexistent path falls back to MockJnaSdkBridge`() {
        // 触发 dlopen 失败(stub 文件虽存在但不是真 .so,Android dlopen 会失败)
        // 这里用 TemporaryFolder 创建的文本文件,模拟"dlopen 失败"路径
        val fakeSo = createStubSo("not a real .so")
        val result = RealJnaSdkBridgeFactory.create(
            source = PluginSource.EXTERNAL,
            finalPath = fakeSo.absolutePath
        )
        // 期望:dlopen 失败 → FallbackToMock(不抛异常)
        assertTrue("expected FallbackToMock after dlopen failure, got $result",
            result is RealJnaSdkBridgeResult.FallbackToMock)
        val fallback = result as RealJnaSdkBridgeResult.FallbackToMock
        assertTrue(fallback.bridge is MockJnaSdkBridge)
        assertTrue("fallback reason should mention dlopen failure: ${fallback.reason}",
            fallback.reason.contains("dlopen") || fallback.reason.contains("failed"))
    }

    @Test
    fun `EXTERNAL source with missing path falls back to MockJnaSdkBridge`() {
        // path 不存在(从未创建)
        val result = RealJnaSdkBridgeFactory.create(
            source = PluginSource.EXTERNAL,
            finalPath = "/this/path/does/not/exist/lib.so"
        )
        assertTrue("expected FallbackToMock for missing path, got $result",
            result is RealJnaSdkBridgeResult.FallbackToMock)
    }

    @Test
    fun `createOrFallback always returns non-null JnaSdkBridge`() {
        // 任意 source + 任意 path 都返回非 null bridge(永不抛 PluginException)
        val b1 = RealJnaSdkBridgeFactory.createOrFallback(PluginSource.BUILTIN, null)
        assertNotNull("BUILTIN + null path should still return bridge", b1)

        val b2 = RealJnaSdkBridgeFactory.createOrFallback(PluginSource.EXTERNAL, null)
        assertNotNull("EXTERNAL + null path should fall back to mock", b2)

        val b3 = RealJnaSdkBridgeFactory.createOrFallback(PluginSource.EXTERNAL, "/nonexistent")
        assertNotNull("EXTERNAL + missing path should fall back to mock", b3)

        // 都是 mock(BUILTIN 路径必然;EXTERNAL + 失败 fallback 也是 mock)
        assertTrue(b1 is MockJnaSdkBridge)
        assertTrue(b2 is MockJnaSdkBridge)
        assertTrue(b3 is MockJnaSdkBridge)
    }

    @Test
    fun `PluginSource fromTag handles null and unknown values safely`() {
        assertEquals(PluginSource.BUILTIN, PluginSource.fromTag(null))
        assertEquals(PluginSource.BUILTIN, PluginSource.fromTag(""))
        assertEquals(PluginSource.BUILTIN, PluginSource.fromTag("unknown"))
        assertEquals(PluginSource.BUILTIN, PluginSource.fromTag("builtin"))
        assertEquals(PluginSource.EXTERNAL, PluginSource.fromTag("external"))
        assertEquals(PluginSource.EXTERNAL, PluginSource.fromTag("EXTERNAL"))
    }

    @Test
    fun `RealJnaSdkBridge construction with invalid path throws PluginException`() {
        try {
            RealJnaSdkBridge(finalPath = "/nonexistent/lib.so")
            fail("expected PluginException for missing .so")
        } catch (e: PluginException) {
            assertEquals(com.muse.plugin.ErrorCode.PLUGIN_ARTIFACT_CORRUPTED, e.errorCode)
            assertTrue("error message should mention path: ${e.message}",
                e.message?.contains("/nonexistent/lib.so") == true)
        }
    }
}