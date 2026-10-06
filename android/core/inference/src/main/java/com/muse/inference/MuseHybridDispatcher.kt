// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseHybridDispatcher — Muse 端 HybridProvider 调度器
//
// 设计决策(v45.29 Sprint 26 澄清):
//   本类**不是**鸿元 GAP-1 `RegisterHybridDispatcher` C-ABI 的 Muse 端 wrap。
//   而是 Muse 端**有意独立实装**的 dispatcher,原因如下:
//
//   1. **鸿元 GAP-1 dispatcher 是 Go-side 单进程**:`HongyuanSDK_RegisterHybridDispatcher`
//      注册的 HybridDispatcher 在鸿元 sdkshared 内的 goroutine 跑,
//      `HongyuanSDK_HybridComplete` 实际是 `d.Dispatch(...)` 内部调用,
//      **不会**回调到 Muse Kotlin providers。
//
//   2. **SOP §3.3 明确"3-path routing由 Muse InferenceRouter 保留"**:
//      fast_path / orchestration / cloud 三路降级由 Muse `InferenceRouter.fallback()`
//      管理,不在鸿元 dispatcher 层。
//
//   3. **MuseCacheProvider / MuseLocalProvider / HongyuanRemoteProvider 是 Muse 端业务**:
//      cache 用 Room MemoryItem Top-K、local 用 MuseLocalProvider(llama.cpp)、
//      remote 经基座 GAP-1.5 真 provider 直连厂商(用户 BYO key)。
//
// 因此本类保持 Muse 自实现,与 GAP-1 C-ABI(在 `HongyuanV45Native.kt` 中保留声明
// 以满足黄金契约面 78 export 完整,remote 档经 HybridComplete C-ABI 实际使用)。
//
// 云端档沿革:2026-09-29 上半日随"MuseCloud 不绑定不转发"决策退役
// (:core:remote / MuseRemoteProvider 删除);同日下半日以**基座直连 BYO**
// 语义回归——用户自填厂商 key + 确认模型名,推理流量设备直连厂商,
// 不经任何中间转发方。HybridMode 枚举保留对齐鸿元 `sdkshared/hybrid.go`。
//
// 详细 SOP 见 docs/Muse-鸿元-双向联调-CABI-SOP.md §3.3。

package com.muse.inference

import com.hongyuan.sdk.v45.HybridRemoteException
import com.muse.cache.MuseCacheProvider
import com.muse.local.MuseLocalProvider
import com.muse.protocol.HybridResponse
import com.muse.protocol.hongyuan.HongyuanHybridProvider
import com.muse.protocol.hongyuan.HybridRequest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Muse 端 HybridDispatcher
 *
 * 持有 cache / local / remote 三 provider(2026-09-29 云端档回归:基座直连 BYO)
 *
 * 短期:Muse 内部调度(本类)
 * 长期:等鸿元 GAP-1 上线 → 改注入到鸿元 SDK HybridDispatcher,本类变成薄壳
 */
