// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// DatabaseKeyProvider — SQLCipher 32 字节 passphrase 同步访问点
// M3 加密:删 hard-coded SHA-256(passphrase),改走 DatabaseKeyManager
//
// 设计:DatabaseKeyProvider 只做"代理"角色,真实密钥管理在 DatabaseKeyManager
// - 首次 ensureUnlocked:manager 生成 SecureRandom 32 字节 + Keystore wrap + EncryptedFile
// - 后续 ensureUnlocked:manager 从 EncryptedFile 读 + Keystore unwrap(幂等)
// - lock():清零内存中明文 ByteArray(支持 ON_STOP 锁定)
//
// getPassphrase() 是同步阻塞(M3 简单版;SQLCipher 在工作线程调)
// M3.5 改进:返回 Flow<PassphraseState> 让 UI 层响应锁定事件

package com.muse.memory.crypto

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SQLCipher passphrase 同步访问点(被 MemoryModule.provideDatabase 调用)
 *
 * M3 之前:SHA-256(hard-coded string) - 致命不安全问题
 * M3 之后:从 DatabaseKeyManager 拿硬件保护的真实 32 字节随机 passphrase
 * M3.5:支持 mode 切换(NOBIO ↔ BIO),UI 层通过 mode StateFlow 观察
 */
@Singleton
class DatabaseKeyProvider @Inject constructor(
    private val manager: DatabaseKeyManager,
) {

    /**
     * 同步阻塞:返回明文 passphrase(32 字节)
     *
     * 使用 runBlocking 简化集成(MemoryModule 同步 context.provideDatabase)
     * M3.5:返回 Flow 让 FastPathBackend / UI 层响应锁定事件
     */
    fun getPassphrase(): ByteArray = runBlocking {
        manager.ensureUnlocked()
    }

    /**
     * 显式锁定(供 M3.5 + AppLifecycle 集成)
     */
    fun lock() {
        manager.lock()
    }

    /**
     * 状态查询(供 UI 层显示"已解锁"标记)
     */
    val isUnlocked: Boolean
        get() = manager.isUnlocked

    /**
     * M3.5:当前 crypto mode(NOBIO 默认 / BIO strict)
     * UI 层(ChatScreen / SettingsScreen)观察这个 StateFlow
     */
    val mode: StateFlow<PassphraseKeyWrapper.Mode>
        get() = manager.mode

    /**
     * M3.5:切换 mode + re-wrap wrapped file
     *
     * @param newMode 目标 mode(NOBIO 或 BIO)
     *
     * 切换到 BIO 前调用方必须先 BiometricGate.prompt() 成功,
     * 否则 wrapper.encrypt 会抛 UserNotAuthenticatedException(仅 AndroidKeystore 实现)。
     */
    suspend fun setMode(newMode: PassphraseKeyWrapper.Mode) {
        manager.setMode(newMode)
    }
}
