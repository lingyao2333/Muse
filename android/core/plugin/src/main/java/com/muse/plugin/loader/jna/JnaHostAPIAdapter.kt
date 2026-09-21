// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// JnaHostAPIAdapter — Sprint 28.4+ HostAPI C-ABI 注入层(Sprint 35+ 扩 host_schedule callback)
//
// 责任:把 Muse Kotlin HostAPI 接口暴露给外部 plugin(.so),让 plugin 可调:
//   - 安全存储(secureStore/secureLoad/secureDelete)
//   - 日志(log)
//   - 网络(net)— 受 NetPolicy 限制
//   - 调度(schedule)— Sprint 35+ 加 callback 同步回执
//   - 度量(metrics)
//   - 时间戳(now) / UUID / PersonaInfo
//
// C-ABI 设计(per Plugin SPI v1.2 §7 + Plugin-SPI-Protocol-Spec.md §3.5):
//   plugin 端通过 muse_plugin_entry 拿 host_handle,
//   然后用 host_handle 作为第一参数调下列函数(JNA Style):
//
//   host_log(host_handle, level, msg, msg_len, kv_count, kv_keys, kv_keys_lens, kv_values, kv_values_lens)
//   host_secure_store(host_handle, key, key_len, value, value_len) → int
//   host_secure_load(host_handle, key, key_len, value_out, len_out) → int (1=found)
//   host_secure_delete(host_handle, key, key_len) → int
//   host_now(host_handle) → int64_t
//   host_uuid(host_handle, buf_out, buf_len) → int (写入长度)
//   host_metrics(host_handle, name, name_len, value, kv_count, kv_keys, kv_keys_lens, kv_values, kv_values_lens)
//   host_persona_info(host_handle, persona_id_buf, id_len, persona_name_buf, name_len) → int
//   host_net(host_handle, policy_json, policy_len, req_json, req_len, response_buf, response_buf_len) → int
//   host_schedule(host_handle, delay_ms, task_json, task_json_len, user_data, callback) → int64_t
//     — Sprint 35+ 完整实现(Plugin → Muse 异步任务 + C function pointer callback 同步回执)
//
// 注:JNA Style 在 JVM 上通过反射式 Native.register() 可注册函数到
//   C 端可调用(镜像 sdkshared/host_api.go)。Sprint 28.4-35+ 落地:
//   - Kotlin adapter 把 HostAPI 10 个方法包装成可注册对象
//   - RealJnaSdkBridge.callInit 时为 plugin 分配 host_handle 并返回
//   - plugin 收到 host_handle 后可调 host_* 函数(Muse 端通过反射 invoke adapter)

package com.muse.plugin.loader.jna

import android.util.Log
import com.muse.plugin.HostAPI
import com.muse.plugin.LogLevel
import com.muse.plugin.NetPolicy
import com.muse.plugin.NetRequest
import com.muse.plugin.NetResponse
import com.muse.plugin.PersonaInfo
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * JnaHostAPIAdapter — 把 Muse HostAPI 暴露为 C-callable adapter
 *
 * 设计:每个 adapter 实例分配一个唯一 host_handle(plugin 看到的 opaque id),
 * adapter 内部用 ConcurrentHashMap<host_handle, HostAPI> 管理生命周期。
 *
 * Sprint 28.4 限制:
 *   - log/secureStore/Load/Delete/metrics/now/uuid/personaInfo 全部映射
 *   - net/schedule 留 Sprint 28.5+(涉及 callback 回调 + policy marshaling)
 *
 * 线程安全:adapter 通过 ConcurrentHashMap 管理 handle,
 *   plugin 在任意线程调 host_* 都是线程安全的(HostAPI 自己保证线程安全)。
 */
