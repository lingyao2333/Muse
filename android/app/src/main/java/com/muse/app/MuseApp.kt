// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseApp — Hilt 入口
// Phase F:启动 MuseLocalProvider(llama.cpp 本地推理)+ 模型路径管理
//
// 流程:
//   1. onCreate() 启动 MuseLocalProvider 初始化(llama_backend_init + CPU backend load)
//   2. 异步线程检查 filesDir/models/ 下的 GGUF 模型
//   3. 找到模型 → loadModel() → FastPathBackend 即可走本地推理路径
//   4. 找不到 → 保持 isLoaded=false,FastPathBackend fallback 到基座 hybridComplete

package com.muse.app

import android.app.Application
import android.util.Log
import androidx.lifecycle.ProcessLifecycleOwner
import com.muse.feature.sync.MemorySyncProducer
import com.muse.feature.sync.SyncArbiter
import com.muse.feature.sync.SyncKeyRegistry
import com.muse.feature.sync.SyncScheduler
import com.muse.feature.sync.api.AuthSession
// F 步(M5+):删 com.muse.feature.sync.di.SyncConfig — 被 Hilt @Named 替代
import com.muse.local.MuseLocalProvider
import com.muse.memory.crypto.DatabaseKeyManager
import com.muse.memory.crypto.MemoryCrypto
import com.muse.memory.crypto.PrivateMemoryKeyProvider
import com.muse.memory.repo.PersonaRepository
import com.muse.plugin.PluginManager
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class MuseApp : Application() {

    @javax.inject.Inject
    lateinit var rsiAutoScheduler: com.muse.feature.settings.rsi.RSIAutoScheduler

    @Inject lateinit var museLocal: MuseLocalProvider
    /** Sprint 41: 模型文件管理(选中文本/默认名/最大 gguf 解析) */
    @Inject lateinit var localModelManager: com.muse.local.LocalModelManager
    /** M3.5: 全局 lifecycle 锁定观察器(ON_STOP 30s grace + lock) */
    @Inject lateinit var appLifecycleObserver: AppLifecycleObserver
    /** Phase C:确保 MASTER 人格存在(首次启动触发 Room + SQLCipher 初始化) */
    @Inject lateinit var personaRepository: PersonaRepository
    /** M4: 启动时注册本机 X25519 公钥到 muse-cloud(M4-G2 inline) */
    @Inject lateinit var syncKeyRegistry: SyncKeyRegistry
    /** M4.5-A.2: 并发 push 仲裁 worker(全局后台串行化) */
    @Inject lateinit var syncArbiter: SyncArbiter
    /** M4.5-A.4: WorkManager 调度后台 sync 任务 */
    @Inject lateinit var syncScheduler: SyncScheduler
    /** 记忆 4.1:MEMORY_BACKUP 同步 producer(受同意门控 + PRIVATE 过滤) */
    @Inject lateinit var memorySyncProducer: MemorySyncProducer
    /** 记忆 4.2:PRIVATE 人格独立记忆密钥 */
    @Inject lateinit var privateMemoryKeyProvider: PrivateMemoryKeyProvider
    /** J 步(2026-09-10): AuthSession(从 EncryptedSharedPreferences 恢复 token,供 AuthInterceptor) */
    @Inject lateinit var authSession: AuthSession
    /** I.2(2026-09-10): DatabaseKeyManager 提供 32B SQLCipher 主密钥(M3 真 master key) */
    @Inject lateinit var databaseKeyManager: DatabaseKeyManager
    /** I.2(2026-09-10): MemoryCrypto — 用 master key 喂 IKM 后启用 v2. 加密 */
    @Inject lateinit var memoryCrypto: MemoryCrypto
    /** Sprint 40+: PluginManager 生产装配(Hilt @Provides)— 启动即完成 host_schedule sink 接线 */
    @Inject lateinit var pluginManager: PluginManager

    /**
     * Phase F:应用级协程作用域
     */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        rsiAutoScheduler.start() // Sprint 59.2:RSI 自动调度(开关 ON 时)
        Log.i(TAG, "onCreate: MuseApp start (Phase F: llama.cpp integration)")

        // F 步(M5+):删掉原 SyncConfig.baseUrl = BuildConfig.MUSE_CLOUD_BASE_URL 赋值。
        // baseUrl 现在由 Hilt @Named("museCloudBaseUrl") 注入(见 CryptoModule.provideMuseCloudBaseUrl)。
        // 验证 BuildConfig.MUSE_CLOUD_BASE_URL 被正确注入(BuildConfig 是静态类,直接 log):
        Log.i(TAG, "F 步: MUSE_CLOUD_BASE_URL = ${BuildConfig.MUSE_CLOUD_BASE_URL}")

        // Sprint 40+: PluginManager 已由 Hilt 装配,sink(host_schedule → Capability_Invoke)接线确认
        Log.i(TAG, "Sprint 40: PluginManager wired, delegateSink attached = ${pluginManager.delegateSink != null}")

        // **J 步(2026-09-10)**:App 启动时从 EncryptedSharedPreferences 恢复 AuthSession
        // 不恢复 → AuthInterceptor 永远读空 token → sync 401(M4 sync 链路空转根因)
        // 必须在所有 sync 相关初始化之前完成(包括 SyncScheduler.enqueueImmediate)
        authSession.bootstrap()
        val restoredUser = if (authSession.isLoggedIn()) authSession.state.value.userId.take(8) else "EMPTY"
        Log.i(TAG, "J 步: AuthSession bootstrapped (user=$restoredUser)")

        // **I.2 步(2026-09-10)**:MemoryCrypto 喂入 DatabaseKeyManager 的真 master key
        // 后台线程异步拿 unwrapped SQLCipher passphrase(32B 随机),喂 MemoryCrypto 缓存
        // 失败 → MemoryCrypto fallback 到 v1 占位 IKM,数据仍可读(只是加密强度不变)
        appScope.launch {
            try {
                val masterKey = databaseKeyManager.ensureUnlocked()
                memoryCrypto.provideIkm(masterKey)
                Log.i(TAG, "I.2 步: MemoryCrypto 喂入真 master key from DatabaseKeyManager")
            } catch (e: Throwable) {
                Log.w(TAG, "I.2 步: ensureUnlocked 失败,MemoryCrypto 用 v1 占位 IKM: ${e.message}")
            }
        }

        // 记忆 4.2:PRIVATE 独立记忆密钥(存 SecureFileStore,与共享 IKM 隔离)
        appScope.launch {
            try {
                privateMemoryKeyProvider.ensureProvided()
                Log.i(TAG, "记忆 4.2: PRIVATE 独立记忆密钥已注入 MemoryCrypto")
            } catch (e: Throwable) {
                Log.e(TAG, "记忆 4.2: PRIVATE 独立密钥加载失败,PRIVATE 记忆将不可用(不降级共享密钥): ${e.message}", e)
            }
        }

        // SQLCipher 4.6.x: app 必须显式 loadLibrary(不依赖 R8/manifest 自动加载)
        try {
            System.loadLibrary("sqlcipher")
            Log.i(TAG, "✓ libsqlcipher.so loaded")
        } catch (e: UnsatisfiedLinkError) {
            Log.e(TAG, "✗ libsqlcipher.so load failed: ${e.message}", e)
        }

        // M4: libsodium 1.0.22(NDK 26.1 自编 arm64-v8a + x86_64)
        try {
            System.loadLibrary("sodium")
            Log.i(TAG, "✓ libsodium.so loaded (M4 envelope crypto)")
        } catch (e: UnsatisfiedLinkError) {
            Log.e(TAG, "✗ libsodium.so load failed — feature/sync/libs/libsodium-android.aar missing: ${e.message}", e)
        }

        // M3.5: 注册应用生命周期观察器(ON_STOP 30s grace → lock DatabaseKeyManager)
        ProcessLifecycleOwner.get().lifecycle.addObserver(appLifecycleObserver)
        Log.i(TAG, "M3.5 AppLifecycleObserver registered (ON_STOP 30s grace)")

        // Phase C: 触发 PersonaRepository → Room + SQLCipher 数据库首次创建
        // (ChatViewModel 后续 collect 会用到,但主动触发确保 muse.db 落盘后再被引用)
        appScope.launch {
            try {
                val created = personaRepository.ensureDefaultMaster()
                Log.i(TAG, "PersonaRepository.ensureDefaultMaster: created=$created")
            } catch (e: Throwable) {
                Log.e(TAG, "Phase C persona init failed: ${e.message}", e)
            }
        }

        // 1. 启动 MuseLocalProvider 初始化(同步,llama_backend_init)
        appScope.launch {
            try {
                museLocal.init()
                Log.i(TAG, "MuseLocalProvider initialized")

                // 2. 异步检查并加载模型(Sprint 41:通过 LocalModelManager 解析选中/默认/最大)
                val resolvedPath = localModelManager.resolveModelPath()
                val modelFile = resolvedPath?.let { java.io.File(it) }
                if (modelFile != null && modelFile.exists()) {
                    Log.i(TAG, "Loading model: ${modelFile.absolutePath} (${modelFile.length() / 1_000_000} MB)")
                    val success = museLocal.loadModel(modelFile.absolutePath)
                    if (success) {
                        Log.i(TAG, "✓ Model loaded — FastPathBackend will use local inference")
                    } else {
                        Log.e(TAG, "✗ Model load failed — FastPathBackend falls back to base hybridComplete")
                    }
                } else {
                    Log.w(
                        TAG,
                        "⚠ No usable GGUF model in ${filesDir.absolutePath}/models/ — push one, e.g.:\n" +
                            "  adb push qwen35-0.8b-q4_k_m.gguf ${filesDir.absolutePath}/models/  # ~497MiB Q4_K_M(2026-10 定版默认模型)\n" +
                            "  adb push qwen35-0.8b-mmproj.gguf ${filesDir.absolutePath}/models/  # ~200MB 视觉投影器(可选;与主模型同目录按命名约定自动配对)\n" +
                            "(也可在 Settings → AI 模型 管理页导入/下载)"
                    )
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Phase F init failed: ${e.message}", e)
            }
        }

        // M4: 启动时同步注册本机 X25519 公钥到 muse-cloud(M4-G2)
        // isLoggedIn()=false 时 no-op,M4 不重做 login 流程
        // M4.5-A.2: 启动并发 push 仲裁 worker(进程内全局串行)
        syncArbiter.start(appScope)
        Log.i(TAG, "M4.5-A.2 SyncArbiter worker started")

        // M4.5-A debug: emulator 自发自收 envelope 链路
        // 通过 SystemProperty debug.muse.smoke=1 触发(adb shell setprop debug.muse.smoke 1 后重启 app)
        // 2026-10-07 加 BuildConfig.DEBUG 门控:SmokeTestE2E 持硬编码测试密码,禁止进 release 行为
        if (com.muse.app.BuildConfig.DEBUG && SystemPropertiesProxy.get("debug.muse.smoke", "0") == "1") {
            appScope.launch {
                try {
                    SmokeTestE2E.run(this@MuseApp)
                } catch (e: Throwable) {
                    Log.e(TAG, "smoke e2e failed: ${e.message}", e)
                }
            }
        }

        // M4.5-A.4: WorkManager 周期 sync(每 6h) + 启动 immediate 一次
        // 启动 immediate:先注册本机公钥 → 记忆 4.1 producer(同意门控 + PRIVATE 过滤)→ 入队
        // 失败由 caller 决定;WorkManager 自带 backoff
        // **J 步(2026-09-10)**:deviceId 从 AuthSession 取真实值(bug fix:不再 hardcoded "pending-login")
        val deviceId = authSession.state.value.deviceId.ifBlank { "pending-login" }
        appScope.launch {
            try {
                syncKeyRegistry.registerOnBoot()
                Log.i(TAG, "M4 SyncKeyRegistry.registerOnBoot() done")
            } catch (e: Throwable) {
                Log.e(TAG, "M4 sync register failed: ${e.message}", e)
            }
            val pending = if (authSession.isLoggedIn()) {
                try {
                    memorySyncProducer.producePending(deviceId).also {
                        Log.i(TAG, "记忆 4.1: MEMORY_BACKUP pending=${it.size} (PRIVATE 已过滤)")
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "记忆 4.1: MEMORY_BACKUP produce failed: ${e.message}")
                    emptyList()
                }
            } else {
                emptyList()
            }
            try {
                syncScheduler.enqueueImmediate(
                    deviceId = deviceId,
                    pendingRecords = pending,
                    sinceVersionVectors = emptyMap(),
                )
                Log.i(TAG, "M4.5-A.4 SyncScheduler.enqueueImmediate done (device=$deviceId, pending=${pending.size})")
            } catch (e: Throwable) {
                Log.e(TAG, "M4.5-A.4 SyncScheduler enqueue failed: ${e.message}", e)
            }
        }
        try {
            syncScheduler.enqueuePeriodic(
                deviceId = deviceId,
                intervalHours = 6,
                sinceVersionVectors = emptyMap(),
            )
            Log.i(TAG, "M4.5-A.4 SyncScheduler.enqueuePeriodic done (6h, device=$deviceId)")
        } catch (e: Throwable) {
            Log.e(TAG, "M4.5-A.4 SyncScheduler periodic enqueue failed: ${e.message}", e)
        }
    }

    companion object {
        private const val TAG = "MuseApp"
    }
}
