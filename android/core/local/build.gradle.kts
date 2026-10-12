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
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // MuseLlamaRuntime 走真实 native .so,必须 legacy packaging:
    // 否则 .so 留在 base.apk 内,nativeInit 的 dladdr 自推导路径拿不到
    // ggml_backend_load_all_from_path 需要的目录(Sprint 48 踩过,加载必失败)
    packaging {
        jniLibs { useLegacyPackaging = true }
    }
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

    // 仪器测试:MuseLocalProviderBatteryInstrumentedTest 走真实生产入口跑题库
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation("androidx.test:runner:1.6.2")

    // JVM 单测:MuseLocalProviderVisionPromptTest 锁住视觉问句抽取(纯函数,秒级)
    testImplementation(libs.junit)
}