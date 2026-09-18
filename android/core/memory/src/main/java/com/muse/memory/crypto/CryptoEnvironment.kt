// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// CryptoEnvironment — 运行时决定加密层走哪条实现
//
// 设计:
//   - 真机 + release build → AndroidKeystoreKeyWrapper + AndroidKeystoreFileStore(原 M3 行为)
//   - emulator + debug build → SoftwareFallbackKeyWrapper + SoftwareFallbackFileStore(国内无 RKPD 可达)
//
// 触发条件:`BuildConfig.DEBUG && isEmulator()`
//   真机即便 debug build 也走 Keystore(emulator 检测避免误判)。
//
// isEmulator 判定:
//   - Build.FINGERPRINT 含 generic / ranchu / emu / google_sdk
//   - Build.HARDWARE 含 goldfish / ranchu
//   - Build.MODEL 含 Emulator / Android SDK built for

package com.muse.memory.crypto

import android.content.Context
import android.os.Build

/**
 * 加密层环境判定(emulator + debug → software fallback)
 *
 * 在 Hilt @Provides 里读 isSoftwareFallback(),决定绑哪个实现。
 */
object CryptoEnvironment {

    /** 应用是否处于 emulator + debug 环境 */
    fun isSoftwareFallback(context: Context): Boolean {
        val isDebug = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        return isDebug && isEmulator()
    }

    /** 是否运行在 emulator 上(Build.FINGERPRINT / HARDWARE / MODEL 三重判定) */
    fun isEmulator(): Boolean {
        val fingerprint = Build.FINGERPRINT.lowercase()
        val hardware = Build.HARDWARE.lowercase()
        val model = Build.MODEL.lowercase()
        return fingerprint.startsWith("generic") ||
            fingerprint.startsWith("unknown") ||
            fingerprint.contains("emu") ||
            fingerprint.contains("ranchu") ||
            hardware.contains("goldfish") ||
            hardware.contains("ranchu") ||
            model.contains("emulator") ||
            model.contains("android sdk built for") ||
            model.contains("google sdk")
    }
}
