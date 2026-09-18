// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// core/memory — Muse 记忆引擎
// Phase B 实装:Room + SQLCipher + Repository + Hilt 注入
// 详细规划见:
//   - .harness/docs/persona-protocol.md §2.4 (MemoryItem data class)
//   - docs/MVP_PATH.md §Phase B
//   - docs/architecture/data-model.md (Room schema)

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.muse.memory"
    compileSdk = 35

    defaultConfig {
        minSdk = 26

        // Room schema 导出位置(便于 Phase B.5 写 Migration)
        // 生成 JSON schema 到 core/memory/schemas/(应在 .gitignore 中跟踪)
        ksp {
            arg("room.schemaLocation", "$projectDir/schemas")
            arg("room.incremental", "true")
        }

        // v45.30 Sprint 27+:androidTest 跑 SQLCipher + 真 native lib,
        // emulator x86_64 (muse_test_34) 已在本地 emulator 列表中
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
    implementation(project(":core:hongyuan"))

    // Kotlin 标准库
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)

    // Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // AndroidX SQLite(SupportSQLiteOpenHelper.Factory 接口)
    implementation(libs.androidx.sqlite)
    implementation(libs.androidx.sqlite.framework)

    // SQLCipher 4.6.x(整库加密)
    implementation(libs.sqlcipher.android)

    // M3 加密:AndroidX security-crypto(MasterKey + EncryptedFile 包装 32 字节 SQLCipher passphrase)
    implementation(libs.androidx.security.crypto)

    // M3.5:BiometricGate 走 androidx.biometric + FragmentActivity
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment.ktx)

    // M2-B.5/F 测试依赖(JVM unit test, mock 逻辑层)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.robolectric)
    testImplementation(libs.mockk)
    testImplementation(libs.androidx.test.core)  // ApplicationProvider

    // v45.30 Sprint 27+:androidTest — emulator x86_64 跑真 SQLCipher native lib
    // (Bionic libc 兼容,不能在 JVM unit test 跑)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation("androidx.test:runner:1.6.1")
    androidTestImplementation(libs.androidx.test.core)
}

// v45.30 Sprint 27+:SqlCipherEncryptionTest 已从 src/test/ 移到 src/androidTest/。
// 之前 Sprint 26.5 尝试在 JVM unit test 加载 libsqlcipher.so 是错误路径:
// - Windows JVM:machine code=0x0(非 PE 格式)
// - WSL2 Linux JVM:glibc version conflict(Android NDK libsqlcipher.so 是 Bionic 编译的)
// 修复路径:androidTest 在 emulator x86_64 跑(Bionic libc 兼容),
//           这与 Sprint 26.5 RealJnaLoadTest 同路径。
//
// 旧的 copySqlCipherNativeLib task + java.library.path hack 已移除。


