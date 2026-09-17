// SPDX-License-Identifier: Hongyuan-Core-1.0
// Copyright (c) 2026 Hongyuan Team

// JNA 直连实现(2026-09-07 落地,替代 2026-08-24 审计的 JNI 模板态)
//
// 与模板态的差异:
//   1. 不再使用 external fun / System.loadLibrary —— Go c-shared 导出的是裸 C 名
//      (HongyuanSDK_*),JNA 可直接按符号名绑定,无需 Java_com_hongyuan_sdk_* JNI 桥。
//   2. 返回 char* 一律映射为 JNA Pointer 而非 String:String 编组会在返回瞬间拷贝,
//      丢失指针身份,无法执行 CStringIsOwned/FreeCString 内存契约。
//   3. 读取策略:先 getString(0,"UTF-8") 拷入 JVM,再按 CStringIsOwned 返回值决定
//      是否 FreeCString —— cstrConst(静态缓存)不释放,cstrOwned(malloc)必须释放。
//
// 库名:libPath 传 JNA 库名或路径。
//   - Android(AAR):传 "hongyuan-sdk" → System.loadLibrary("hongyuan-sdk") 命中
//     AAR jniLibs 内的 libhongyuan-sdk.so;
//   - 桌面 JVM 测试:传 DLL/SO 绝对路径(不带扩展名,JNA 按平台补全)。
//
// 依赖:net.java.dev.jna:jna:5.14.0(AAR 已随包发布 jnidispatch native)。

package com.hongyuan.sdk

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.muse.protocol.HybridResponse
import kotlinx.serialization.json.Json

/**
 * 错误类型
 */
sealed class HongyuanError(message: String) : RuntimeException(message) {
    object HandleInvalid : HongyuanError("handle invalid")
    object SubscriptionNotFound : HongyuanError("subscription not found")
    data class InitFailed(val code: Int) : HongyuanError("init failed: $code")
    object CStringError : HongyuanError("cstring error")
}

/**
 * C-ABI 直连层。签名与 dist/libhongyuan-sdk-android.h 一一对应;
 * char* 返回值用 Pointer 保留指针身份,由 readCString 统一执行内存契约。
 */
@Suppress("FunctionName", "unused")
internal interface HongyuanNative : Library {
    fun HongyuanSDK_Version(): Pointer?
    fun HongyuanSDK_New(apiKey: String, baseURL: String): Long
    fun HongyuanSDK_Close(handle: Long)
    fun HongyuanSDK_Init(handle: Long, configJSON: String): Int
    fun HongyuanSDK_AgentRun(handle: Long, input: String): Pointer?
    fun HongyuanSDK_Complete(handle: Long, prompt: String): Pointer?
    fun HongyuanSDK_RunStream(handle: Long, input: String): Pointer?
    fun HongyuanSDK_StreamDone(handle: Long): Int
    fun HongyuanSDK_StreamReset(handle: Long)
    fun HongyuanSDK_SubscribeEvent(handle: Long, eventName: String): Long
    fun HongyuanSDK_UnsubscribeEvent(handle: Long, subscriptionID: Long): Int
    fun HongyuanSDK_PollEvent(handle: Long): Pointer?
    fun HongyuanSDK_MemoryStore(handle: Long, key: String, value: String): Int
    fun HongyuanSDK_MemoryRetrieve(handle: Long, key: String): Pointer?
    fun HongyuanSDK_MemoryDelete(handle: Long, key: String): Int
    fun HongyuanSDK_MemoryEdit(handle: Long, key: String, value: String, provenanceJSON: String): Int
    fun HongyuanSDK_BulkMemoryStore(handle: Long, jsonArray: String): Int
    fun HongyuanSDK_BulkMemoryRetrieve(handle: Long, keyPattern: String, limit: Int): Pointer?
    fun HongyuanSDK_GetLastError(handle: Long): Pointer?
    fun HongyuanSDK_ClearLastError(handle: Long)
    fun HongyuanSDK_GetStatus(): Pointer?
    fun HongyuanSDK_VerifyIntegrity(): Int
    fun HongyuanSDK_RunWithSandboxMode(handle: Long, mode: String): Int
    fun HongyuanSDK_CStringIsOwned(p: Pointer): Int
    fun HongyuanSDK_FreeCString(p: Pointer)
    fun HongyuanSDK_GetBundleMetadata(): Pointer?
    fun HongyuanSDK_GetBundleVersion(): Pointer?
    fun HongyuanSDK_RegisterCallback(handle: Long, eventName: String, maxQueueLen: Int): Long
    fun HongyuanSDK_UnregisterCallback(handle: Long, callbackID: Long): Int
    fun HongyuanSDK_PumpCallbacks(handle: Long, callbackID: Long, timeoutMs: Int, outJSON: ByteArray?, outJSONLen: Int): Int
    fun HongyuanSDK_GetCallbackInfo(handle: Long, callbackID: Long, outInfo: ByteArray?): Int
    fun HongyuanSDK_HybridComplete(prefix: String, input: String, mode: Int): Pointer?
}

