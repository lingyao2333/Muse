// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Muse Android 顶层 build.gradle.kts
// 仅声明所有插件版本,各子模块按需 apply

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
}

// Sprint 39: AGP 8.x 禁止"本地 .aar 依赖"参与 bundle*LocalLintAar(打包 lint 发布用 AAR)
// :core:hongyuan(hongyuan-sdk.aar + jna aar)与 :core:plugin(jna aar)走 fileTree 本地依赖,
// release 构建会在 bundleReleaseLocalLintAar 失败 — 该任务只服务 lint 发布,APK 组装不需要。
// 统一在 taskGraph 就绪后禁用(子项目脚本内 tasks.configureEach/afterEvaluate
// 均会撞 :core:hongyuan checkJnaContractAlign 的惰性 task 创建上下文)。
gradle.taskGraph.whenReady {
    allTasks
        .filter { it.name == "bundleReleaseLocalLintAar" || it.name == "bundleDebugLocalLintAar" }
        .forEach {
            logger.lifecycle("Sprint 39: disable ${it.path} (local .aar deps cannot bundle lint AAR)")
            it.enabled = false
        }
}
