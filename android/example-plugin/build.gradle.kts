// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// example-plugin/build.gradle.kts — Sprint 28.9+
//
// 产出 libexample-plugin.so(arm64-v8a + x86_64),作为 plugin 作者参考 + emulator test fixture
//
// C-ABI 6 符号:
//   muse_plugin_entry / Plugin_Manifest / Plugin_Capabilities /
//   Plugin_Init / Plugin_Shutdown / Capability_Invoke
//
// 镜像 :core:llama 的 NDK + CMake 模式,但极简化(无第三方依赖)

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.muse.exampleplugin"
    compileSdk = 35

    ndkVersion = "26.1.10909125"  // 镜像 :core:llama

    defaultConfig {
        minSdk = 33  // 镜像 :core:plugin minSdk(EdEC API 33+)
        consumerProguardFiles("consumer-rules.pro")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            // Sprint 28.9+:arm64-v8a(真机) + x86_64(emulator 验证)
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DBUILD_SHARED_LIBS=ON"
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
            version = "3.22.1"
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
    }
}

dependencies {
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    // Sprint 30+:instrumented test 不需要 JNA(用 System.loadLibrary + ELF scan)
    // JNA deps 留 Sprint 31+ 真 dlopen + dlsym 调用 6 个 C-ABI symbol 时再加
}