// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// core/llama — Muse 本地推理引擎
// Phase F 实装:llama.cpp v0.4.0 Android NDK 集成
// 详细规划见 docs/PHASE_E_STATUS.md
//
// 参考:llama.cpp 官方示例 examples/llama.android/lib/build.gradle.kts
// 关键决策:
//   - vendor llama.cpp 源码到 src/main/cpp/llama.cpp-0.4.0/(已下载)
//   - 不用 NDK 27(无 NDK r25 兼容问题),直接用现有 NDK 26.1
//   - 只编 arm64-v8a(主流设备,x86_64 留给模拟器 + Phase 后)
//   - 关闭 OpenSSL / KLEIDIAI / OpenMP(减少二进制大小,移动端不需要)

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.muse.llama"
    compileSdk = 35

    ndkVersion = "26.1.10909125"  // 已有 NDK r25 不够;改 r26.1(已装)

    defaultConfig {
        minSdk = 33  // Phase F 提升 minSdk:llama.android 示例要求 API 33+
        consumerProguardFiles("consumer-rules.pro")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            // Phase F:arm64-v8a(真机) + x86_64(模拟器 SQLCipher 验证用)
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DBUILD_SHARED_LIBS=ON",
                    "-DLLAMA_BUILD_APP=OFF",
                    "-DLLAMA_BUILD_COMMON=ON",
                    "-DLLAMA_OPENSSL=OFF",       // 移动端不需要 TLS
                    "-DGGML_NATIVE=OFF",         // 不用 Android NDK 自带的 ggml,避免冲突
                    "-DGGML_BACKEND_DL=ON",
                    "-DGGML_CPU_ALL_VARIANTS=ON",
                    "-DGGML_LLAMAFILE=OFF",      // 减少体积
                    "-DGGML_OPENMP=ON",          // 性能(arm64 2-4 核)
                )
            }
        }
        aarMetadata {
            minCompileSdk = 35
        }
    }

    externalNativeBuild {
        cmake {
            path("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"  // NDK 26.1 自带 cmake 3.22.1 已通过 F.1 验证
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
        // Sprint 48:.so 解压到 /data/app/.../lib/(否则 nativeInit 的 dladdr 自推导
        // 路径是 base.apk!/lib/x86_64,ggml load_best 无法枚举 APK 内部 → reg_count=0,
        // 模型加载必失败)。主 app 已开,androidTest APK 也必须继承
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    // 内部模块
    implementation(project(":core:protocol"))  // HybridProvider 接口依赖

    // Kotlin 标准库
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)

    // 测试
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    // 仪器测试(Sprint 48:Sprint 46 写的 MuseLlamaRuntimeInstrumentedTest 从未编译过——缺 androidTest 依赖)
    androidTestImplementation(libs.androidx.junit)          // androidx.test.ext:junit:AndroidJUnit4 + junit 4.13 传递
    androidTestImplementation("androidx.test:runner:1.6.2") // AndroidJUnitRunner
}
