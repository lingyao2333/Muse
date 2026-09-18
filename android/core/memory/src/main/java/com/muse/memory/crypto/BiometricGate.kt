// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// BiometricGate — BiometricPrompt 包装
// M3.5:从 AndroidKeystoreWrapper.setUserAuthenticationRequired(true) 的 bio 验证
//   触发入口(当 cipher.init 抛 UserNotAuthenticatedException 时)
//   UI 层用 prompt() 走 BioPrompt → 成功后 Keystore 缓存短期授权 → cipher.init 不再阻塞
//
// API 选 androidx.biometric:biometric:1.1.0(已加进 libs.versions.toml)

package com.muse.memory.crypto

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * BiometricGate — BiometricPrompt 统一入口
 *
 * 用法:
 *   val gate: BiometricGate = ... // Hilt 注入
 *   if (gate.canAuthenticate() == Available) {
 *       val ok = gate.prompt(activity, "解锁 Muse", "启用生物认证以保护隐私人格")
 *       if (ok) provider.setMode(Mode.BIO)  // 现在切换到 BIO 才不会抛
 *   }
 */
@Singleton
class BiometricGate @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    companion object {
        /** 推荐 Biometric 强度(Class 3 强认证) */
        const val AUTHENTICATORS = BiometricManager.Authenticators.BIOMETRIC_STRONG
    }

    /** 当前设备 bio 能力 */
    enum class Capability {
        AVAILABLE,           // 可用(已录入 + 硬件支持)
        NO_HARDWARE,         // 设备不支持 bio
        UNAVAILABLE,         // 硬件支持但当前不可用(如 sensor 临时不可用)
        NONE_ENROLLED,       // 设备支持但用户没录入指纹/人脸
        SECURITY_UPDATE_REQUIRED,  // 安全补丁太旧
    }

    /** 查询 bio 能力(轻量,不动 UI) */
    fun canAuthenticate(): Capability {
        return when (BiometricManager.from(context).canAuthenticate(AUTHENTICATORS)) {
            BiometricManager.BIOMETRIC_SUCCESS -> Capability.AVAILABLE
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> Capability.NO_HARDWARE
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> Capability.UNAVAILABLE
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> Capability.NONE_ENROLLED
            BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED ->
                Capability.SECURITY_UPDATE_REQUIRED
            else -> Capability.UNAVAILABLE
        }
    }

    /**
     * 同步阻塞(suspend):触发 BiometricPrompt
     *
     * 返回 true = 用户成功验证(Keystore 已缓存短期授权)
     * 返回 false = 用户取消 / 失败 / 系统锁定
     *
     * 调用方必须在主线程且传入 FragmentActivity(不是 ComponentActivity)
     */
    suspend fun prompt(
        activity: FragmentActivity,
        title: String = "解锁 Muse",
        subtitle: String = "验证以访问加密数据",
        negativeButtonText: String = "取消",
    ): Boolean = suspendCancellableCoroutine { cont ->
        val executor = ContextCompat.getMainExecutor(context)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (cont.isActive) cont.resume(true)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                // UserCancel / Lockout / NoBiometric / SystemCancel → 统一当 false
                if (cont.isActive) cont.resume(false)
            }

            override fun onAuthenticationFailed() {
                // 单次失败(sensor 识别不到),不结束整个 prompt;用户可重试
                // 但 Keystore 累计失败 5 次后会自动 Lockout
            }
        }
        val prompt = BiometricPrompt(activity, executor, callback)

        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setNegativeButtonText(negativeButtonText)
            .setAllowedAuthenticators(AUTHENTICATORS)
            .setConfirmationRequired(false)
            .build()

        prompt.authenticate(info)
        // 不需要 cont.invokeOnCancellation — 用户离开屏幕时 prompt 会自动 dismiss,
        // 走 onAuthenticationError → cont.resume(false)
    }
}
