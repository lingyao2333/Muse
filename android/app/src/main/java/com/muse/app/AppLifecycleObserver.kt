// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// AppLifecycleObserver — 全局 lifecycle 锁定观察器(M3.5)
// 注册到 ProcessLifecycleOwner,触发 ON_STOP 时锁定 DatabaseKeyManager
// (30 秒 grace period,用户在多任务间快速切换不阻塞)
//
// 调用:MuseApp.onCreate() 中 init
//   val observer = AppLifecycleObserver(keyProvider)
//   ProcessLifecycleOwner.get().lifecycle.addObserver(observer)
//
// 注意:不要在 Application.onCreate() 调 lock,会立即锁住自己

package com.muse.app

import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.muse.memory.crypto.DatabaseKeyProvider
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 应用生命周期观察器
 *
 * 锁定策略(用户已选 M3.5 决策 B = 30s grace period):
 *   - ON_START  → 解除 grace timer,准备就绪
 *   - ON_STOP   → 启动 30 秒 grace timer,到点后调 DatabaseKeyProvider.lock()
 *   - 30 秒内再次 ON_START → 取消 timer(用户只是短暂离开)
 *   - 30 秒后仍未回前台 → lock(),SQLCipher master passphrase 清零内存
 *
 * 重新前台时:BIO 模式由 ChatScreen LockedCard 触发 BiometricGate.prompt;
 *            NOBIO 模式由 ChatScreen LockedCard 显示"立即解锁"按钮,
 *            用户点按钮 → DatabaseKeyProvider.getPassphrase() 自动 ensureUnlocked。
 */
@Singleton
class AppLifecycleObserver @Inject constructor(
    private val keyProvider: DatabaseKeyProvider,
) : DefaultLifecycleObserver {

    companion object {
        private const val TAG = "AppLifecycle"
        private const val GRACE_PERIOD_MS = 30_000L  // 30 秒
    }

    @Volatile
    private var pendingLockRunnable: Runnable? = null
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onStart(owner: LifecycleOwner) {
        // 回到前台 → 取消 pending lock
        pendingLockRunnable?.let {
            mainHandler.removeCallbacks(it)
            pendingLockRunnable = null
            Log.d(TAG, "onStart: cancelled pending lock (within grace period)")
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        // 进入后台 → 30 秒后 lock
        val runnable = Runnable {
            Log.d(TAG, "onStop grace period expired: locking DatabaseKeyManager")
            keyProvider.lock()
            pendingLockRunnable = null
        }
        pendingLockRunnable = runnable
        mainHandler.postDelayed(runnable, GRACE_PERIOD_MS)
        Log.d(TAG, "onStop: scheduled lock in ${GRACE_PERIOD_MS / 1000}s")
    }
}
