// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SyncArbiter — M4.5-A.2 并发 push 仲裁
//
// 问题:M4 实现的 SyncPushSender.push() 是直接 fire-and-forget,如果同一进程内:
//   - ChatScreen 写完一条 message → 触发 push(batch A)
//   - PersonaScreen 改 persona traits → 触发 push(batch B)
// 两个 coroutine 同时跑,envelope 加密 + HTTP 请求并发,后果:
//   1. 两个 batch 都调 listDevices() → 重复请求
//   2. 后到的 batch 可能 race 在先到的 batch 之前到 server
//   3. server 端对 (collection, key) 的 last-write-wins 顺序不保证
//
// 解法(M4.5-A.2):
//   1. 在 SyncArbiter 内用 Mutex 序列化 push 操作(同一进程 FIFO)
//   2. Channel<PushCommand>(UNLIMITED) 收集外部调用入队,后台 worker 串行处理
//   3. 每次 push 携带 caller-provided continuation(CompletableDeferred),push 完成后
//      通知 caller
//   4. 指数退避 + jitter:server 返回 409 stale-version → 重试(backoff 1s/2s/4s + 0-500ms jitter)
//      退避前调用 pull 重新校准 versionVector,再重试
//   5. 最多 3 次重试,失败抛 SyncArbitrationException 让 caller 决定 fallback(本机保留)
//
// 设计选择:
//   - 用 Channel 而不是 Channel(capacity=1):UNLIMITED 保证 caller 不阻塞在入队上
//   - worker 在 MuseApp.onCreate 时启动,CoroutineScope(SupervisorJob + Dispatchers.IO)
//   - 暴露 schedule() 给 caller,内部启动 worker.collect 把 PushCommand 串行处理
//
// 局限(M5+ 范围):
//   - 跨进程仲裁:不在 scope(只有 Android 单进程场景需要)
//   - 跨设备冲突:server 端 last-write-wins 已经处理(per (collection, key, version))
//
// 验证路径(M4.5-A.2 单元测试):
//   - 模拟两个并发 push 调用,断言 push 串行执行(计数器)
//   - 模拟 server 409 → 期望重试 → 第二次成功
//   - 模拟 3 次 409 → 抛 SyncArbitrationException
//   - 模拟 backoff 时长在 1s~4s + 0~500ms jitter 范围

package com.muse.feature.sync

import com.muse.feature.sync.api.MuseCloudSyncApi
import com.muse.protocol.SyncRecord
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * 并发 push 仲裁结果
 */
sealed class SyncArbitrationResult {
    /** server 接受全部 records */
    data class Success(val acceptedCount: Int) : SyncArbitrationResult()

    /** 全部重试后仍失败,留给 caller 决定 fallback(本机保留待下次 push) */
    data class Failure(val reason: String, val lastError: Throwable?) : SyncArbitrationResult()
}

/**
 * 仲裁异常:3 次重试后仍 409(或非 409 但持续 IOException)
 */
class SyncArbitrationException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/**
 * 一次 push 命令(caller → arbiter)
 */
internal data class PushCommand(
    val records: List<SyncRecord>,
    val sourceDeviceId: String,
    val result: CompletableDeferred<SyncArbitrationResult>,
)

@Singleton
class SyncArbiter @Inject constructor(
    private val pushSender: SyncPushSender,
    private val api: MuseCloudSyncApi,
) {
    /** 测试时可注入 fixed clock,生产 = System.currentTimeMillis */
    internal var clock: () -> Long = { System.currentTimeMillis() }

    /** 测试时可注入 fixed random,生产 = Random.Default */
    internal var random: Random = Random.Default


    @Volatile private var workerJob: Job? = null
    private val channel = Channel<PushCommand>(Channel.UNLIMITED)
    private val mutex = Mutex()

    /**
     * 启动后台 worker(MuseApp.onCreate 调一次,幂等)。
     * worker 串行消费 Channel,直到 process 被 kill。
     */
    fun start(scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) {
        synchronized(this) {
            if (workerJob?.isActive == true) return
            workerJob = scope.launch {
                for (cmd in channel) {
                    try {
                        val r = executeWithBackoff(cmd)
                        cmd.result.complete(r)
                    } catch (e: Throwable) {
                        cmd.result.complete(
                            SyncArbitrationResult.Failure(
                                reason = e.message ?: "unknown",
                                lastError = e,
                            ),
                        )
                    }
                }
            }
        }
    }

    /**
     * 提交一次 push,返回 Deferred<SyncArbitrationResult>。
     * caller 可以 .await() 或 fire-and-forget。
     */
    fun schedule(records: List<SyncRecord>, sourceDeviceId: String): CompletableDeferred<SyncArbitrationResult> {
        check(records.isNotEmpty()) { "records must not be empty" }
        check(sourceDeviceId.isNotBlank()) { "sourceDeviceId must not be blank" }
        val deferred = CompletableDeferred<SyncArbitrationResult>()
        val ok = channel.trySend(PushCommand(records, sourceDeviceId, deferred)).isSuccess
        check(ok) { "failed to enqueue push command (channel closed?)" }
        return deferred
    }

    /**
     * 内部:执行一次 push,409 时按指数退避重试。
     * 抛 SyncArbitrationException 给 worker 兜底。
     */
    private suspend fun executeWithBackoff(cmd: PushCommand): SyncArbitrationResult {
        val maxAttempts = 3
        var attempt = 0
        var lastError: Throwable? = null

        while (attempt < maxAttempts) {
            try {
                mutex.withLock {
                    val resp = pushSender.push(cmd.records, cmd.sourceDeviceId)
                    return SyncArbitrationResult.Success(acceptedCount = resp.accepted.size)
                }
            } catch (e: StaleVersionException) {
                lastError = e
                attempt++
                if (attempt >= maxAttempts) break
                // 退避前 pull 一次刷新 versionVector
                runCatching { api.pull(com.muse.feature.sync.api.SyncPullRequestDto(cmd.sourceDeviceId)) }
                val backoffMs = computeBackoff(attempt)
                delay(backoffMs)
            } catch (e: IOException) {
                lastError = e
                attempt++
                if (attempt >= maxAttempts) break
                val backoffMs = computeBackoff(attempt)
                delay(backoffMs)
            }
        }
        throw SyncArbitrationException(
            "push failed after $maxAttempts attempts: ${lastError?.message}",
            lastError,
        )
    }

    /**
     * 指数退避:base = 1000ms,倍增 max 8000ms;加 0~500ms jitter 防 thundering herd。
     *
     * attempt 1 → ~1000ms
     * attempt 2 → ~2000ms
     * attempt 3 → ~4000ms
     * (max 8000ms 上限留给后续更高 attempt)
     */
    internal fun computeBackoff(attempt: Int): Long {
        val base = 1000.0
        val exp = base * 2.0.pow(attempt - 1)
        val capped = min(exp, 8000.0)
        val jitter = random.nextLong(0, 500)
        return capped.toLong() + jitter
    }

    /** 测试/优雅退出用:关闭 channel */
    fun shutdown() {
        channel.close()
        workerJob?.cancel()
        workerJob = null
    }
}

/**
 * server 返回 409 stale-version 时抛,触发 arbiter 重试。
 * (server 端真实现见 MuseCloud/internal/cifr/sync.go,M4.5-A.3 落)
 */
class StaleVersionException(message: String) : RuntimeException(message)