/**
 * SDK 顶层 client
 *
 * @param libPath JNA 库名(AAR 场景传 "hongyuan-sdk")或库文件路径(桌面测试传
 *                DLL/SO 绝对路径,不带扩展名)。
 */
class HongyuanSDK(libPath: String) {
    private val native: HongyuanNative = Native.load(libPath, HongyuanNative::class.java)

    /**
     * 取 SDK 版本
     */
    fun version(): String = readCString(native, native.HongyuanSDK_Version()) ?: throw HongyuanError.CStringError

    /**
     * 取 bundle metadata JSON
     */
    fun bundleMetadata(): String =
        readCString(native, native.HongyuanSDK_GetBundleMetadata()) ?: throw HongyuanError.CStringError

    /**
     * 取 bundle version
     */
    fun bundleVersion(): String =
        readCString(native, native.HongyuanSDK_GetBundleVersion()) ?: throw HongyuanError.CStringError

    /**
     * 取运行状态 JSON(全局,不依赖 instance)
     */
    fun getStatus(): String =
        readCString(native, native.HongyuanSDK_GetStatus()) ?: throw HongyuanError.CStringError

    /**
     * 安全自检:返回 0 = 环境可信
     */
    fun verifyIntegrity(): Int = native.HongyuanSDK_VerifyIntegrity()

    /**
     * 创建 instance
     */
    fun newInstance(apiKey: String, baseURL: String): HongyuanInstance {
        val h = native.HongyuanSDK_New(apiKey, baseURL)
        if (h == 0L) throw HongyuanError.HandleInvalid
        return HongyuanInstance(native, h)
    }

    fun close() {
        // JNA / OS 负责库卸载,无需显式 unload
    }
}

/**
 * 读取返回的 char* 并执行 cstring 内存契约:
 * 先拷贝进 JVM,再按 CStringIsOwned 决定是否 FreeCString。
 * null 透传(模板语义:null = 无事件等)。
 *
 * 顶级 internal 函数(非 extension),显式接收 native 实例,
 * 避免 private 字段在 extension receiver 上不可见导致作用域不可解析。
 */
internal fun readCString(native: HongyuanNative, p: Pointer?): String? {
    if (p == null) return null
    val s = p.getString(0, "UTF-8")
    if (native.HongyuanSDK_CStringIsOwned(p) != 0) native.HongyuanSDK_FreeCString(p)
    return s
}

/**
 * SDK instance wrapper
 */
