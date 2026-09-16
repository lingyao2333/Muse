// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseApp.swift — iOS 主 App target 入口(Sprint 27.14 骨架)
//
// 状态:
//   - 尚未启用(Sprint 27.14 仅完成 MuseCore 模块)
//   - 当前文件仅作占位 + 集成注释
//   - 等 Muse iOS 客户端启动时(App target 配 Xcode 工程)再行填充
//
// 与 Android 端的入口对照:
//   - Android Application: MuseApp.kt @HiltAndroidApp
//   - iOS App: @main App struct + Scene Phase
//   - Android Compose: MainActivity -> NavGraph
//   - iOS SwiftUI: WindowGroup -> RootView

import SwiftUI
import MuseCoreLoRA
import MuseCoreRSI
import MuseCorePlugin

@main
struct MuseApp: App {

    init() {
        // 触发 PluginManager 初始化
        _ = MuseCorePluginManager.shared
    }

    var body: some Scene {
        WindowGroup {
            // 等 Muse iOS 客户端启动时填实(对应 Android 的 MainActivity + NavGraph)
            RootView()
        }
    }
}

/// 根视图(Sprint 27.14 仅占位 — iOS 客户端启动时填实)
struct RootView: View {
    var body: some View {
        Text("Muse iOS — Sprint 27.14 骨架")
            .padding()
    }
}