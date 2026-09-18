// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// feature/contact — 好友档案模块(Phase M5)
//
// 暂为空模块,Phase M5 实现:
//   - ContactProfileUploadScreen(选照片 + 双重同意弹窗)
//   - ContactProfileAnalyzer(MLKit 估龄 + 第三方 AI Provider 抽象)
//   - ProviderScreen(豆包/文心/OpenAI/手动 API Key 配置)
//   - ProviderConfigRepository(API Key 加密本地存)
//   - ContactProfileDetailScreen + ContactProfileListScreen
//   - Navigation 集成到 MuseNavGraph

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.muse.feature.contact"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    implementation(project(":core:protocol"))
    implementation(project(":core:designsystem"))  // MuseWatermark + Muse* 组件

    implementation(libs.androidx.core.ktx)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)

    // Room(好友档案持久化)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.kotlinx.coroutines.android)
    api(libs.kotlinx.serialization.json)

    implementation(libs.hilt.android)
    implementation(libs.hilt.navigation.compose)
    ksp(libs.hilt.android.compiler)
}
