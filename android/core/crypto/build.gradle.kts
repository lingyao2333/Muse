// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// core/crypto — M4.5-B 共享密码学原语
//
// 范围:
//   - Argon2id 标准 PHC 字符串 hash/verify(密码登录)
//   - BIP39 助记词(12 词)生成 + seed 派生(跨设备恢复)
//   - SaaSKeyWrapper:DEK(mnemonic seed)→ 包裹本地密钥(SyncKeyPair 等)
//   - HKDF-SHA256 派生(已在 feature/sync 实现,这里封装共用)
//
// 边界:不进 AndroidKeystore / EncryptedFile 封装(那是 core:memory 的事)。
// 本模块只产出"密码学原语",持久化在调用方做。

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.muse.crypto"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // 内部模块
    implementation(project(":core:protocol"))
    implementation(project(":core:memory"))   // N+O 步:复用 SecureFileStore(EncryptedFile 抽象)

    // Kotlin 标准库
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // Hilt(为 SaaSKeyWrapper 后续接 Hilt 准备)
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)

    // M4.5-B 密码学
    implementation(libs.argon2.jvm) {
        // 排除 transitive jna-5.8.0 — 与 feature:sync 的 jna-5.14.0 AAR 冲突
        exclude(group = "net.java.dev.jna", module = "jna")
    }

    // M4.5-B HTTP client(AuthApi)
    implementation(libs.okhttp)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization.converter)

    // 测试
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockk)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.junit)
    // M4.5-C argon2-jvm 依赖 JNA,JVM 测试需要 jna jar 在 classpath
    testImplementation("net.java.dev.jna:jna:5.14.0")
}
