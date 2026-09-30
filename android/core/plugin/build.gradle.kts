// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// core/plugin — Plugin SPI 契约层(Muse ↔ 鸿元 SDK)
//
// Sprint 27.1:把 Muse 与鸿元基座按 Plugin SPI 模式打通
// - MusePlugin 顶层接口
// - 9 个 Capability 子接口
// - HostAPI 反向调用接口
// - 与 GrandSource sdkshared/plugin_contract.go 一一对应
//
// 不依赖任何 JNA / .so — 纯 Kotlin 契约层
// Loader 实装在 Sprint 27.3+ 各平台

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)  // PluginManifest JSON 序列化
}

android {
    namespace = "com.muse.plugin"
    compileSdk = 35

    defaultConfig {
        // Sprint 27 修订:提升到 33 以支持 ed25519(java.security.spec.EdEC*)
        // Android 13+ (2022 发布),2026 年项目合理基线
        minSdk = 33
        // Sprint 36+:enable instrumented test runner for ScheduledTaskRegistry 端到端验证
        // 注:需 androidx.test:runner 依赖(Sprint 34+ 已确认在 example-plugin 模块加过)
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests {
            // 让 android.util.Log 等 Android framework 调用在 JVM 单元测试中返回默认值
            // 而不是抛 "Method ... not mocked"
            isReturnDefaultValues = true
        }
    }
}

dependencies {
    // Sprint 28.2:Plugin loader 需要 JNA(为外部 plugin dlopen + muse_plugin_entry 符号解析)
    // 镜像 :core:hongyuan 的 fileTree 模式 — 离线 maven 镜像不保证 JNA AAR 可达,本地最稳
    implementation(fileTree("libs") { include("*.aar") })

// Sprint 39: lint AAR 禁用逻辑在根 build.gradle.kts(taskGraph.whenReady)统一处理

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation("androidx.test:runner:1.6.2")
    // Sprint 58.1: dlopen 测试需要 hongyuan-sdk.so 进测试 APK(此前依赖 app APK 提供, 自 instrumented 后缺失)
    androidTestImplementation(project(":core:hongyuan"))
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
