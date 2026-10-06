// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// HongyuanRemoteProvider — 云端档 provider(基座直连 BYO,2026-09-29 回归)
//
// 与已删除的 MuseRemoteProvider(经 MuseCloud 转发,Sprint 42-54)的本质区别:
//   推理流量从设备直连厂商 API(经鸿元基座 GAP-1.5 真 provider),
//   用户自填 API key(Keystore 加密),MuseCloud 全程不参与。
//
// 三层调度角色(基座 hybrid.go v40 原始设计):
//   cache(零延迟)→ 端侧 distill(~100ms)→ 在线主力大模型(~1-3s)
//   在线档是质量主力而非兜底;Muse 默认 offline-first 模式下本地先行,
//   本地 miss/error 时由本 provider 承接。
//
// 防御双层(PRIVATE 永远不出设备):
//   1. FastPathBackend:PRIVATE/isOffline → mode=OFFLINE(dispatcher 槽位序不含 remote)
//   2. 本类 complete() 第一行:isPrivate → return null(即使被错误路由也不发请求)
//
// 可用性三条件(缺一即降级本地,用户无感):
//   - 用户在设置页显式启用(config.enabled,云端默认关闭 opt-in)
//   - BYO 配置完整(vendor/model + api_key)
//   - 鸿元 native .so 加载成功(JnaHongyuanHybridDispatcherClient.createOrNull)

package com.muse.inference

import android.util.Log
import com.hongyuan.sdk.v45.HybridRemoteSlot
import com.hongyuan.sdk.v45.JnaHongyuanHybridDispatcherClient
import com.muse.local.ByoCloudConfigStore
import com.muse.protocol.HybridResponse
import com.muse.protocol.hongyuan.HongyuanHybridProvider
import com.muse.protocol.hongyuan.HybridRequest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

@Singleton
class HongyuanRemoteProvider @Inject constructor(
    private val store: ByoCloudConfigStore,
) : HongyuanHybridProvider, StreamCapableProvider {

    /** native .so 加载与 SDK instance 惰性创建;失败(如无 lib)保持 null → 永远不可用 */
    private val client: JnaHongyuanHybridDispatcherClient? by lazy {
        JnaHongyuanHybridDispatcherClient.createOrNull()
    }

    /** remote 槽是否已向基座注册(进程内一次;配置变更后置 false 重新注册) */
    @Volatile
    private var registered = false

    override fun name(): String =
        "muse-remote-hongyuan-" + (store.config.value.vendor.ifBlank { "unconfigured" })

    override fun available(): Boolean {
        val cfg = store.config.value
        if (!cfg.enabled) return false
        if (cfg.vendor.isBlank() || cfg.model.isBlank()) return false
        if (!store.hasApiKey() && cfg.vendor != "ollama") return false
        return client?.available == true
    }

    override suspend fun complete(request: HybridRequest): HybridResponse? {
        // 防御双层第一层:PRIVATE 永远不走云端(结构性保证的第二道)
        if (request.isPrivate) return null

        val c = client?.takeIf { it.available } ?: return null
        if (!ensureRegistered()) return null

        val start = System.currentTimeMillis()
        val result = withContext(Dispatchers.IO) { c.completeOnline(request.prompt) }
        if (result == null) {
            Log.w(TAG, "hybridCompleteOnline 返回 null(上游失败/未配置)")
            return null
        }
        return HybridResponse.Success(
            output = result.output,
            source = "remote-hongyuan",
            latencyMs = (System.currentTimeMillis() - start).toInt(),
            fromCache = false,
            fromLocal = false,
            fromOnline = true,
        )
    }

    /**
     * 向基座注册 remote 槽(幂等;已注册且配置未变则跳过)
     * @return true = remote 槽已激活为真 provider(stats.remote_real)
     */
    fun ensureRegistered(): Boolean {
        if (registered) return true
        val c = client?.takeIf { it.available } ?: return false
        val cfg = store.config.value
        if (cfg.vendor.isBlank() || cfg.model.isBlank()) return false
        val apiKey = if (cfg.vendor == "ollama") "" else store.loadApiKey() ?: return false
        val ok = c.registerRemote(
            HybridRemoteSlot(vendor = cfg.vendor, model = cfg.model, address = cfg.address, apiKey = apiKey),
        )
        registered = ok
        return ok
    }

    /** 配置保存后调用:下一次 complete/测试连接 重新注册(覆盖基座旧槽) */
    fun invalidateRegistration() {
        registered = false
    }

    /** 测试连接:同步走一次 online-only 补全,把厂商结果/报错如实返回 UI */
    suspend fun testConnection(prompt: String = "ping"): Result<String> {
        if (!ensureRegistered()) {
            return Result.failure(IllegalStateException("云端档未激活:配置不完整或鸿元 SDK 未加载"))
        }
        val c = client ?: return Result.failure(IllegalStateException("鸿元 SDK 未加载"))
        return withContext(Dispatchers.IO) {
            runCatching {
                // 堵假阳性(2026-10-07):注册 code==0 ≠ 真 provider —— 基座配置不足时
                // 静默回退 echo 占位仍返回 0,厂商名拼错会"测通 [echo remote] ping"。
                // stats.remote_real 才是真激活的权威信号。
                if (!c.isRemoteReal()) {
                    throw IllegalStateException(
                        "remote 槽未激活为真 provider(基座 echo 占位):" +
                            "请检查厂商名(openai-compat/deepseek/anthropic/ollama)、模型名与密钥",
                    )
                }
                c.completeOnline(prompt)?.output
                    ?: throw IllegalStateException("上游无响应")
            }
        }
    }

    /**
     * Sprint 59 GAP-1.6:增量输出流(基座轮询式流契约)
     * 契约见 [StreamCapableProvider];异常即失败(dispatcher 降级)。
     */
    override fun streamChunks(request: com.muse.protocol.hongyuan.HybridRequest): Flow<String> =
        flow {
            if (request.isPrivate) return@flow
            val c = client?.takeIf { it.available } ?: throw IllegalStateException("鸿元 SDK 未加载")
            if (!ensureRegistered()) throw IllegalStateException("云端档未激活")
            val id = c.streamStart(request.prompt)
                ?: throw IllegalStateException("流式启动失败(基座无流能力或未注册)")
            try {
                while (true) {
                    val r = withContext(Dispatchers.IO) { c.streamNext(id) }
                        ?: throw IllegalStateException("流式中断(null)")
                    if (r.error != null) throw IllegalStateException(r.error)
                    if (r.timeout) continue
                    if (r.done) return@flow
                    if (r.chunk.isNotEmpty()) emit(r.chunk)
                }
            } finally {
                // NonCancellable:协程取消(退出聊天页)时 withContext 在入口即抛
                // CancellationException,清理必须与取消无关地执行 —— 否则基座
                // streamReg(64 缓冲 channel + 全文累积 + pump goroutine)泄漏,
                // 且厂商 HTTP 流不可取消、继续计费(2026-10-07 H1 修复)
                withContext(NonCancellable + Dispatchers.IO) { c.streamEnd(id) }
            }
        }.flowOn(Dispatchers.IO)

    private companion object {
        const val TAG = "HongyuanRemoteProvider"
    }
}
