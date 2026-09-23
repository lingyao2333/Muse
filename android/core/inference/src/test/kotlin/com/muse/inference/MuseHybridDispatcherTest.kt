// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseHybridDispatcherTest — Sprint 42 GAP-1 鸿元 dispatcher 接入
//
// 跑法(在 Muse/android): ./gradlew :core:inference:testDebugUnitTest --tests MuseHybridDispatcherTest
//
// 验证 MuseHybridDispatcher 的 5 mode 调度矩阵 + provider 降级链:
//   1. AUTO mode → cache → local → remote
//   2. ONLINE mode → cache → remote(强制云端,跳过 local)
//   3. OFFLINE mode → cache → local(强制本地,跳过 remote)
//   4. OFFLINE_FIRST mode → cache → local → remote(本地优先降级云)
//   5. ONLINE_FIRST mode → cache → remote → local(云端优先降级本地)
//   6. provider.available()=false → dispatcher 跳过
//   7. provider.complete() throw → dispatcher 捕获并继续下一个
//   8. 所有 provider 都返回 null → dispatcher 返回 null
//   9. status() 三 provider 名称 + available 状态

package com.muse.inference

import com.muse.cache.MuseCacheProvider
import com.muse.local.MuseLocalProvider
import com.muse.protocol.HybridResponse
import com.muse.protocol.hongyuan.HybridRequest
import com.muse.remote.MuseRemoteProvider
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MuseHybridDispatcherTest {

    private val okResp = HybridResponse.Success(
        output = "ok",
        source = "mock",
        latencyMs = 1,
    )

    private fun mockCache(
        name: String,
        available: Boolean = true,
        result: HybridResponse? = okResp,
        throwEx: Throwable? = null,
    ): MuseCacheProvider {
        val m = mockk<MuseCacheProvider>(relaxed = true)
        every { m.name() } returns name
        every { m.available() } returns available
        coEvery { m.complete(any<HybridRequest>()) } answers {
            throwEx?.let { e -> throw e }
            result
        }
        return m
    }

    private fun mockLocal(
        name: String,
        available: Boolean = true,
        result: HybridResponse? = okResp,
        throwEx: Throwable? = null,
    ): MuseLocalProvider {
        val m = mockk<MuseLocalProvider>(relaxed = true)
        every { m.name() } returns name
        every { m.available() } returns available
        coEvery { m.complete(any<HybridRequest>()) } answers {
            throwEx?.let { e -> throw e }
            result
        }
        return m
    }

    private fun mockRemote(
        name: String,
        available: Boolean = true,
        result: HybridResponse? = okResp,
        throwEx: Throwable? = null,
    ): MuseRemoteProvider {
        val m = mockk<MuseRemoteProvider>(relaxed = true)
        every { m.name() } returns name
        every { m.available() } returns available
        coEvery { m.complete(any<HybridRequest>()) } answers {
            throwEx?.let { e -> throw e }
            result
        }
        return m
    }

    private fun req(mode: Int) = HybridRequest(
        prefix = "muse:fastpath",
        prompt = "test",
        mode = mode,
        personaId = "MASTER",
        isPrivate = false,
    )

    /** 测试 1:AUTO mode → cache 命中即返回 */
    @Test
    fun auto_mode_dispatches_cache_then_local_then_remote() = runBlocking {
        val cache = mockCache("muse-cache", result = okResp)
        val local = mockLocal("muse-local")
        val remote = mockRemote("muse-remote")
        val dispatcher = MuseHybridDispatcher(cache, local, remote)

        val resp = dispatcher.dispatch(req(HybridMode.AUTO.value))

        assertEquals(okResp, resp)
    }

    /** 测试 2:AUTO mode cache miss → local 命中 */
    @Test
    fun auto_mode_falls_back_to_local_when_cache_miss() = runBlocking {
        val cache = mockCache("muse-cache", result = null)
        val local = mockLocal("muse-local", result = okResp.copy(source = "local"))
        val remote = mockRemote("muse-remote", result = okResp.copy(source = "remote"))
        val dispatcher = MuseHybridDispatcher(cache, local, remote)

        val resp = dispatcher.dispatch(req(HybridMode.AUTO.value))

        assertEquals("local", (resp as HybridResponse.Success).source)
    }

    /** 测试 3:AUTO mode cache + local miss → remote 命中 */
    @Test
    fun auto_mode_falls_back_to_remote_when_cache_and_local_miss() = runBlocking {
        val cache = mockCache("muse-cache", result = null)
        val local = mockLocal("muse-local", result = null)
        val remote = mockRemote("muse-remote", result = okResp.copy(source = "remote"))
        val dispatcher = MuseHybridDispatcher(cache, local, remote)

        val resp = dispatcher.dispatch(req(HybridMode.AUTO.value))

        assertEquals("remote", (resp as HybridResponse.Success).source)
    }

    /** 测试 4:OFFLINE mode → 跳过 remote(Sprint 42 GAP-1 关键) */
    @Test
    fun offline_mode_skips_remote_provider() = runBlocking {
        val cache = mockCache("muse-cache", result = null)
        val local = mockLocal("muse-local", result = okResp.copy(source = "local"))
        val remote = mockRemote("muse-remote", result = okResp.copy(source = "remote"))
        val dispatcher = MuseHybridDispatcher(cache, local, remote)

        val resp = dispatcher.dispatch(req(HybridMode.OFFLINE.value))

        assertEquals(
            "OFFLINE mode:cache miss → local 命中,绝不可能是 remote",
            "local",
            (resp as HybridResponse.Success).source,
        )
    }

    /** 测试 5:ONLINE mode → 跳过 local */
    @Test
    fun online_mode_skips_local_provider() = runBlocking {
        val cache = mockCache("muse-cache", result = null)
        val local = mockLocal("muse-local", result = okResp.copy(source = "local"))
        val remote = mockRemote("muse-remote", result = okResp.copy(source = "remote"))
        val dispatcher = MuseHybridDispatcher(cache, local, remote)

        val resp = dispatcher.dispatch(req(HybridMode.ONLINE.value))

        assertEquals(
            "ONLINE mode:cache miss → remote 命中,绝不可能是 local",
            "remote",
            (resp as HybridResponse.Success).source,
        )
    }

    /** 测试 6:provider.available()=false → 跳过 */
    @Test
    fun dispatcher_skips_unavailable_providers() = runBlocking {
        val cache = mockCache("muse-cache", available = false)
        val local = mockLocal("muse-local", available = false)
        val remote = mockRemote("muse-remote", available = true, result = okResp.copy(source = "remote"))
        val dispatcher = MuseHybridDispatcher(cache, local, remote)

        val resp = dispatcher.dispatch(req(HybridMode.AUTO.value))

        assertEquals("remote", (resp as HybridResponse.Success).source)
    }

    /** 测试 7:provider.complete() 抛异常 → dispatcher 捕获并继续 */
    @Test
    fun dispatcher_catches_exception_and_continues_to_next() = runBlocking {
        val cache = mockCache("muse-cache", throwEx = RuntimeException("boom"))
        val local = mockLocal("muse-local", result = okResp.copy(source = "local"))
        val remote = mockRemote("muse-remote", result = okResp.copy(source = "remote"))
        val dispatcher = MuseHybridDispatcher(cache, local, remote)

        val resp = dispatcher.dispatch(req(HybridMode.OFFLINE_FIRST.value))

        assertEquals("local", (resp as HybridResponse.Success).source)
    }

    /** 测试 8:所有 provider 都不可用 → null */
    @Test
    fun dispatcher_returns_null_when_all_providers_unavailable() = runBlocking {
        val cache = mockCache("muse-cache", available = false)
        val local = mockLocal("muse-local", available = false)
        val remote = mockRemote("muse-remote", available = false)
        val dispatcher = MuseHybridDispatcher(cache, local, remote)

        val resp = dispatcher.dispatch(req(HybridMode.AUTO.value))

        assertNull("全 provider unavailable → null(上层 FastPathBackend 决定降级)", resp)
    }

    /** 测试 9:所有 provider 都返回 null → null */
    @Test
    fun dispatcher_returns_null_when_all_providers_return_null() = runBlocking {
        val cache = mockCache("muse-cache", result = null)
        val local = mockLocal("muse-local", result = null)
        val remote = mockRemote("muse-remote", result = null)
        val dispatcher = MuseHybridDispatcher(cache, local, remote)

        val resp = dispatcher.dispatch(req(HybridMode.AUTO.value))

        assertNull("全 provider 返 null → null", resp)
    }

    /** 测试 10:status() 报告三 provider 名称 + available */
    @Test
    fun status_reports_all_three_providers() {
        val cache = mockCache("muse-cache-memory", available = true)
        val local = mockLocal("muse-local-qwen", available = true)
        val remote = mockRemote("muse-remote-byo", available = false)
        val dispatcher = MuseHybridDispatcher(cache, local, remote)

        val status = dispatcher.status()

        assertTrue(status.cacheAvailable)
        assertEquals("muse-cache-memory", status.cacheName)
        assertTrue(status.localAvailable)
        assertEquals("muse-local-qwen", status.localName)
        assertFalse(status.remoteAvailable)
        assertEquals("muse-remote-byo", status.remoteName)
    }

    /** 测试 11:OFFLINE_FIRST cache + local miss → 降级 remote */
    @Test
    fun offline_first_falls_through_to_remote() = runBlocking {
        val cache = mockCache("muse-cache", result = null)
        val local = mockLocal("muse-local", result = null)
        val remote = mockRemote("muse-remote", result = okResp.copy(source = "remote"))
        val dispatcher = MuseHybridDispatcher(cache, local, remote)

        val resp = dispatcher.dispatch(req(HybridMode.OFFLINE_FIRST.value))

        assertEquals("remote", (resp as HybridResponse.Success).source)
    }

    /** 测试 12:ONLINE_FIRST cache miss → 直接走 remote */
    @Test
    fun online_first_prefers_remote_over_local() = runBlocking {
        val cache = mockCache("muse-cache", result = null)
        val local = mockLocal("muse-local", result = okResp.copy(source = "local"))
        val remote = mockRemote("muse-remote", result = okResp.copy(source = "remote"))
        val dispatcher = MuseHybridDispatcher(cache, local, remote)

        val resp = dispatcher.dispatch(req(HybridMode.ONLINE_FIRST.value))

        assertEquals(
            "ONLINE_FIRST:cache miss → remote(不查 local)",
            "remote",
            (resp as HybridResponse.Success).source,
        )
    }

    /** 测试 13:未知 mode 值 fallback AUTO 顺序 */
    @Test
    fun unknown_mode_falls_back_to_auto_order() = runBlocking {
        val cache = mockCache("muse-cache", result = null)
        val local = mockLocal("muse-local", result = null)
        val remote = mockRemote("muse-remote", result = okResp.copy(source = "remote"))
        val dispatcher = MuseHybridDispatcher(cache, local, remote)

        val resp = dispatcher.dispatch(req(mode = 99))

        assertEquals(
            "未知 mode 99 → fallback AUTO(cache → local → remote)",
            "remote",
            (resp as HybridResponse.Success).source,
        )
    }
}