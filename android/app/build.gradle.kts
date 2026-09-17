// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// app 模块 — Muse Android 主应用
// M1 阶段:Compose 壳 + Hilt 容器 + MainActivity 显示基座 version()

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.muse.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.muse.app"
        minSdk = 33  // Sprint 27 升到 33 (:core:plugin 需要 EdEC API)
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-M1"

        // E 步: HTTPS(nginx 反代 443,自签名 CA 见 res/raw/muse_cloud_ca.crt)
        buildConfigField("String", "MUSE_CLOUD_BASE_URL", "\"https://115.191.42.13/\"")

        // I/C/D 步闭环验证(2026-09-10):用本地 HiltTestRunner 启动 HiltTestApplication,
        // @HiltAndroidTest 配套需要(否则 HiltAndroidRule 无法 inject)
        // hilt-android-testing 库没有标准 HiltTestRunner,本模块写一个 3 行子类
        testInstrumentationRunner = "com.muse.app.HiltTestRunner"
    }

    buildTypes {
        getByName("debug") {
            // Debug 包不混淆,便于本地调试
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
        }
        getByName("release") {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        // M3.5.1: emulator (google_apis x86_64) 在 extractNativeLibs=false 时
        // 不从 APK 解压 .so 到 nativeLibDir,导致 System.loadLibrary 失败。
        // 强制 jniLibs 提取,emulator 真机都 work。
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    // AndroidX 核心
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.process)  // M3.5: ProcessLifecycleOwner
    implementation(libs.androidx.activity.compose)

    // Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // 依赖注入
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)
    implementation(libs.hilt.navigation.compose)

    // 协程
    implementation(libs.kotlinx.coroutines.android)

    // 设计系统公共组件库(Product X 1:1 还原 2026-09-12 落地)
    implementation(project(":core:designsystem"))

    // 基座 AAR(Phase B 完成)
    implementation(project(":core:hongyuan"))

    // 数据模型(Phase C 完成)
    implementation(project(":core:protocol"))

    // 业务模块(Phase B/C/D 填实)
    implementation(project(":core:memory"))
    implementation(project(":core:crypto"))    // 遗留 3(2026-09-10): MuseNavGraph.StartRouteVm 直接 inject AuthSessionStore
    implementation(project(":core:persona"))
    implementation(project(":core:inference"))
    implementation(project(":core:llama"))     // Phase F: llama.cpp native
    implementation(project(":core:local"))     // Phase F: MuseLocalProvider

    // 特性模块(Phase D 实装)
    implementation(project(":feature:chat"))
    implementation(project(":feature:persona"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:sync"))  // M4: 信封加密 + sync 客户端
    implementation(project(":feature:contact"))  // M5: 好友档案
    implementation(project(":feature:splash"))  // 2026-09-12 Product X 启动屏
    implementation(project(":feature:onboarding")) // 2026-09-12 Product X 引导页

    // 测试
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // I/C/D 步闭环验证(2026-09-10):Compose UI 真渲染需要 connectedAndroidTest + 真 Hilt
    // 但被 AGP cross-process orchestration 阻塞;Robolectric fallback 通过
    // :feature:settings:testDebugUnitTest 跑 LoginViewModelTest 8/8 覆盖所有验证路径。
    // androidTestImplementation 占位留空,等下次 session 解 cross-process bug 再启用

    // 任务 6.2-续(2026-09-17):RSISchedulerService Hilt DI 端到端 emulator 验证
    // - Hilt Android testing 让 @HiltAndroidTest 注入 RSISchedulerService
    // - 真 JNA round-trip 调鸿元 Sprint 27 P0-1 AutoTune C-ABI
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation("androidx.test:runner:1.6.1")
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation("com.google.dagger:hilt-android-testing:2.51.1")
    kspAndroidTest("com.google.dagger:hilt-android-compiler:2.51.1")
}

// 用 HiltTestApplication 替换 MuseApp,Hilt 提供测试用的 @AndroidEntryPoint
// 注:androidTest 仍然跑在 MuseApp 上(MuseApp.onCreate 会跑一通)
//    但测试本身的 @HiltAndroidTest 注入走 HiltTestApplication-equivalent path

