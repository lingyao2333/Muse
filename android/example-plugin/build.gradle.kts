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
        // Sprint 34+:emulator 上需要 .so 解压到 nativeLibraryDir(测试从
        // nativeLibraryDir 路径读 .so 做 ELF scan + dlopen)。AGP 8+ 默认
        // useLegacyPackaging=false,会把 .so 存在 apk 内不抽出,测试拿不到。
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    testImplementation(libs.junit)
    // Sprint 34+:androidx.test:runner 必须显式声明 — androidx.test.ext:junit
    // 只含 AndroidJUnit4 runner,不传递依赖 AndroidJUnitRunner instrumentation
    // (AndroidJUnitRunner 在 androidx.test:runner 中,被 testInstrumentationRunner 引用)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation("androidx.test:runner:1.6.2")
    // Sprint 32+:从本地 :core:plugin/libs/jna-5.14.0.aar 引用(含 Linux/Android dispatch libs)
    // 镜像 :core:plugin 的 fileTree 模式 — 离线 maven 镜像不保证 JNA AAR 可达,本地最稳
    implementation(fileTree("libs") { include("*.aar") })
    androidTestImplementation(fileTree("libs") { include("*.aar") })
}