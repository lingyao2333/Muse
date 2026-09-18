// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Complexity — 输入复杂度级别
// 详见 .harness/docs/inference-routing.md §2.3

package com.muse.inference

enum class Complexity {
    /** 简单输入(< 20 token、无问号) */
    SIMPLE,

    /** 中等输入(20-100 token) */
    MEDIUM,

    /** 复杂输入(> 100 token 或需要工具/记忆) */
    COMPLEX,
    ;

    companion object {
        /**
         * 启发式复杂度估算(Phase C 占位,Phase C.5 接 HongyuanSDK_ClassifyComplexity LLM)
         *
         * 规则(来自 .harness/docs/inference-routing.md §2.3):
         *   - < 20 token 且无 "?" → SIMPLE
         *   - < 100 token → MEDIUM
         *   - else → COMPLEX
         */
        fun estimate(input: String): Complexity {
            val tokens = approximateTokens(input)
            val hasQuestion = input.contains('?')
            return when {
                tokens < 20 && !hasQuestion -> SIMPLE
                tokens < 100 -> MEDIUM
                else -> COMPLEX
            }
        }

        /** 粗略 token 估算:西方字符 ~4 字符/token,中文 ~1.5 字符/token */
        private fun approximateTokens(input: String): Int {
            val chinese = input.count { it.code in 0x4E00..0x9FFF }
            val other = input.length - chinese
            return (chinese / 1.5).toInt() + (other / 4)
        }
    }
}
