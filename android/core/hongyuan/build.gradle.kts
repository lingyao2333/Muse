// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// core/hongyuan — 鸿元基座 AAR 消费模块
// 加载本地 lib/hongyuan-sdk.aar(由 ../GrandSource/dist/ 复制)
// + JNA 5.14.0 AAR(Android 端开箱即用)

import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)  // HybridResponse.serializer() 编译需要
}

android {
    namespace = "com.hongyuan.sdk"
    compileSdk = 35

    defaultConfig {
        minSdk = 26

        // consumer-rules.pro 自动随 AAR 发布,下游 app 集成时无需手动加
        consumerProguardFiles("consumer-rules.pro")

        // v45.29 Sprint 26.5 真 JNA emulator 验证:
        // - arm64-v8a: 生产 APK 主 ABI(主流现代设备)
        // - x86_64:    emulator-only 验证(用户偏好 emulator)
        // 鸿元 SDK AAR(hongyuan-sdk.aar)内含 jni/<abi>/libhongyuan-sdk.so,
        // fileTree 加载后 JNA `Native.load("hongyuan-sdk")` 自动从 jniLibs 取。
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }

        // AndroidJUnitRunner(androidx test runner)替代默认 InstrumentationTestRunner
        // 否则 @RunWith(AndroidJUnit4::class) 不被识别("No tests found" 错误)
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false  // 库本身不混淆,留给下游 app 决定
            consumerProguardFiles("consumer-rules.pro")
        }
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
    // 内部模块依赖(Phase E:需要 HybridResponse data class)
    implementation(project(":core:protocol"))

    // 鸿元基座 AAR + JNA 5.14.0 AAR 均通过本地 fileTree 加载
    // (因阿里云/腾讯 maven 镜像不保证 JNA AAR 可达,本地 fileTree 最稳)
    // - hongyuan-sdk.aar: 由 ../GrandSource/dist/hongyuan-sdk.aar 复制
    // - jna-5.14.0.aar: 由 E:/dev/downloads/jna-5.14.0.aar 复制(内嵌 jni/arm64-v8a/libjnidispatch.so)
    implementation(fileTree("libs") { include("*.aar") })

    // Kotlin 标准库(Phase E 序列化需要)
    implementation(libs.kotlinx.serialization.json)

    // Kotlin 标准库(库模块需要显式声明,JNA AAR 不带)
    implementation(libs.kotlinx.coroutines.android)

    // T2-B 单测:JNA wrapper 层覆盖(desktop JVM,无需 native lib,用 mock native)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    // v45.29 Sprint 26.5 emulator 真 JNA 验证
    // - 真 .so 加载:`Native.load("hongyuan-sdk")` 自动从 app 的 jniLibs/<abi>/ 取
    // - 跑鸿元真实 C-ABI:DualModelDecide + MemoryStoreEntry
    // - 需在 :app 的 build.gradle.kts 启用 emulator x86_64(默认 enabled)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation("androidx.test:runner:1.6.1")
}

// ============================================================
// 跨项目 C-ABI 完整性保证(Sprint 27 黄金契约 100% 对接后实装)
//
// 任务 9.1:防止 GrandSource 端改动 C-ABI / aar 哈希 而 Muse 端未跟进,导致运行时 segfault。
// 两个独立 task:
//   - checkAarIntegrity   :验证 libs/hongyuan-sdk.aar SHA256 匹配 HONGYUAN_AAR_SHA256.txt
//   - checkJnaContractAlign :扫 GrandSource contract_test.go 黄金面(单一 source of truth),
//                            对比 Muse V1 + V2 两个 JNA interface 的 binding 名一致
// ============================================================

val hongyuanAarFile = fileTree("libs") {
    include("hongyuan-sdk.aar")
}.files.firstOrNull()

val aarSha256File = file("libs/HONGYUAN_AAR_SHA256.txt")

tasks.register("checkAarIntegrity") {
    group = "verification"
    description = "校验 hongyuan-sdk.aar SHA256 匹配 HONGYUAN_AAR_SHA256.txt(防止 aar 被篡改/传输破损)"

    doLast {
        if (hongyuanAarFile == null || !hongyuanAarFile.exists()) {
            throw GradleException("hongyuan-sdk.aar not found in libs/;copy from ../GrandSource/dist/")
        }
        if (!aarSha256File.exists()) {
            throw GradleException("HONGYUAN_AAR_SHA256.txt not found in libs/")
        }

        val expectedLine = aarSha256File.readLines()
            .firstOrNull { it.trim().matches(Regex("^[0-9a-fA-F]{64}\\s+.+")) }
            ?: throw GradleException("HONGYUAN_AAR_SHA256.txt missing valid sha256 line")

        val expectedSha = expectedLine.trim().split(Regex("\\s+"))[0]
        val actualSha = run {
            val md = MessageDigest.getInstance("SHA-256")
            val bytes = hongyuanAarFile.readBytes()
            md.update(bytes)
            md.digest().joinToString("") { byte -> "%02x".format(byte) }
        }

        if (actualSha != expectedSha) {
            throw GradleException(
                "hongyuan-sdk.aar SHA256 mismatch!\n" +
                    "  expected: $expectedSha\n" +
                    "  actual:   $actualSha\n" +
                    "Hint: cd ../GrandSource && bash build/android/build-aar.sh --abi arm64-v8a,x86_64\n" +
                    "     cp dist/hongyuan-sdk.aar ../Muse/android/core/hongyuan/libs/\n" +
                    "     update HONGYUAN_AAR_SHA256.txt with new sha256"
            )
        }
        logger.lifecycle("[checkAarIntegrity] OK: hongyuan-sdk.aar sha256 = $actualSha")
    }
}

