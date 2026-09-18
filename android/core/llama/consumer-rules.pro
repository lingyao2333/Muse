# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 Muse (灵犀) Project
#
# core/llama consumer-rules.pro
# ProGuard/R8 规则,自动随 AAR 发布
# 下游 app 集成时无需手动加
#
# llama.cpp 库内部使用 JNI,MuseLlamaRuntime 通过 external fun 调
# 必须保留 native fun 符号和类

# 保留 JNI 入口类
-keep class com.muse.llama.MuseLlamaRuntime {
    public *;
    private native <methods>;
}

# 保留 native fun 符号(MuseLlamaRuntime 调 C 端的入口)
-keepclasseswithmembernames class * {
    native <methods>;
}
