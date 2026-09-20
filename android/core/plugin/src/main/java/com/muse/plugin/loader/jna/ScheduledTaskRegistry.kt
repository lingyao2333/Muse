// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ScheduledTaskRegistry — Sprint 28.8+ async 调度任务注册表
//
// 责任:
//   - 存 Muse 调度给 plugin 的 async 任务(descriptor + 状态 + 调度时间)
//   - 后台 ExecutorService 执行:通过 contract.callCapability 调 plugin 的能力
//   - 状态机:pending → running → completed:<json> / failed:<error> / cancelled
//
// 设计:
//   - 全局单例(object)—所有 RealJnaSdkBridge 实例共享同一 registry + executor
//   - schedule_id 是全局递增 Long(AtomicLong)
//   - 任务详情用 ScheduledTask data class 持有
//   - 状态写入 immutable update function(便于并发安全)
//
// 线程安全:
//   - tasks:ConcurrentHashMap<Long, ScheduledTask>(AtomicReference 持有 value)
//   - idGenerator:AtomicLong
//   - executor:ScheduledExecutorService(单线程守护)

package com.muse.plugin.loader.jna

import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * 调度任务详情
 */
data class ScheduledTask(
    val id: Long,
    val descriptor: String,
    val createdAt: Long,
    var future: ScheduledFuture<*>? = null
) {
    /**
     * 当前状态(AtomicReference 保证 read/write 一致性)
     *
     * 取值:
     *   "pending"                   — 排队中
     *   "running"                   — 正在执行
     *   "completed:<json>"          — 已完成(json 是 plugin Capability_Invoke 输出)
     *   "cancelled"                 — 已取消
     *   "failed:<reason>"           — 执行失败
     */
    val status = AtomicReference("pending")
}

/**
 * ScheduledTaskRegistry — async 任务调度注册表(Sprint 28.8+)
 */
object ScheduledTaskRegistry {

    private const val TAG = "ScheduledTaskRegistry"

    private val idGenerator = AtomicLong(0)
    private val tasks = java.util.concurrent.ConcurrentHashMap<Long, ScheduledTask>()

    /**
     * 后台调度执行器(单线程 daemon)— 负责 fire scheduled task
     * 用 @Volatile 持有引用,允许 shutdown() 后重新创建(lazy re-init)
     */
    @Volatile
    private var executor: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "Muse-ScheduledTask").apply { isDaemon = true }
        }

    private fun ensureExecutor(): ScheduledExecutorService {
        val e = executor
        if (!e.isShutdown) return e
        // shutdown 后 re-init(测试场景 + process restart 后)
        val fresh = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "Muse-ScheduledTask").apply { isDaemon = true }
        }
        executor = fresh
        return fresh
    }

    /**
     * 注册 + 调度新任务
     *
     * @param descriptor task descriptor(plugin 输入 JSON)
     * @param dispatcher 一个 lambda 同步执行任务(Muse → plugin Capability_Invoke)
     *                    dispatcher 返 plugin 调用输出 string,或 null = 失败
     * @return schedule_id
     */
    fun schedule(
        descriptor: String,
        delayMs: Long,
        dispatcher: (String) -> String?
    ): Long {
        val task = ScheduledTask(
            id = idGenerator.incrementAndGet(),
            descriptor = descriptor,
            createdAt = System.currentTimeMillis()
        )
        tasks[task.id] = task
        Log.d(TAG, "schedule task ${task.id} (delay=${delayMs}ms, descriptor.len=${descriptor.length})")
        task.future = ensureExecutor().schedule({
            executeInternal(task, dispatcher)
        }, delayMs, TimeUnit.MILLISECONDS)
        return task.id
    }

    /**
     * 查状态 — 返回 status 字符串
     */
    fun poll(id: Long): String? = tasks[id]?.status?.get()

    /**
     * 取消任务
     *
     * @return 1 = 已取消;0 = 未找到 / 已执行结束(无法取消)
     */
    fun cancel(id: Long): Int {
        val task = tasks[id] ?: return 0
        val current = task.status.get()
        if (current == "cancelled" || current.startsWith("completed") || current.startsWith("failed")) {
            return 0
        }
        // pending: 直接抢锁(cas)cancelled
        val cancelled = task.status.compareAndSet(current, "cancelled")
        if (cancelled) {
            task.future?.cancel(false)
            Log.d(TAG, "cancelled task $id (was: $current)")
            return 1
        }
        // racing: 重新查
        return if (task.status.get() == "cancelled") 1 else 0
    }

    /**
     * 私有:执行 task 内 callback
     */
    private fun executeInternal(task: ScheduledTask, dispatcher: (String) -> String?) {
        // 检查是否已被取消
        if (task.status.get() == "cancelled") return
        task.status.set("running")
        try {
            val output = dispatcher(task.descriptor)
            task.status.set(
                if (output != null) "completed:$output" else "failed:plugin returned null"
            )
        } catch (e: Throwable) {
            Log.w(TAG, "task ${task.id} failed: ${e.message}", e)
            task.status.set("failed:${e.javaClass.simpleName}:${e.message?.take(80) ?: "unknown"}")
        }
    }

    /**
     * 关闭注册表(进程退出时调)— 测试和 cleanup 用
     * Sprint 28.8+:shutdown 后 ensureExecutor() 会 lazy 重建,所以 shutdown 不影响后续测试
     */
    fun shutdown() {
        executor.shutdown()
        tasks.clear()
    }
}