tasks.register("checkJnaContractAlign") {
    group = "verification"
    description = "对照 GrandSource sdkshared/contract_test.go 黄金清单(单一 source of truth)," +
        "验证 Muse V1 (HongyuanNative) + V2 (HongyuanV45Native) 两个 interface binding 名一致。" +
        "missing/extra binding 即 fail build,防止 Sprint 26 之前的'8 参 vs 2 参'漂移再发。"

    doLast {
        // 鸿元侧黄金契约 — 直接扫 GrandSource/sdkshared/contract_test.go(单一 source of truth)
        val contractTestFile = file("../../../../GrandSource/sdkshared/contract_test.go")
        if (!contractTestFile.exists()) {
            throw GradleException(
                "[checkJnaContractAlign] cannot find GrandSource/sdkshared/contract_test.go at " +
                    "$contractTestFile — 跨项目 CI 镜像需要 GrandSource repo 同盘"
            )
        }

        // 匹配 `^\t\t"HongyuanSDK_XXX",` 这种契约测试列出的 export 字符串
        val goldenExports: Set<String> = contractTestFile.readLines()
            .filter { it.trim().startsWith("\"HongyuanSDK_") }
            .mapNotNull { line ->
                Regex("\"(HongyuanSDK_[A-Za-z0-9_]+)\"").find(line.trim())?.groupValues?.get(1)
            }
            .toSet()

        if (goldenExports.size < 50) {
            throw GradleException(
                "[checkJnaContractAlign] 鸿元黄金面只扫到 ${goldenExports.size} export (< 50)," +
                    "请检查 contract_test.go 路径或格式"
            )
        }

        // 扫描 Muse V1 (HongyuanSDK.kt) + V2 (HongyuanV45Native.kt) 两个 interface 的 fun 名
        val sourceFiles = listOf(
            "src/main/java/com/hongyuan/sdk/HongyuanSDK.kt" to "V1",
            "src/main/java/com/hongyuan/sdk/v45/HongyuanV45Native.kt" to "V2",
        )

        val museBindings: MutableMap<String, String> = mutableMapOf()  // binding -> source file label
        for ((relPath, label) in sourceFiles) {
            val srcFile = file(relPath)
            if (!srcFile.exists()) {
                throw GradleException("[checkJnaContractAlign] Muse source file missing: $srcFile")
            }
            val bindings = srcFile.readLines()
                .mapNotNull { line ->
                    Regex("""fun\s+(HongyuanSDK_\w+)\s*\(""").find(line.trim())?.groupValues?.get(1)
                }
            for (b in bindings) museBindings[b] = label
        }

        val missing = goldenExports - museBindings.keys
        val extra = museBindings.keys - goldenExports

        if (missing.isNotEmpty()) {
            throw GradleException(
                "[checkJnaContractAlign] FAIL: Muse 缺 ${missing.size} binding(s):\n  " +
                    missing.sorted().joinToString("\n  ") + "\n" +
                    "Hint: open android/core/hongyuan/src/main/java/com/hongyuan/sdk/v45/HongyuanV45Native.kt " +
                    "(or HongyuanSDK.kt) and add the missing fun HongyuanSDK_*(...) binding"
            )
        }
        if (extra.isNotEmpty()) {
            throw GradleException(
                "[checkJnaContractAlign] FAIL: Muse 有 ${extra.size} 黄金清单外 binding:\n  " +
                    extra.sorted().joinToString("\n  ") + "\n" +
                    "Hint: 删除多余 binding 或 GrandSource 端加进 contract_test.go 黄金面"
            )
        }

        val v1Count = museBindings.count { it.value == "V1" }
        val v2Count = museBindings.count { it.value == "V2" }
        logger.lifecycle(
            "[checkJnaContractAlign] OK: 鸿元 ${goldenExports.size} 黄金 = Muse V1 $v1Count + V2 $v2Count " +
                "= ${museBindings.size} (100% aligned,跨项目实时 mirror GrandSource contract_test.go)"
        )
    }
}

// 每次正式 build 自动跑校验 — 防止开发者忘了 ./gradlew :core:hongyuan:check*
tasks.matching { it.name == "preBuild" || it.name == "assembleDebug" || it.name == "assembleRelease" }
    .configureEach {
        dependsOn("checkAarIntegrity")
        dependsOn("checkJnaContractAlign")
    }