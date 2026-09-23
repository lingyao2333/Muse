// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// core/remote — 鸿元 HybridDispatcher remote Provider(Muse 端 stub)
//
// Phase M4:接 MuseCloud HTTP 客户端(OpenAI 兼容 /api/v1/chat)

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.muse.remote"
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

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)

    // Sprint 42: MuseRemoteProvider 改调 MuseCloud /api/v1/chat/completions(Bearer access_token)
    // 不再需要 DataStore / mockk / mockwebserver
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
}
