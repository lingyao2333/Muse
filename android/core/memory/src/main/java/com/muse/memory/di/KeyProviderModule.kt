// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// KeyProviderModule — Hilt 模块,提供 M3 加密三件套
// Phase B.5 占位 DatabaseKeyProvider + Phase C 三件套
// + M3 加密:AndroidKeystore + SecureFileStore + DatabaseKeyManager
// + M3.5: BiometricGate(走 androidx.biometric)
// + M3.5.1: 根据 CryptoEnvironment 注入 emulator software fallback

package com.muse.memory.di

import android.content.Context
import com.muse.memory.crypto.AndroidKeystoreFileStore
import com.muse.memory.crypto.AndroidKeystoreKeyWrapper
import com.muse.memory.crypto.BiometricGate
import com.muse.memory.crypto.CryptoEnvironment
import com.muse.memory.crypto.DatabaseKeyManager
import com.muse.memory.crypto.PassphraseKeyWrapper
import com.muse.memory.crypto.SecureFileStore
import com.muse.memory.crypto.SoftwareFallbackFileStore
import com.muse.memory.crypto.SoftwareFallbackKeyWrapper
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object KeyProviderModule {

    /**
     * M3.5.1:根据 CryptoEnvironment 注入 wrapper
     *   - 真机 / release:AndroidKeystoreKeyWrapper(硬件保护)
     *   - emulator + debug:SoftwareFallbackKeyWrapper(JCA 软件 AES,国内无 RKPD 可达)
     */
    @Provides
    @Singleton
    fun providePassphraseKeyWrapper(
        @ApplicationContext context: Context,
    ): PassphraseKeyWrapper =
        if (CryptoEnvironment.isSoftwareFallback(context)) {
            SoftwareFallbackKeyWrapper(context)
        } else {
            AndroidKeystoreKeyWrapper(context)
        }

    /**
     * M3.5.1:同样根据环境选 SecureFileStore 实现
     */
    @Provides
    @Singleton
    fun provideSecureFileStore(
        @ApplicationContext context: Context,
    ): SecureFileStore =
        if (CryptoEnvironment.isSoftwareFallback(context)) {
            SoftwareFallbackFileStore(context)
        } else {
            AndroidKeystoreFileStore(context)
        }

    @Provides
    @Singleton
    fun provideDatabaseKeyManager(
        @ApplicationContext context: Context,
        wrapper: PassphraseKeyWrapper,
        fileStore: SecureFileStore,
    ): DatabaseKeyManager = DatabaseKeyManager(context, wrapper, fileStore)

    /** M3.5: BiometricGate 走 androidx.biometric 触发 BiometricPrompt */
    @Provides
    @Singleton
    fun provideBiometricGate(
        @ApplicationContext context: Context,
    ): BiometricGate = BiometricGate(context)
}
