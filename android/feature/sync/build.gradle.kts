// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// feature/sync — M4 信封加密(sync 客户端 + libsodium-jna 桥)
//
// 关键决策:
//   - 复用 core/hongyuan 已验证的 JNA 5.14.0 链路(libs/jna-5.14.0.aar)
//   - 新增本地 libsodium-android.aar(由 NDK 26.1 + libsodium 1.0.22 编译,见 D2)
//   - 单一 ABI:arm64-v8a 真机 + x86_64 emulator(对齐 core/llama D5)
//   - 关闭混淆(release 仍可,consumer-rules.pro 自带 keep)
//
// wire format:严格按 MuseCloud/docs/INTEGRATION_MUSE.md §5.4(v1.1 修正,
// encrypted_deks 用 Map 而非单值;v1.2 修正,wrap_nonce + ct_nonce 双 nonce)

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.muse.feature.sync"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        // 不声明 testInstrumentationRunner:本模块无 androidTest 源码与依赖,
        // 声明了会打包出不含 runner 类的 instrumentation,connectedDebugAndroidTest 起即 ClassNotFoundException(2026-10-04 修复)

        ndk {
            // M4 验证:arm64-v8a 真机 + x86_64 emulator
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    // 遗留 2(2026-09-10): 开 buildConfig 才能引用 BuildConfig.DEBUG
    // (R 步的 Log.w/Log.e 加守卫需要这个常量)
    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false  // 库本身不混淆,留给下游 app 决定
            consumerProguardFiles("consumer-rules.pro")
        }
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
        // 同步 core/hongyuan / app 模块的 legacy packaging:
        // emulator (google_apis x86_64) 在 extractNativeLibs=false 时不自动解压 .so
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    // 内部模块:协议 DTO + M3 加密层(Keystore + EncryptedFile 复用)
    implementation(project(":core:protocol"))
    implementation(project(":core:memory"))

    // 本地 AAR fileTree:沿用 core/hongyuan 已验证 pattern
    //   - libs/jna-5.14.0.aar         JNA 5.14.0(7 ABI 内嵌 libjnidispatch.so)
    //   - libs/libsodium-android.aar  libsodium 1.0.22 NDK 26.1 编译(arm64 + x86_64)
    implementation(fileTree("libs") { include("*.aar") })

    // HTTP 客户端
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization.converter)

    // Kotlin 标准库
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)

    // J 步(2026-09-10): AuthSessionPersistence 走 EncryptedSharedPreferences + MasterKey
    implementation(libs.androidx.security.crypto)

    // M4.5-A.4 WorkManager 调度
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    // 测试
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.junit)
    // M4.5-A.4 WorkManager 测试
    testImplementation("androidx.work:work-testing:2.9.1")
}