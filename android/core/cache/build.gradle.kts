// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// core/cache — 鸿元 HybridDispatcher cache Provider(Muse 端实现)
//
// Phase E 实装:对话记忆 Top-K 缓存查询,给鸿元 dispatcher 当 cache hit
// Phase M4+:鸿元 MemoryRetrieveByQuery C-ABI 上线后,改为薄壳

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.muse.cache"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":core:protocol"))
    implementation(project(":core:memory"))

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)
}
