// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SyncArbiterTest — M4.5-A.2 并发 push 仲裁单元测试
//
// 覆盖:
//   1. 两个并发 schedule() → push 串行执行(计数器证明)
//   2. 409 stale-version → 指数退避重试 → 第二次成功
//   3. 连续 3 次 409 → 抛 SyncArbitrationException
//   4. 指数退避时长在 [1000ms, 4500ms] 区间
//   5. worker start() 幂等

package com.muse.feature.sync

import com.muse.feature.sync.api.MuseCloudSyncApi
import com.muse.feature.sync.api.SyncPullRequestDto
import com.muse.feature.sync.api.SyncPullResponseDto
import com.muse.feature.sync.api.SyncPushResponseDto
import com.muse.protocol.SyncRecord
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

class SyncArbiterTest {

    private fun newRecord(key: String): SyncRecord = SyncRecord(
        collection = "messages",
        key = key,
        payload = "encrypted-payload-$key".toByteArray(),
        version = 1L,
        deleted = false,
        createdAt = 1_700_000_000_000L,
    )

    // 1. 并发 schedule → 串行执行
    @Test
    fun concurrentSchedulesAreSerialized() = runBlocking {
        val pushSender = mockk<SyncPushSender>(relaxed = true)
        val api = mockk<MuseCloudSyncApi>(relaxed = true)
        coEvery { pushSender.push(any(), any()) } coAnswers {
            delay(50)  // 模拟 envelope + 网络
            SyncPushResponseDto(accepted = listOf(JsonNull))
        }

        val inflight = AtomicInteger(0)
        val maxInflight = AtomicInteger(0)
        coEvery { pushSender.push(any(), any()) } coAnswers {
            val cur = inflight.incrementAndGet()
            maxInflight.updateAndGet { kotlin.math.max(it, cur) }
            delay(50)
            inflight.decrementAndGet()
            SyncPushResponseDto(accepted = listOf(JsonNull))
        }

        val arbiter = SyncArbiter(pushSender, api)
        arbiter.start(CoroutineScope(SupervisorJob() + Dispatchers.IO))

        val deferreds = (1..5).map { arbiter.schedule(listOf(newRecord("k$it")), "device-1") }
        val results = withTimeout(5_000) { deferreds.map { it.await() } }

        // 所有 5 个都成功
        results.forEach { r ->
            assertTrue("expected Success, got $r", r is SyncArbitrationResult.Success)
        }
        // 最大并发 = 1(串行)
        assertEquals("push must be serialized, max inflight should be 1", 1, maxInflight.get())
        arbiter.shutdown()
    }

    // 2. 409 → 退避 → 重试 → 成功
    @Test
    fun staleVersion409TriggersBackoffRetryThenSuccess() = runBlocking {
        val pushSender = mockk<SyncPushSender>(relaxed = true)
        val api = mockk<MuseCloudSyncApi>(relaxed = true)

        var callCount = 0
        coEvery { pushSender.push(any(), any()) } coAnswers {
            callCount++
            if (callCount == 1) throw StaleVersionException("version 1 stale")
            SyncPushResponseDto(accepted = listOf(JsonNull))
        }
        coEvery { api.pull(any()) } returns SyncPullResponseDto()

        val arbiter = SyncArbiter(pushSender, api)
        arbiter.clock = { 0L }
        arbiter.random = Random(42)  // fixed seed → jitter deterministic
        arbiter.start(CoroutineScope(SupervisorJob() + Dispatchers.IO))

        val start = System.currentTimeMillis()
        val deferred = arbiter.schedule(listOf(newRecord("k1")), "device-1")
        val r = withTimeout(3_000) { deferred.await() }
        val elapsed = System.currentTimeMillis() - start

        assertTrue(r is SyncArbitrationResult.Success)
        // 重试 1 次 → 第 2 次成功,pushSender.push 调 2 次
        assertEquals(2, callCount)
        // 退避:attempt 1 → ~1000ms + 0~500ms jitter ≥ 1000ms
        assertTrue("elapsed should ≥ 1000ms (backoff), was ${elapsed}ms", elapsed >= 900)
        arbiter.shutdown()
    }

    // 3. 连续 3 次 409 → 抛 SyncArbitrationException
    @Test
    fun three409sExhaustsAndThrows() = runBlocking {
        val pushSender = mockk<SyncPushSender>(relaxed = true)
        val api = mockk<MuseCloudSyncApi>(relaxed = true)

        coEvery { pushSender.push(any(), any()) } throws StaleVersionException("always stale")
        coEvery { api.pull(any()) } returns SyncPullResponseDto()

        val arbiter = SyncArbiter(pushSender, api)
        arbiter.clock = { 0L }
        arbiter.random = Random(1)  // jitter = 0
        arbiter.start(CoroutineScope(SupervisorJob() + Dispatchers.IO))

        val deferred = arbiter.schedule(listOf(newRecord("k1")), "device-1")
        val r = withTimeout(5_000) { deferred.await() }

        assertTrue("expected Failure after 3 attempts, got $r", r is SyncArbitrationResult.Failure)
        val failure = r as SyncArbitrationResult.Failure
        assertTrue(
            "reason should start with 'push failed after 3 attempts', got '${failure.reason}'",
            failure.reason.startsWith("push failed after 3 attempts"),
        )
        // push 调 3 次
        coVerify(exactly = 3) { pushSender.push(any(), any()) }
        arbiter.shutdown()
    }

    // 4. 指数退避时长区间
    @Test
    fun backoffComputationIsExponentialWithJitter() {
        val arbiter = SyncArbiter(mockk(relaxed = true), mockk(relaxed = true))
        arbiter.random = Random(0)
        // attempt 1 → [1000, 1500)
        val b1 = arbiter.computeBackoff(1)
        assertTrue("attempt 1 backoff should be 1000..1500ms, got $b1", b1 in 1000L..1500L)

        // attempt 2 → [2000, 2500)
        val b2 = arbiter.computeBackoff(2)
        assertTrue("attempt 2 backoff should be 2000..2500ms, got $b2", b2 in 2000L..2500L)

        // attempt 3 → [4000, 4500)
        val b3 = arbiter.computeBackoff(3)
        assertTrue("attempt 3 backoff should be 4000..4500ms, got $b3", b3 in 4000L..4500L)
    }

    // 5. start() 幂等
    @Test
    fun startIsIdempotent() = runBlocking {
        val pushSender = mockk<SyncPushSender>(relaxed = true)
        val api = mockk<MuseCloudSyncApi>(relaxed = true)
        coEvery { pushSender.push(any(), any()) } returns SyncPushResponseDto(accepted = listOf(JsonNull))

        val arbiter = SyncArbiter(pushSender, api)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        arbiter.start(scope)
        arbiter.start(scope)  // 第二次应无副作用
        arbiter.start(scope)  // 第三次

        val d = arbiter.schedule(listOf(newRecord("k1")), "device-1")
        d.await()

        // push 只调 1 次(不是 3 次)
        coVerify(exactly = 1) { pushSender.push(any(), any()) }
        arbiter.shutdown()
    }
}
