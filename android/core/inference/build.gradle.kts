// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// core/inference — Muse 推理路由
// Phase C 实装:三路路由决策 + 复杂度粗判 + Token 预算
// 详细规划见:
//   - .harness/docs/inference-routing.md (决策矩阵 + 运行时选型)
//   - docs/MVP_PATH.md §Phase C
//   - SPEC.md §10 (推理路由)

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.muse.inference"
    compileSdk = 35

    defaultConfig {
        minSdk = 33  // 传递依赖 :core:local → :core:llama(minSdk 33);androidTest APK 清单合并要求 consumer ≥ provider
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    // MuseLlamaRuntime 走真实 native .so,必须 legacy packaging:
    // 否则 .so 留在 base.apk 内,nativeInit 的 dladdr 自推导路径拿不到
    // ggml_backend_load_all_from_path 需要的目录(Sprint 48 踩过,加载必失败)
    packaging {
        jniLibs { useLegacyPackaging = true }
    }
}

dependencies {
    // 内部模块
    implementation(project(":core:protocol"))
    implementation(project(":core:memory"))
    implementation(project(":core:hongyuan"))
    implementation(project(":core:local"))  // Phase F: Muse 本地 llama.cpp 推理(走 MuseLocalProvider)
    implementation(project(":core:cache"))  // Phase M: 鸿元 cache provider

    // Sprint 39: OrchestrationPathBackend 直接调 com.hongyuan.sdk.HongyuanSDK
    // :core:hongyuan 走 implementation 不会把 fileTree aar 透出 — 这里补一份
    implementation(files("../hongyuan/libs/hongyuan-sdk.aar"))

    // Kotlin 标准库
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)

    // 单测:InferenceRouterDualModelAdapter 包装层覆盖
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockk) // NetworkStatusMonitorTest:mock ConnectivityManager/NetworkCapabilities

    // 仪器测试:MemoryUtilityInstrumentedTest 走真实 llama.cpp 端侧推理做记忆效用评测
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation(project(":core:llama")) // MuseLlamaRuntime(真实 native .so)
}
