// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// feature/chat — 对话 UI(Phase D 填实)
// M1 占位:仅保证模块可被 include

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.muse.feature.chat"
    compileSdk = 35
    defaultConfig { minSdk = 33 }  // 依赖 :core:inference/:core:local(→:core:llama,均 minSdk 33);androidTest APK 清单合并要求 consumer ≥ provider
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    implementation(project(":core:protocol"))
    implementation(project(":core:persona"))
    implementation(project(":core:memory"))
    implementation(project(":core:inference"))
    implementation(project(":core:local")) // Sprint 49: chat 底部模型徽标读 activeModelName
    implementation(project(":core:hongyuan"))
    implementation(project(":core:designsystem"))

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
    implementation(libs.kotlinx.serialization.json)

    // Hilt(Phase D 接入 ViewModel + Repository)
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)
    implementation(libs.hilt.navigation.compose)

    // M3.5: LockedCard 需要 FragmentActivity cast(BiometricPrompt host)
    implementation(libs.androidx.fragment.ktx)

    // 采集层:rememberLauncherForActivityResult(TakePicture / PickVisualMedia / RequestPermission)
    implementation(libs.androidx.activity.compose)
}
