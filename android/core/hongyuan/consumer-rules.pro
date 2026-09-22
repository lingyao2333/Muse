# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 Muse (灵犀) Project
# 
# core/hongyuan consumer ProGuard / R8 规则
# 这些规则供下游 Android app 在 build.gradle.kts 中引用:
# 
#   buildTypes {
#     release {
#       proguardFiles(
#         getDefaultProguardFile("proguard-android-optimize.txt"),
#         "proguard-rules.pro"  // 项目自带
#       )
#     }
#   }
# 
# 或通过 consumerProguardFiles (AAR 自带,无需 app 手动加)
# 
# 设计原则:
# 1. 保留所有 JNA 入口(//export 函数必须可被 native 调用)
# 2. 保留 SDK 公开 API 类名(避免 SDK 包路径被混淆)
# 3. HongyuanSDK 内部 HongyuanNative 接口的反射调用 keep 完整

# JNA 入口保护
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.Library { *; }
-dontwarn com.sun.jna.**

# 鸿元 SDK 公开 API
-keep class com.hongyuan.sdk.HongyuanSDK { *; }
-keep class com.hongyuan.sdk.HongyuanInstance { *; }
-keep class com.hongyuan.sdk.HongyuanError { *; }
-keep class com.hongyuan.sdk.HongyuanError$* { *; }

# 鸿元 SDK 内部 native 接口(JNA 反射调用)
-keep class com.hongyuan.sdk.HongyuanNative { *; }
-keep class com.hongyuan.sdk.HongyuanNative$* { *; }

# 鸿元 SDK 内部数据结构
-keep class com.hongyuan.sdk.readCString$* { *; }
