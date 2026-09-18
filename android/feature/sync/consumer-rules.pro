# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 Muse (灵犀) Project
#
# feature/sync consumer-rules.pro — ProGuard/R8 规则
# 自动随 AAR 发布,下游 app 集成时无需手动加
#
# 关键保护:
#   1. JNA 入口(com.sun.jna.* + Library 实现)
#   2. LibsodiumNative JNA interface(被 Native.load 反射加载)
#   3. EnvelopeEncryptor / SyncKeyPairStore 公开 API

# JNA 入口保护(沿用 core/hongyuan 模式)
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.Library { *; }
-dontwarn com.sun.jna.**

# libsodium-jna bridge interface(JNA 反射调用)
-keep class com.muse.feature.sync.crypto.LibsodiumNative { *; }
-keep class com.muse.feature.sync.crypto.LibsodiumNative$* { *; }

# SyncKeyPairStore / EnvelopeEncryptor 公开 API
-keep class com.muse.feature.sync.crypto.EnvelopeEncryptor { public *; }
-keep class com.muse.feature.sync.keystore.SyncKeyPairStore { public *; }

# Muse Cloud API DTO(Retrofit + kotlinx-serialization 反射)
-keep class com.muse.feature.sync.api.** { *; }
-keepclassmembers class com.muse.feature.sync.api.** {
    <fields>;
    <init>(...);
}

# kotlinx-serialization companion serializer keep
-keepclassmembers class * implements kotlinx.serialization.KSerializer {
    public static ** INSTANCE;
}

# Native fun 符号(M4 future: 如果用 external fun,符号必须保留)
-keepclasseswithmembernames class * {
    native <methods>;
}