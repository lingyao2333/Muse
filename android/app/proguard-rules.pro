# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 Muse (灵犀) Project
# 
# app 模块 ProGuard / R8 规则
# 
# 库模块(core/hongyuan 等)通过 consumer-rules.pro 自动贡献 keep 规则;
# 此处只放 app 级别的额外规则。

# 协程调试
-dontwarn kotlinx.coroutines.debug.**

# Hilt 生成代码
-keep class dagger.hilt.** { *; }
-keep class * extends dagger.hilt.android.internal.managers.* { *; }

# Sprint 39: Tink(security-crypto 传递依赖)用到 errorprone @Immutable;
# R8 默认报 Missing class — 该 annotation 仅作静态分析提示,运行时不需要
-dontwarn com.google.errorprone.annotations.**
-keep class com.google.crypto.tink.** { *; }

# Sprint 39: AndroidX security-crypto(EncryptedSharedPreferences 依赖)的部分注解/资源仅在编译期使用
-dontwarn androidx.security.crypto.**

# Muse 公共 data class(序列化)
-keepclassmembers class com.muse.protocol.** {
    *** Companion;
}
-keepclasseswithmembers class com.muse.protocol.** {
    kotlinx.serialization.KSerializer serializer(...);
}
