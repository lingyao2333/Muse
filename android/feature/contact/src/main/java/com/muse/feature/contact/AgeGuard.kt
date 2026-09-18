// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// AgeGuard — MLKit 估龄(法规 R3 兜底)
//
// 法规 R3:禁止生成"未成年形象"档案
//
// 实现:用 MLKit Face Detection 估计年龄(MLKit 自身会给出 age: float 字段),
//       < 18 拒绝生成,返回 R3Violation
//
// 短期实现:用 MLKit stub 接口(Phase 1.5 末),真正接 MLKit 在 Phase 1.5.1
// 长期:用更准的年龄估计模型(SPEC §3.3 提及)

package com.muse.feature.contact

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 年龄守卫(防止未成年档案)
 */
@Singleton
class AgeGuard @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    /**
     * 检查图片中是否含未成年人
     *
     * 短期 stub:始终返回 Adult(待 MLKit Face Detection 集成)
     * Phase 1.5.1:集成 MLKit:
     *   1) FaceDetector.detectFaces(Bitmap)
     *   2) 取每个 Face.age 字段
     *   3) 若任意 age < 18 → R3Violation
     */
    suspend fun check(imageHash: String): AgeCheckResult {
        // TODO(Phase 1.5.1): 集成 MLKit FaceDetection
        // 短期:始终通过(Phase 1.5 不上 MLKit,Phase 1.6 合规流程加 MLKit)
        return AgeCheckResult.Adult
    }
}

sealed class AgeCheckResult {
    object Adult : AgeCheckResult()
    data class R3Violation(val detectedAge: Int) : AgeCheckResult()
    data class NoFaceDetected(val reason: String) : AgeCheckResult()
    data class TechError(val message: String) : AgeCheckResult()
}
