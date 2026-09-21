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

import java.security.MessageDigest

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
    // Sprint 36+:PluginManager 真实加载外部 .so 测试需要 :core:plugin 的 PluginManager + AndroidPluginLoader
    // (本 module 只产出 .so + PluginSPI C-ABI,PluginManager 由 :core:plugin 提供)
    androidTestImplementation(project(":core:plugin"))
    // Sprint 32+:从本地 :core:plugin/libs/jna-5.14.0.aar 引用(含 Linux/Android dispatch libs)
    // 镜像 :core:plugin 的 fileTree 模式 — 离线 maven 镜像不保证 JNA AAR 可达,本地最稳
    implementation(fileTree("libs") { include("*.aar") })
    androidTestImplementation(fileTree("libs") { include("*.aar") })
}

// ====== Sprint 38+ plugin .so sha256 integrity check (镜像 :core:hongyuan checkAarIntegrity) ======
//
// 目的:防止 example_plugin.so 被意外替换 / 篡改 / 传输破损。
// 对比:
//   - :core:hongyuan checkAarIntegrity → 校验 hongyuan-sdk.aar(单一文件)
//   - :example:plugin checkPluginIntegrity → 校验 libexample_plugin.so(多 ABI,per-ABI sha256)
//
// 验证流程:
//   1. 读取 libs/EXAMPLE_PLUGIN_SHA256.txt(per-ABI sha256 钉)
//   2. 编译产出 build/intermediates/cxx/Release/<hash>/obj/<abi>/libexample_plugin.so
//   3. 计算 sha256,与 pinned 文件比对
//   4. 不匹配 → throw GradleException(构建失败,fail-fast)
//
// 注:此任务**不阻止编译**(不强制 dependsOn)— 开发者可选择跳过
// 跑 `gradle checkPluginIntegrity` 手动验证

val pluginSha256File = file("libs/EXAMPLE_PLUGIN_SHA256.txt")

tasks.register("checkPluginIntegrity") {
    group = "verification"
    description = "校验 example_plugin.so per-ABI SHA256 匹配 libs/EXAMPLE_PLUGIN_SHA256.txt"

    doLast {
        if (!pluginSha256File.exists()) {
            throw GradleException("EXAMPLE_PLUGIN_SHA256.txt not found in libs/")
        }

        val expectedByAbi: Map<String, String> = pluginSha256File.readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { line ->
                val parts = line.trim().split(Regex("\\s+"))
                if (parts.size != 2 || !parts[1].matches(Regex("^[0-9a-fA-F]{64}$"))) {
                    throw GradleException(
                        "EXAMPLE_PLUGIN_SHA256.txt malformed line: $line " +
                            "(expected: '<abi>  <64-hex-sha>')"
                    )
                }
                parts[0] to parts[1].lowercase()
            }

        if (expectedByAbi.isEmpty()) {
            throw GradleException("EXAMPLE_PLUGIN_SHA256.txt has no valid entries")
        }

        var allOk = true
        for ((abi, expectedSha) in expectedByAbi) {
            val soFile = file("build/intermediates/cxx/Release/5l3t5c2e/obj/$abi/libexample_plugin.so")
            if (!soFile.exists()) {
                logger.warn("[checkPluginIntegrity] $abi .so not found at $soFile " +
                    "(run :example-plugin:assembleDebug first)")
                allOk = false
                continue
            }
            val md = MessageDigest.getInstance("SHA-256")
            val bytes = soFile.readBytes()
            md.update(bytes)
            val actualSha = md.digest().joinToString("") { byte -> "%02x".format(byte) }
            if (actualSha != expectedSha) {
                logger.error(
                    "[checkPluginIntegrity] FAIL: $abi libexample_plugin.so sha256 mismatch!\n" +
                        "  expected: $expectedSha\n" +
                        "  actual:   $actualSha\n" +
                        "Hint: 修改 example_plugin.cpp 后,需手动 update libs/EXAMPLE_PLUGIN_SHA256.txt\n" +
                        "     (build 重新跑 assembleDebug 拿新 sha256)"
                )
                allOk = false
            } else {
                logger.lifecycle("[checkPluginIntegrity] OK: $abi libexample_plugin.so sha256 = $actualSha")
            }
        }

        if (!allOk) {
            throw GradleException(
                "example_plugin.so sha256 verification failed — 见上方 FAIL log"
            )
        }
    }
}