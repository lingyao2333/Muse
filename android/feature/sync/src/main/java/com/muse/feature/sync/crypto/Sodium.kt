// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Sodium — libsodium JNA bridge 单例
//
// 启动时由 Hilt SyncModule @Provides 调一次 Native.load,所有上层调用复用同一
// instance(JNA Library interface 本身就是 thread-safe proxy)。
//
// **Kotlin 2.0 + JNA 类型推断坑**:在 K2 编译器下,如果 JNA instance 在
// @Provides 方法内部 lazy init,会发生类型推断失败(Int? vs ByteArray? 歧义)。
// 解决:用顶层 `val INSTANCE = ...` eager init,与 [[feedback-kotlin-2-0-jna-type-inference]]
// 模式一致。

package com.muse.feature.sync.crypto

import com.sun.jna.Native

/**
 * libsodium 1.0.22 JNA bridge(全局单例)
 *
 * Native.load 失败抛 UnsatisfiedLinkError(通常是 .so 缺失):
 *   - emulator x86_64 → 查 libsodium-android.aar jni/x86_64/liblibsodium.so
 *   - 真机 arm64-v8a → 同上 jni/arm64-v8a
 *   - 都缺 → 重新打包 AAR;见 libsodium NDK 编译脚本(D2 流程)
 */
internal object Sodium {

    internal val instance: LibsodiumNative by lazy {
        try {
            val lib = Native.load(
                LibsodiumNative.SODIUM_LIBRARY_NAME,
                LibsodiumNative::class.java,
            )
            // 显式初始化(libsodium 1.0.18+ 通常自动 init,但显式更稳)
            val rc = lib.sodium_init()
            check(rc >= 0) { "sodium_init failed: $rc" }
            lib
        } catch (e: UnsatisfiedLinkError) {
            throw IllegalStateException(
                "liblibsodium.so not found. Check feature/sync/libs/libsodium-android.aar " +
                    "contains jni/{arm64-v8a,x86_64}/liblibsodium.so",
                e,
            )
        }
    }
}