class JnaHostAPIAdapter(
    private val hostApi: HostAPI
) {

    /**
     * Sprint 28.5:JSON marshaling 用于 hostNet(NetPolicy / NetRequest / NetResponse)
     * ignoreUnknownKeys = true 允许 plugin 序列化扩展字段(forward compat)
     */
    private val json = Json { ignoreUnknownKeys = true }
    /**
     * host_handle 计数器 — 每次 allocateHandle() 自增
     * plugin 收到这个 handle 后,通过反向 invoke host_* 方法
     */
    private val handleCounter = AtomicLong(System.nanoTime())

    /**
     * host_handle → adapter 实例的映射
     * 多 adapter 同时存在时,plugin 调 host_*(handle) 路由到对应 adapter
     * (Sprint 28.4 单 adapter 场景,handle=1;Sprint 28.5+ 多 plugin 共享 adapter 时 handle 多)
     */
    private val handleToAdapter = ConcurrentHashMap<Long, JnaHostAPIAdapter>()

    /**
     * 分配新 host_handle(plugin 收到这个 id 用于 callback)
     */
    fun allocateHandle(): Long {
        val h = handleCounter.incrementAndGet()
        handleToAdapter[h] = this
        Log.d(TAG, "allocated host_handle=$h")
        return h
    }

    /**
     * 释放 host_handle(plugin shutdown 时调)
     */
    fun releaseHandle(host_handle: Long) {
        handleToAdapter.remove(host_handle)
        Log.d(TAG, "released host_handle=$host_handle, remaining=${handleToAdapter.size}")
    }

    /**
     * 验证 host_handle 仍有效(Sprint 28.5+ plugin callback 验证)
     */
    fun isValidHandle(host_handle: Long): Boolean =
        handleToAdapter.containsKey(host_handle)

    /**
     * Sprint 28.4 HostAPI 方法映射 — plugin 通过 JNA reflection invoke 这些方法
     * 全部 catch Throwable + log,plugin callback 失败不应 crash Muse
     */

    fun hostLog(
        host_handle: Long,
        level: Int,
        msgBytes: ByteArray?,
        msgLen: Int,
        kvCount: Int,
        kvKeys: Array<ByteArray?>?,
        kvValues: Array<ByteArray?>?
    ) {
        if (!isValidHandle(host_handle)) return
        try {
            val msg = msgBytes?.let { String(it, 0, msgLen, StandardCharsets.UTF_8) } ?: ""
            val logLevel = LogLevel.values().getOrNull(level) ?: LogLevel.INFO
            val kvPairs: Array<Pair<String, String>> = if (kvCount > 0 && kvKeys != null && kvValues != null) {
                Array(kvCount) { i ->
                    val k = kvKeys[i]?.let { String(it, StandardCharsets.UTF_8) } ?: ""
                    val v = kvValues[i]?.let { String(it, StandardCharsets.UTF_8) } ?: ""
                    k to v
                }
            } else emptyArray()
            hostApi.log(logLevel, msg, *kvPairs)
        } catch (e: Throwable) {
            Log.w(TAG, "hostLog failed: ${e.message}")
        }
    }

    fun hostSecureStore(
        host_handle: Long,
        keyBytes: ByteArray?,
        keyLen: Int,
        value: ByteArray?,
        valueLen: Int
    ): Int {
        if (!isValidHandle(host_handle)) return 0
        return try {
            val key = keyBytes?.let { String(it, 0, keyLen, StandardCharsets.UTF_8) } ?: return 0
            val v = value?.let { if (valueLen >= 0 && valueLen <= it.size) it.copyOfRange(0, valueLen) else it }
                ?: return 0
            if (hostApi.secureStore(key, v)) 1 else 0
        } catch (e: Throwable) {
            Log.w(TAG, "hostSecureStore failed: ${e.message}")
            0
        }
    }

    /**
     * secure_load result
     */
    data class SecureLoadResult(val value: ByteArray, val len: Int)

    fun hostSecureLoad(
        host_handle: Long,
        keyBytes: ByteArray?,
        keyLen: Int,
        valueOut: ByteBuffer?,
        lenOut: ByteBuffer?
    ): Int {
        if (!isValidHandle(host_handle)) return 0
        return try {
            val key = keyBytes?.let { String(it, 0, keyLen, StandardCharsets.UTF_8) } ?: return 0
            val v = hostApi.secureLoad(key) ?: return 0
            if (valueOut != null && lenOut != null) {
                valueOut.put(v)
                lenOut.putInt(v.size)
            }
            1
        } catch (e: Throwable) {
            Log.w(TAG, "hostSecureLoad failed: ${e.message}")
            0
        }
    }

    fun hostSecureDelete(
        host_handle: Long,
        keyBytes: ByteArray?,
        keyLen: Int
    ): Int {
        if (!isValidHandle(host_handle)) return 0
        return try {
            val key = keyBytes?.let { String(it, 0, keyLen, StandardCharsets.UTF_8) } ?: return 0
            if (hostApi.secureDelete(key)) 1 else 0
        } catch (e: Throwable) {
            Log.w(TAG, "hostSecureDelete failed: ${e.message}")
            0
        }
    }

    fun hostNow(host_handle: Long): Long {
        if (!isValidHandle(host_handle)) return 0L
        return try {
            hostApi.now()
        } catch (e: Throwable) {
            Log.w(TAG, "hostNow failed: ${e.message}")
            0L
        }
    }

    fun hostUuid(host_handle: Long, bufOut: ByteBuffer?, bufLen: Int): Int {
        if (!isValidHandle(host_handle)) return 0
        return try {
            val uuid = hostApi.uuid()
            val bytes = uuid.toByteArray(StandardCharsets.UTF_8)
            if (bufOut != null && bytes.size <= bufLen) {
                bufOut.put(bytes)
            }
            bytes.size
        } catch (e: Throwable) {
            Log.w(TAG, "hostUuid failed: ${e.message}")
            0
        }
    }

    fun hostMetrics(
        host_handle: Long,
        nameBytes: ByteArray?,
        nameLen: Int,
        value: Double,
        kvCount: Int,
        kvKeys: Array<ByteArray?>?,
        kvValues: Array<ByteArray?>?
    ) {
        if (!isValidHandle(host_handle)) return
        try {
            val name = nameBytes?.let { String(it, 0, nameLen, StandardCharsets.UTF_8) } ?: return
            val kvPairs: Array<Pair<String, String>> = if (kvCount > 0 && kvKeys != null && kvValues != null) {
                Array(kvCount) { i ->
                    val k = kvKeys[i]?.let { String(it, StandardCharsets.UTF_8) } ?: ""
                    val v = kvValues[i]?.let { String(it, StandardCharsets.UTF_8) } ?: ""
                    k to v
                }
            } else emptyArray()
            hostApi.metrics(name, value, *kvPairs)
        } catch (e: Throwable) {
            Log.w(TAG, "hostMetrics failed: ${e.message}")
        }
    }

    fun hostPersonaInfo(
        host_handle: Long,
        idBuf: ByteBuffer?,
        idBufLen: Int,
        nameBuf: ByteBuffer?,
        nameBufLen: Int
    ): Int {
        if (!isValidHandle(host_handle)) return 0
        return try {
            val info = hostApi.personaInfo()
            var written = 0
            if (idBuf != null) {
                val idBytes = info.personaId.toByteArray(StandardCharsets.UTF_8)
                if (idBytes.size <= idBufLen) {
                    idBuf.put(idBytes)
                    written += idBytes.size
                }
            }
            if (nameBuf != null) {
                val nameBytes = info.personaName.toByteArray(StandardCharsets.UTF_8)
                if (nameBytes.size <= nameBufLen) {
                    nameBuf.put(nameBytes)
                    written += nameBytes.size
                }
            }
            written
        } catch (e: Throwable) {
            Log.w(TAG, "hostPersonaInfo failed: ${e.message}")
            0
        }
    }

    /**
     * Sprint 28.5 hostNet 实装 — 通过 JSON marshaling 把 NetPolicy + NetRequest
     * 传给 Muse HostAPI.net(),响应序列化回 JSON。
     *
     * C-ABI:
     *   int host_net(host_handle, policy_json, policy_len, req_json, req_len,
     *                response_buf, response_buf_len) → int (写入字节数)
     *
     * @param policyJsonBytes NetPolicy JSON 序列化字节(允许 hosts / schemes / maxBytes / timeoutMs)
     * @param policyJsonLen NetPolicy JSON 字节长度
     * @param reqJsonBytes NetRequest JSON(method / url / headers / body)
     * @param reqJsonLen NetRequest JSON 字节长度
     * @param responseBuf 响应 JSON 输出 buffer(null = 仅返回字节数)
     * @param responseBufLen buffer 长度
     * @return 写入字节数(响应 JSON 长度),0 = 错误
     *
     * 异常路径:
     *   - invalid handle → 0
     *   - policy/req JSON 解析失败 → 0
     *   - responseBuf 不够大 → 不写入,只返回字节数(让 caller 重新分配)
     *   - hostApi.net() 抛异常 → 0 + Log.w
     */
    fun hostNet(
        host_handle: Long,
        policyJsonBytes: ByteArray?,
        policyJsonLen: Int,
        reqJsonBytes: ByteArray?,
        reqJsonLen: Int,
        responseBuf: ByteBuffer?,
        responseBufLen: Int
    ): Int {
        if (!isValidHandle(host_handle)) return 0
        return try {
            val policyJson = policyJsonBytes?.let { String(it, 0, policyJsonLen, StandardCharsets.UTF_8) }
                ?: return 0
            val reqJson = reqJsonBytes?.let { String(it, 0, reqJsonLen, StandardCharsets.UTF_8) }
                ?: return 0

            // Deserialize policy + request
            val policy = json.decodeFromString(
                com.muse.plugin.NetPolicy.serializer(),
                policyJson
            )
            val req = json.decodeFromString(
                com.muse.plugin.NetRequest.serializer(),
                reqJson
            )

            // Call HostAPI.net — 受限网络策略强制校验
            val resp = hostApi.net(policy, req)

            // Serialize response to JSON
            val respJson = json.encodeToString(
                com.muse.plugin.NetResponse.serializer(),
                resp
            )
            val respBytes = respJson.toByteArray(StandardCharsets.UTF_8)

            // 写 buffer(可选 — 不够大就只返回字节数)
            if (responseBuf != null && respBytes.size <= responseBufLen) {
                responseBuf.put(respBytes)
            }
            respBytes.size
        } catch (e: Throwable) {
            Log.w(TAG, "hostNet failed: ${e.message}", e)
            0
        }
    }

    fun hostSchedule(
        host_handle: Long,
        taskDescriptorBytes: ByteArray?,
        taskDescriptorLen: Int
    ): Long {
        // Sprint 35+:兼容旧 C-ABI(无 delay_ms / callback / user_data)。
        // 从 taskDescriptor JSON 里 regex 提取 delay_ms,callback = null。
        // 新 plugin 应当用 hostScheduleWithCallback 显式传 delay_ms + callback。
        if (!isValidHandle(host_handle)) return 0L
        return try {
            val descriptor = taskDescriptorBytes?.let {
                String(it, 0, taskDescriptorLen, StandardCharsets.UTF_8)
            } ?: return 0L
            val delayMs = extractDelayMs(descriptor) ?: 0L
            hostApi.scheduleDelayedWithCallback(descriptor, delayMs, null, null)
        } catch (e: Throwable) {
            Log.w(TAG, "hostSchedule failed: ${e.message}")
            0L
        }
    }

    /**
     * Sprint 35+:host_schedule 完整 C-ABI 实现(per docs/Plugin-SPI-Protocol-Spec.md §3.5)
     *
     *   int64_t host_schedule(int64_t host_handle, int delay_ms,
     *                         const char* task_json, int task_json_len,
     *                         void* user_data,
     *                         host_schedule_callback_t callback)
     *
     * 行为:
     *   1. 校验 handle 有效
     *   2. 解析 task_json 为 descriptor(UTF-8 NUL-terminated safe)
     *   3. 调 hostApi.scheduleDelayedWithCallback 注册 + 异步调度
     *   4. ScheduledTaskRegistry 在 executor 线程上 fire task,完成后 invoke callback
     *
     * @param host_handle handle from Plugin_Init
     * @param delayMs 延迟毫秒(0=立即)
     * @param taskDescriptorBytes task descriptor JSON(§4.12 ScheduleTask 字段对齐)
     * @param taskDescriptorLen task JSON 字节数
     * @param userData opaque pointer(callback invoke 时原样回传,可为 null)
     * @param callback C function pointer(Muse 完成后 invoke,可为 null)
     * @return schedule_id(>0 成功);0 = 失败(handle 无效 / descriptor null)
     */
    fun hostScheduleWithCallback(
        host_handle: Long,
        delayMs: Int,
        taskDescriptorBytes: ByteArray?,
        taskDescriptorLen: Int,
        userData: com.sun.jna.Pointer?,
        callback: HostScheduleCallback?
    ): Long {
        if (!isValidHandle(host_handle)) return 0L
        return try {
            val descriptor = taskDescriptorBytes?.let {
                String(it, 0, taskDescriptorLen, StandardCharsets.UTF_8)
            } ?: return 0L
            hostApi.scheduleDelayedWithCallback(
                descriptor,
                delayMs.toLong(),
                callback,
                userData
            )
        } catch (e: Throwable) {
            Log.w(TAG, "hostScheduleWithCallback failed: ${e.message}", e)
            0L
        }
    }

    /**
     * 从 taskDescriptor JSON 提取 delay_ms 字段(Sprint 28.8+ 兼容)
     * 找不到返 0L
     */
    private fun extractDelayMs(descriptor: String): Long? {
        val match = Regex("\"delay_ms\"\\s*:\\s*(\\d+)").find(descriptor)
        return match?.groupValues?.get(1)?.toLongOrNull()
    }

    /**
     * 取消已调度的 task
     *
     * @return 1 = 已取消;0 = 未找到 / 已完成 / 失败
     */
    fun hostCancelSchedule(host_handle: Long, schedule_id: Long): Int {
        if (!isValidHandle(host_handle)) return 0
        return try {
            // HostAPI.cancelScheduled 已经返 Int(1=cancelled, 0=not found/finished),直接返回
            hostApi.cancelScheduled(schedule_id)
        } catch (e: Throwable) {
            Log.w(TAG, "hostCancelSchedule failed: ${e.message}")
            0
        }
    }

    /**
     * 轮询 schedule 状态 — 写入 statusBuf
     *
     * @return 写入字节数(or 0 = not found / error)
     */
    fun hostPollSchedule(
        host_handle: Long,
        schedule_id: Long,
        statusBuf: ByteBuffer?,
        statusBufLen: Int
    ): Int {
        if (!isValidHandle(host_handle)) return 0
        return try {
            val status = hostApi.pollScheduled(schedule_id) ?: return 0
            val bytes = status.toByteArray(StandardCharsets.UTF_8)
            if (statusBuf != null && bytes.size <= statusBufLen) {
                statusBuf.put(bytes)
            }
            bytes.size
        } catch (e: Throwable) {
            Log.w(TAG, "hostPollSchedule failed: ${e.message}")
            0
        }
    }

    /**
     * 关闭 adapter — 释放所有 handle
     */
    fun close() {
        val size = handleToAdapter.size
        handleToAdapter.clear()
        Log.d(TAG, "JnaHostAPIAdapter closed, released $size handles")
    }

    companion object {
        private const val TAG = "JnaHostAPIAdapter"
    }
}