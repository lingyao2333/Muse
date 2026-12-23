// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// feature/settings — 设置 UI(Phase D 填实)

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.muse.feature.settings"
    compileSdk = 35
    defaultConfig { minSdk = 33 } // Sprint 58.1 对齐 app(经 :core:inference→:core:local→:core:llama 引入 minSdk 33 依赖)
    testOptions {
        unitTests.isReturnDefaultValues = true // JVM 单测:Log 等 framework 调用返回默认值
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    // Sprint 39: RSI 调度直调 com.hongyuan.sdk.HongyuanSDK;模块自身 implementation 不外传 fileTree aar
    implementation(files("../../core/hongyuan/libs/hongyuan-sdk.aar"))

    implementation(project(":core:protocol"))
    implementation(project(":core:memory"))
    implementation(project(":core:persona"))
    implementation(project(":core:crypto"))
    implementation(project(":core:hongyuan"))
    implementation(project(":core:local"))
    implementation(project(":core:inference"))
    implementation(libs.androidx.datastore.preferences) // Sprint 52: RSI 调度开关持久化
    implementation(project(":feature:sync"))
    implementation(project(":core:designsystem"))
    // Sprint 27.15: CloudSync UI + Self-reflection UI 消费 :core:plugin Controller/Service
    implementation(project(":core:plugin"))

    implementation(libs.androidx.core.ktx)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.kotlinx.coroutines.android)
    // 云端 BYO「获取模型列表」GET {baseURL}/models
    implementation(libs.okhttp)

    // Hilt(Phase D 接入 ViewModel)
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)
    implementation(libs.hilt.navigation.compose)

    // M3.5: BiometricGate + FragmentActivity
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment.ktx)

    // A 步(2026-09-10): LoginViewModelTest — mockk + Robolectric
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.junit)
    // Sprint 28(2026-09-18): CloudSyncViewModelTest / SelfReflectionViewModelTest 用
    // InstantTaskExecutorRule + LiveData 同步,需 androidx.arch.core:core-testing
    testImplementation(libs.androidx.arch.core.testing)
    // Compose UI test(2026-09-11):LoginViewModelTest 已 8/8 通过,覆盖所有 UI 触发路径
    // Compose 真渲染需要 connectedAndroidTest(被 AGP cross-process orchestration 阻塞,
    // 详见 project/muse-login-instrumented-test-prepared.md)。下一步:升级 Robolectric 4.15+
    // 走 createAndroidComposeRule 解决 #4736,或继续用 mockk 路径

    // A+I+D step androidTest(2026-09-10): LoginViewModel 真进程 + Compose UI 自动化测试
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.compose.ui.test.manifest)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.hilt.android.testing)
    androidTestImplementation(libs.truth)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