@Singleton
class MuseHybridDispatcher @Inject constructor(
    private val cacheProvider: MuseCacheProvider,
    private val localProvider: MuseLocalProvider,
    private val remoteProvider: HongyuanRemoteProvider,
) {
    /**
     * 同步调度入口
     *
     * @param mode 0=Auto / 1=Online / 2=Offline / 3=OfflineFirst / 4=OnlineFirst
     * @return 第一个 provider 返回的 HybridResponse(null = 都 miss/error)
     */
    suspend fun dispatch(request: HybridRequest): HybridResponse? {
        val order = providerOrder(request.mode)
        var lastError: Throwable? = null

        for (provider in order) {
            if (!provider.available()) continue

            val response = try {
                provider.complete(request)
            } catch (e: Throwable) {
                // HybridRemoteException = 用户显式启用的云端档被上游真拒绝
                // (401/429/欠费)—— 必须透传给 UI,不允许静默降级成 Echo 正文
                if (e is HybridRemoteException) throw e
                lastError = e
                null
            }
            if (response != null) {
                return response
            }
        }

        if (lastError != null) {
            // 上层(FastPathBackend)捕获并决策降级
            throw lastError
        }
        return null
    }

    /**
     * 流式调度(短期 Muse 端走 local 同步路径模拟,等 GAP-1 + streaming C-ABI)
     */
    fun dispatchStream(request: HybridRequest): Flow<String> = flow {
        val resp: HybridResponse? = dispatch(request)
        if (resp == null) return@flow
        emit((resp as HybridResponse.Success).output)
    }

    /**
     * Sprint 59 GAP-1.6:真·流式调度。
     *
     * 按 providerOrder 依次尝试:
     *  - StreamCapableProvider(云端直连档)→ 真·增量流
     *  - 其余 provider(cache/local)→ 单发(一次 Delta + Completed)
     *  - 首个产生输出的 provider 胜出;流中失败时已输出部分按 Completed 下发
     *    (保持 UI/记忆一致),未输出则降级下一 provider。
     */
    fun dispatchStreamEvents(request: HybridRequest): Flow<StreamUpdate> = flow {
        for (provider in providerOrder(request.mode)) {
            if (!provider.available()) continue

            val streamFlow = (provider as? StreamCapableProvider)?.streamChunks(request)
            if (streamFlow != null) {
                val start = System.currentTimeMillis()
                val sb = StringBuilder()
                try {
                    streamFlow.collect { chunk ->
                        sb.append(chunk)
                        emit(StreamUpdate.Delta(chunk))
                    }
                    emit(StreamUpdate.Completed(InferenceResponse(
                        path = InferencePath.FAST_PATH,
                        content = sb.toString(),
                        tokensUsed = 0,
                        inferenceTimeMs = System.currentTimeMillis() - start,
                        source = "remote-hongyuan",
                    )))
                    return@flow
                } catch (e: Throwable) {
                    // 云端真错误透传(与 dispatch 同语义);已输出部分保留在
                    // streamingText 由上层错误横幅补充说明
                    if (e is HybridRemoteException) throw e
                    if (sb.isNotEmpty()) {
                        emit(StreamUpdate.Completed(InferenceResponse(
                            path = InferencePath.FAST_PATH,
                            content = sb.toString(),
                            tokensUsed = 0,
                            inferenceTimeMs = System.currentTimeMillis() - start,
                            source = "remote-hongyuan",
                        )))
                        return@flow
                    }
                    continue
                }
            }

            val response = try {
                provider.complete(request)
            } catch (e: Throwable) {
                if (e is HybridRemoteException) throw e
                null
            }
            if (response is HybridResponse.Success) {
                emit(StreamUpdate.Delta(response.output))
                emit(StreamUpdate.Completed(InferenceResponse(
                    path = InferencePath.FAST_PATH,
                    content = response.output,
                    tokensUsed = 0,
                    inferenceTimeMs = response.latencyMs.toLong(),
                    source = response.source,
                )))
                return@flow
            }
        }
    }

    /**
     * provider 顺序(对齐基座 v40 hybrid mode 矩阵):
     *   OFFLINE:cache → local(PRIVATE/断网,禁云)
     *   其它:cache → local → remote(offline-first,云端档可用时本地先行)
     * remote 不可用(用户未启用/未配置/.so 未加载)时被 available() 门禁自然跳过
     */
    private fun providerOrder(mode: Int): List<HongyuanHybridProvider> = when (mode) {
        HybridMode.OFFLINE.value -> listOf(cacheProvider, localProvider)
        else -> listOf(cacheProvider, localProvider, remoteProvider)
    }

    /**
     * 当前 dispatcher 状态(UI 显示用)
     */
    fun status(): DispatcherStatus = DispatcherStatus(
        cacheAvailable = cacheProvider.available(),
        cacheName = cacheProvider.name(),
        localAvailable = localProvider.available(),
        localName = localProvider.name(),
        remoteAvailable = remoteProvider.available(),
        remoteName = remoteProvider.name(),
    )
}

/**
 * HybridMode 枚举(对齐鸿元 `sdkshared/hybrid.go`)
 */
enum class HybridMode(val value: Int) {
    AUTO(0),
    ONLINE(1),
    OFFLINE(2),
    OFFLINE_FIRST(3),
    ONLINE_FIRST(4),
}

/**
 * Dispatcher 状态(供 推理状态屏 显示)
 */
data class DispatcherStatus(
    val cacheAvailable: Boolean,
    val cacheName: String,
    val localAvailable: Boolean,
    val localName: String,
    val remoteAvailable: Boolean,
    val remoteName: String,
)
