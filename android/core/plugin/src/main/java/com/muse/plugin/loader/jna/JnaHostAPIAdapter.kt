// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// JnaHostAPIAdapter — Sprint 28.4 HostAPI C-ABI 注入层
//
// 责任:把 Muse Kotlin HostAPI 接口暴露给外部 plugin(.so),让 plugin 可调:
//   - 安全存储(secureStore/secureLoad/secureDelete)
//   - 日志(log)
//   - 网络(net)— 受 NetPolicy 限制
//   - 调度(schedule)
//   - 度量(metrics)
//   - 时间戳(now) / UUID / PersonaInfo
//
// C-ABI 设计(per Plugin SPI v1.2 §7):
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
//   host_net + host_schedule 留 Sprint 28.5+ work(涉及 callback marshaling)
//
// 注:JNA Style 在 JVM 上通过反射式 Native.register() 可注册函数到
//   C 端可调用(镜像 sdkshared/host_api.go)。本 Sprint 28.4 落地:
//   - Kotlin adapter 把 HostAPI 9 个方法包装成可注册对象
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
     * Sprint 28.5+ 预留:
     * - host_net(host_handle, policy, req) → response:涉及 NetPolicy marshaling
     * - host_schedule(host_handle, callback_fn) → schedule_id:涉及 callback 跨语言调用
     *
     * 当前实现占位:plugin 可调但返回 error code
     */
    fun hostNet(host_handle: Long, policy: NetPolicy?, req: NetRequest?): NetResponse? {
        if (!isValidHandle(host_handle)) return null
        return try {
            if (policy == null || req == null) null else hostApi.net(policy, req)
        } catch (e: Throwable) {
            Log.w(TAG, "hostNet failed: ${e.message}")
            null
        }
    }

    fun hostSchedule(host_handle: Long): Int {
        // Sprint 28.5+ 实装 callback 跨语言 marshaling
        Log.w(TAG, "hostSchedule called but not yet implemented (Sprint 28.5+)")
        return -1  // error code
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