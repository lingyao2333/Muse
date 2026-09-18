// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MainActivity — Phase D v4:Navigation Compose 启动入口
//
// 变化:M1/M2 期间内联的 MuseStartupScreen + MuseStartupViewModel 全部迁出
// (分别搬到 feature/chat 与 feature/persona)。
// 当前 MainActivity 仅承担 setContent + MuseTheme 包装。

package com.muse.app

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity  // M3.5: BiometricPrompt 需要 FragmentActivity host
import com.muse.app.ui.nav.MuseNavGraph
import com.muse.app.ui.theme.MuseTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : FragmentActivity() {  // M3.5:ComponentActivity → FragmentActivity(BiometricPrompt 依赖)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            MuseTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    MuseNavGraph()
                }
            }
        }
    }
}
