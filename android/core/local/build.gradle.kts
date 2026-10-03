// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// core/local — Muse 本地推理 Provider 模块
// Phase F 实装:为 FastPathBackend 提供 Muse 端本地推理

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.muse.local"
    compileSdk = 35
    defaultConfig {
        minSdk = 33  // 依赖 :core:llama(minSdk 33,Phase F);androidTest APK 清单合并要求 consumer ≥ provider
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // 内部模块
    implementation(project(":core:llama"))  // MuseLlamaRuntime
    implementation(project(":core:protocol"))  // HongyuanHybridProvider / HybridRequest / HybridResponse

    // Kotlin 标准库
    implementation(libs.kotlinx.coroutines.android)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)

    // Sprint 41: 模型设置数据层(SAF 导入 + 选中持久化)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.okhttp)
}
