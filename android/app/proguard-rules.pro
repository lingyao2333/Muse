// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// app 模块 ProGuard / R8 规则
//
// 库模块(core/hongyuan 等)通过 consumer-rules.pro 自动贡献 keep 规则;
// 此处只放 app 级别的额外规则。

# 协程调试
-dontwarn kotlinx.coroutines.debug.**

# Hilt 生成代码
-keep class dagger.hilt.** { *; }
-keep class * extends dagger.hilt.android.internal.managers.* { *; }

# Muse 公共 data class(序列化)
-keepclassmembers class com.muse.protocol.** {
    *** Companion;
}
-keepclasseswithmembers class com.muse.protocol.** {
    kotlinx.serialization.KSerializer serializer(...);
}
