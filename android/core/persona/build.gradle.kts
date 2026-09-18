// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// core/persona — Muse 人格引擎
// Phase C 实装:PersonaEngine + StateFlow + Hilt 注入
// 详细规划见:
//   - .harness/docs/persona-protocol.md §3.1 (切换规则 + 禁止静默漂移)
//   - docs/MVP_PATH.md §Phase C
//   - SPEC.md §5 (人格协议)

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.muse.persona"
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

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        // emulator (google_apis x86_64) 在 extractNativeLibs=false 时不自动解压 .so
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    // 内部模块
    implementation(project(":core:protocol"))
    implementation(project(":core:memory"))

    // Kotlin 标准库
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)

    // M4.5-C: PRIVATE persona X25519 keypair 生成 + 持久化
    // 复用 feature/sync 同款 libsodium-android.aar(NDK 26.1 自编 arm64-v8a + x86_64)
    implementation(fileTree("libs") { include("*.aar") })

    // M2-B.5/F 测试依赖
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockk)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)
}
