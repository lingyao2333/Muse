// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Muse Android 顶层 Gradle 配置
// 镜像顺序沿用 GrandSource build/android/library/settings.gradle.kts(实战验证)

pluginManagement {
    repositories {
        // 国内开发优先:阿里云 google 镜像专门代理 Google Maven(AGP 插件),
        // 失败时回落到官方源
        maven { url = uri("https://maven.aliyun.com/repository/google") }
        maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
        maven { url = uri("https://mirrors.cloud.tencent.com/nexus/repository/maven-public/") }
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven { url = uri("https://maven.aliyun.com/repository/google") }
        maven { url = uri("https://mirrors.cloud.tencent.com/nexus/repository/maven-public/") }
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        google()
        mavenCentral()
    }
}

rootProject.name = "Muse-Android"

// 18 个子模块(Sprint 27.1 新增 :core:plugin — Plugin SPI 契约层):
//   :app                  - 主应用(application 插件)
//   :core:designsystem    - Muse 设计系统公共组件库(13 个 Muse* 组件,所有 feature 依赖)
//   :core:hongyuan        - 基座 AAR 消费(JNA 直连)
//   :core:plugin          - Sprint 27.1:Plugin SPI 契约层(Muse ↔ 鸿元 SDK,MusePlugin + Capability + HostAPI)
//   :core:protocol        - 数据模型(Persona/Session/Message 等)
//   :core:crypto          - M4.5-B 共享密码学(Argon2id + BIP39 + SaaSKeyWrapper)
//   :core:memory          - 记忆引擎(Phase B 填实)
//   :core:persona         - 人格引擎(Phase C 填实)
//   :core:inference       - 推理路由(Phase C 填实,Phase M 鸿元 dispatcher)
//   :core:llama           - Phase F:llama.cpp v0.4.0 本地推理(原生层)
//   :core:local           - Phase F:Muse 本地推理 Provider(Kotlin 层)
//   :example-plugin       - Sprint 28.9+:参考 plugin .so(arm64-v8a + x86_64)导出 6 个 C-ABI 符号
//   :core:cache           - Phase M:鸿元 HybridDispatcher cache Provider(记忆 Top-K 缓存)
//   :core:remote          - Phase M4:鸿元 HybridDispatcher remote Provider(stub)
//   :feature:chat         - 对话 UI(Phase D 填实)
//   :feature:persona      - 人格管理 UI(Phase D 填实)
//   :feature:settings     - 设置 UI(Phase D 填实)
//   :feature:sync         - M4 信封加密(sync 客户端 + libsodium-jna 桥)
//   :feature:contact      - Phase M5:好友档案(豆包/文心/OpenAI + MLKit 估龄)
//   :feature:splash       - 启动屏(紫青渐变 + Loading + 3s 后跳 Onboarding/Chat)
//   :feature:onboarding   - 首次启动引导(3 步轮播 + 跳过 + 创建/恢复入口)
include(":app")
include(":core:designsystem")
include(":core:hongyuan")
include(":core:plugin")
include(":core:protocol")
include(":core:crypto")
include(":core:memory")
include(":core:persona")
include(":core:inference")
include(":core:llama")
include(":core:local")
include(":example-plugin")
include(":core:cache")
include(":core:remote")
include(":feature:chat")
include(":feature:persona")
include(":feature:settings")
include(":feature:sync")
include(":feature:contact")
include(":feature:splash")
include(":feature:onboarding")
