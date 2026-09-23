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
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // 内部模块
    implementation(project(":core:protocol"))
    implementation(project(":core:memory"))
    implementation(project(":core:hongyuan"))
    implementation(project(":core:local"))  // Phase F: Muse 本地 llama.cpp 推理(走 MuseLocalProvider)
    implementation(project(":core:cache"))  // Phase M: 鸿元 cache provider
    implementation(project(":core:remote"))  // Phase M4: 鸿元 remote provider (stub)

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
    // Sprint 42 GAP-1: MuseHybridDispatcher 调度矩阵测试
    // mockk-agent 注入支持 mock final class(MuseCacheProvider 等)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.mockk)
    testImplementation(libs.mockk.agent)
}