class HongyuanInstance internal constructor(
    private val native: HongyuanNative,
    internal val handle: Long,
) : AutoCloseable {
    /**
     * JSON config 初始化
     */
    fun init(configJSON: String) {
        val r = native.HongyuanSDK_Init(handle, configJSON)
        if (r != 0) throw HongyuanError.InitFailed(r)
    }

    /**
     * 同步跑 1 个 agent run
     */
    fun agentRun(input: String): String =
        readCString(native, native.HongyuanSDK_AgentRun(handle, input)) ?: throw HongyuanError.CStringError

    /**
     * 同步单次补全
     */
    fun complete(prompt: String): String =
        readCString(native, native.HongyuanSDK_Complete(handle, prompt)) ?: throw HongyuanError.CStringError

    /**
     * Hybrid Mode 调度调用(Phase E 实装)
     *
     * 调用基座 C-ABI `HongyuanSDK_HybridComplete(prefix, input, mode)`:
     *   - prefix: 如 "hybrid:offline-only"
     *   - mode: 0=auto / 1=online-only / 2=offline-only / 3=offline-first / 4=online-first
     *
     * **返回原始 C 字符串**(让调用方解析):
     *   - Phase E 后(grandSource hybrid.go 含 JSON 序列化):返回 `{"output":"...","source":"local",...}`
     *   - Phase C 旧版(当前 libhongyuan-sdk-android.so 9.19 MB Sep 4 编译):返回
     *     "Echo[N]: {prompt} [nonce:xxx]"(AgentRun mock)或 "error: hybrid dispatcher not configured"
     *
     * 错误:基座返回 null/empty → 抛 HongyuanError.CStringError
     *
     * 调用方:Muse `FastPathBackend` 用 `HybridResponse.parseFromCString(rawString)`
     * 解析 3 种格式:Success(JSON)/ Echo(Phase C mock)/ Error(dispatcher 未配置等)
     */
    fun hybridComplete(prefix: String, input: String, mode: Int): String {
        val ptr = native.HongyuanSDK_HybridComplete(prefix, input, mode)
            ?: throw HongyuanError.CStringError
        return readCString(native, ptr) ?: throw HongyuanError.CStringError
    }

    /**
     * 流式 chunk
     */
    fun runStream(input: String): String =
        readCString(native, native.HongyuanSDK_RunStream(handle, input)) ?: throw HongyuanError.CStringError

    /**
     * 流是否结束
     */
    fun streamDone(): Boolean = native.HongyuanSDK_StreamDone(handle) != 0

    /**
     * 重置 stream cursor
     */
    fun streamReset() {
        native.HongyuanSDK_StreamReset(handle)
    }

    /**
     * 订阅事件,返回 subscription ID
     */
    fun subscribeEvent(eventName: String): Long =
        native.HongyuanSDK_SubscribeEvent(handle, eventName)

    /**
     * 取消订阅。返回:
     *   0 = 成功;1 = 订阅不存在;2 = handle 失效
     */
    fun unsubscribeEvent(subID: Long): Int =
        native.HongyuanSDK_UnsubscribeEvent(handle, subID)

    /**
     * 拉取事件
     */
    fun pollEvent(): String? = readCString(native, native.HongyuanSDK_PollEvent(handle))

    // ===== 记忆引擎(Muse memory.backend: hongyuan 的消费面) =====

    /**
     * 存一条记忆。返回 0 = 成功
     */
    fun memoryStore(key: String, value: String): Int =
        native.HongyuanSDK_MemoryStore(handle, key, value)

    /**
     * 取一条记忆;不存在返回 null
     */
    fun memoryRetrieve(key: String): String? =
        readCString(native, native.HongyuanSDK_MemoryRetrieve(handle, key))

    /**
     * 删除一条记忆。返回 0 = 成功
     */
    fun memoryDelete(key: String): Int =
        native.HongyuanSDK_MemoryDelete(handle, key)

    /**
     * 编辑记忆并登记 provenance。返回 0 = 成功
     */
    fun memoryEdit(key: String, value: String, provenanceJSON: String): Int =
        native.HongyuanSDK_MemoryEdit(handle, key, value, provenanceJSON)

    /**
     * 批量入库。jsonArray 格式:[{"key":"a","value":"1"}, ...]
     * 返回:
     *   0 = 全部成功;1 = JSON 错;2 = handle 失效;
     *   3 = 空 / 缺 key;4 = 部分失败(GetLastError 取详情)
     */
    fun bulkMemoryStore(jsonArray: String): Int =
        native.HongyuanSDK_BulkMemoryStore(handle, jsonArray)

    /**
     * 批量检索。pattern 支持尾随 * 通配("user.*")。limit <= 0 表示无限制。
     * 返回 JSON array of {key,value};无匹配返回 "[]"。
     */
    fun bulkMemoryRetrieve(pattern: String, limit: Int = 0): String? =
        readCString(native, native.HongyuanSDK_BulkMemoryRetrieve(handle, pattern, limit))

    // ===== 沙箱 =====

    /**
     * 设置工具沙箱模式(SPEC §8:沙箱内跑工具调用)
     */
    fun runWithSandboxMode(mode: String): Int =
        native.HongyuanSDK_RunWithSandboxMode(handle, mode)

    // ===== v40.2.0: Per-callback Queue =====

    /**
     * 注册事件 callback,返回 callback_id(> 0);失败返回 0。
     * maxQueueLen <= 0 走默认 256。
     */
    fun registerCallback(eventName: String, maxQueueLen: Int = 0): Long =
        native.HongyuanSDK_RegisterCallback(handle, eventName, maxQueueLen)

    /**
     * 取消 callback 注册。返回:
     *   0 = 成功;1 = id 不存在;2 = handle 失效
     */
    fun unregisterCallback(callbackID: Long): Int =
        native.HongyuanSDK_UnregisterCallback(handle, callbackID)

    /**
     * 业务侧主动拉 callback 事件。
     * timeoutMs:0 = 非阻塞;>0 = 阻塞等待 ms
     * 返回:
     *   0 = 拿到事件(写入 buffer)
     *   1 = 无事件
     *   2 = handle 失效
     *   3 = id 不存在
     *   < 0 = buffer 太小
     */
    fun pumpCallbacks(callbackID: Long, timeoutMs: Int, buffer: ByteArray): Int =
        native.HongyuanSDK_PumpCallbacks(handle, callbackID, timeoutMs, buffer, buffer.size)

    /**
     * 拉 callback 事件便捷版(默认 buffer 4096)。
     * 返回 null 表示无事件 / 失败。
     */
    fun pumpCallbackJSON(callbackID: Long, timeoutMs: Int = 0, bufferSize: Int = 4096): String? {
        val buf = ByteArray(bufferSize)
        val rc = pumpCallbacks(callbackID, timeoutMs, buf)
        if (rc == 0) {
            // 找 NUL 终止位
            val end = buf.indexOf(0)
            return if (end >= 0) String(buf, 0, end, Charsets.UTF_8)
            else String(buf, 0, buf.size, Charsets.UTF_8)
        }
        return null
    }

    /**
     * 取 callback 注册元信息。outInfo 为 caller 分配的 ByteArray(至少 88 字节),
     * JNA 按引用传递并在调用后回拷内容。
     * 结构布局见 dist/libhongyuan-sdk-android.h 的 HongyuanCallbackInfo:
     *   callback_id(8) + event_name[64] + pending_count(4) + total_fired(4) + registered_at_ms(8)
     * 返回:0=成功;1=id 不存在;2=handle 失效;3=outInfo 空
     */
    fun getCallbackInfo(callbackID: Long, outInfo: ByteArray): Int =
        native.HongyuanSDK_GetCallbackInfo(handle, callbackID, outInfo)

    // ===== 错误处理 =====

    /**
     * 取最后一个错误;无错误返回空串
     */
    fun getLastError(): String =
        readCString(native, native.HongyuanSDK_GetLastError(handle)) ?: ""

    /**
     * 清空错误
     */
    fun clearLastError() {
        native.HongyuanSDK_ClearLastError(handle)
    }

    override fun close() {
        native.HongyuanSDK_Close(handle)
    }
}
