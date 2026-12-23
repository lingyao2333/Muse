// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// app 模块 — Muse Android 主应用
// M1 阶段:Compose 壳 + Hilt 容器 + MainActivity 显示基座 version()

import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// Sprint 39: release 签名配置
// 读取优先级: android/keystore.properties(gitignored)→ 同名环境变量 → fallback debug key
// ⚠️ fallback debug key 仅用于本地 assembleRelease / R8 验证,禁止分发
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun signingProp(key: String): String? =
    keystoreProps.getProperty(key)?.takeIf { it.isNotBlank() } ?: System.getenv(key)

android {
    namespace = "com.muse.app"
    compileSdk = 35

    signingConfigs {
        create("release") {
            val storeFilePath = signingProp("MUSE_RELEASE_STORE_FILE")
            val resolvedStore = storeFilePath?.let { rootProject.file(it) }
            if (resolvedStore != null && resolvedStore.exists()) {
                storeFile = resolvedStore
                storePassword = signingProp("MUSE_RELEASE_STORE_PASSWORD")
                keyAlias = signingProp("MUSE_RELEASE_KEY_ALIAS")
                keyPassword = signingProp("MUSE_RELEASE_KEY_PASSWORD")
                logger.lifecycle("Sprint 39: release 使用生产 keystore ($storeFilePath)")
            } else {
                // fallback debug key(仅本地验证;分发前必须由 owner 提供真 keystore)
                storeFile = File(System.getProperty("user.home"), ".android/debug.keystore")
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
                logger.warn("Sprint 39: MUSE_RELEASE_* 未配置,release 回退到 debug key(禁止分发)")
            }
        }
    }

    // Sprint 40: production keystore shape check
    // muse-release-production.jks = owner 生成的生产 keystore(RSA 4096 / 30 年)
    // 非 production store 打出的 release 产物禁止分发(见 taskGraph 警告)
    val isReleaseStoreProduction: Boolean =
        signingProp("MUSE_RELEASE_STORE_FILE")?.contains("muse-release-production") == true
    ext["isReleaseStoreProduction"] = isReleaseStoreProduction

    gradle.taskGraph.whenReady {
        if (allTasks.any { it.name.contains("Release") } && !isReleaseStoreProduction) {
            logger.warn("Sprint 40: isReleaseStoreProduction=false — release 未使用 muse-release-production.jks,产物仅限本地验证,禁止分发")
        }
    }

    defaultConfig {
        applicationId = "com.muse.app"
        minSdk = 33  // Sprint 27 升到 33 (:core:plugin 需要 EdEC API)
        targetSdk = 35

        // A1(2026-12-23):MUSE_CLOUD_BASE_URL 改为可配置
        //   - 优先级: Gradle 属性 -PmuseCloudBaseUrl=... / ORG_GRADLE_PROJECT_museCloudBaseUrl
        //   - 未配置时: debug = 本地代理 http://localhost:8443/(adb reverse)
        //               release = 正式环境 https://115.191.42.13/
        //   - 版本号同样支持 -PmuseVersionCode / -PmuseVersionName 覆盖
        versionCode = providers.gradleProperty("museVersionCode").orNull?.toIntOrNull() ?: 2
        versionName = providers.gradleProperty("museVersionName").orNull ?: "0.2.0"

        // I/C/D 步闭环验证(2026-09-10):用本地 HiltTestRunner 启动 HiltTestApplication,
        // @HiltAndroidTest 配套需要(否则 HiltAndroidRule 无法 inject)
        // hilt-android-testing 库没有标准 HiltTestRunner,本模块写一个 3 行子类
        testInstrumentationRunner = "com.muse.app.HiltTestRunner"
    }

    buildTypes {
        val cloudBaseUrlOverride = providers.gradleProperty("museCloudBaseUrl").orNull
        getByName("debug") {
            // Debug 包不混淆,便于本地调试
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            buildConfigField(
                "String",
                "MUSE_CLOUD_BASE_URL",
                "\"${cloudBaseUrlOverride ?: "http://localhost:8443/"}\"",
            )
        }
        getByName("release") {
            isMinifyEnabled = true
            // Sprint 39: release 签名(见文件头 signingConfigs 配置)
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            buildConfigField(
                "String",
                "MUSE_CLOUD_BASE_URL",
                "\"${cloudBaseUrlOverride ?: "https://115.191.42.13/"}\"",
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

    // Sprint 39: JVM 单测中 android.util.Log 走默认返回值(MuseHostApi 等 host 层单测)
    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    // Sprint 39: 跳过 release lint vital(:core:hongyuan/:core:plugin 走本地 aar 依赖,
    // AGP 无法打 lint AAR;项目无 lint 发布需求,CI 另有 checkJnaContractAlign 等真校验)
    lint {
        checkReleaseBuilds = false
        abortOnError = false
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

    // Sprint 39: Plugin HostAPI 生产实现
    implementation(project(":core:plugin"))         // HostAPI / ScheduledTaskRegistry / HostScheduleCallback
    implementation(files("../core/plugin/libs/jna-5.14.0.aar")) // HostAPI.scheduleDelayedWithCallback 暴露 com.sun.jna.Pointer
    implementation(libs.okhttp)                     // host_net 专用(@Named pluginHostOkHttp)
    implementation(libs.androidx.security.crypto)   // EncryptedPrefsSecureKVStore
    implementation(libs.kotlinx.serialization.json) // PluginTaskDispatcher descriptor 解析

    // 测试
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockk)                      // Sprint 39: hostapi 单测
    testImplementation(libs.okhttp.mockwebserver)       // Sprint 39: hostNet 本地回环测试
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
    androidTestImplementation(project(":core:local"))   // Sprint 42: LocalModelManagerInstrumentedTest
    kspAndroidTest("com.google.dagger:hilt-android-compiler:2.51.1")
    // 记忆 4.1:MemoryManagementScreen Compose 仪器测试
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// 用 HiltTestApplication 替换 MuseApp,Hilt 提供测试用的 @AndroidEntryPoint
// 注:androidTest 仍然跑在 MuseApp 上(MuseApp.onCreate 会跑一通)
//    但测试本身的 @HiltAndroidTest 注入走 HiltTestApplication-equivalent path

