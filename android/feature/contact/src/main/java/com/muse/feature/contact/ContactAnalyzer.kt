// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ContactAnalyzer — 好友档案 AI 分析 Provider 抽象
//
// 法规约束:
// - 用户在 Settings → AI 服务商 填入 API Key(EncryptedSharedPreferences 加密本地存)
// - 客户端发起 HTTP(不通过 MuseCloud, 不通过鸿元基座)
// - 上传原图前 MLKit 估龄,未成年拒绝(R3)
// - AI 响应结果必须打 "由 AI 生成" 水印(R5)
//
// Provider 实现:豆包 / 文心 / OpenAI / 手动填写

package com.muse.feature.contact

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 好友档案 AI 分析 Provider 抽象
 */
interface ContactAnalyzerProvider {
    /** Provider 名称(UI 显示) */
    fun name(): String

    /** Provider ID(写入 ContactProfileEntity.aiProvider) */
    fun providerId(): String

    /** 是否可用(API Key 配置 / 网络 / etc) */
    fun available(): Boolean

    /**
     * 调用第三方 AI 分析图片
     *
     * @param imageBase64 原图的 base64 编码(PNG/JPEG,200-500KB 限)
     * @return AI 分析结果
     */
    suspend fun analyze(imageBase64: String): AnalyzerResult
}

/**
 * AI 分析结果
 */
data class AnalyzerResult(
    /** 性别 / 年龄段 / 风格 / 性格 等字段 */
    val fields: Map<String, String>,
    /** 整体置信度 0-1 */
    val confidence: Float,
    /** AI Provider ID("doubao" / "wenxin" / "openai" / "manual") */
    val providerId: String,
)

/**
 * 手动填写 Provider(不调任何 AI,用户手填)
 */
@Singleton
class ManualContactAnalyzerProvider @Inject constructor() : ContactAnalyzerProvider {
    override fun name(): String = "手动填写"
    override fun providerId(): String = "manual"
    override fun available(): Boolean = true
    override suspend fun analyze(imageBase64: String): AnalyzerResult =
        AnalyzerResult(emptyMap(), 0f, "manual")
}

/**
 * 豆包 Provider stub(Phase 1.5.1 接入实际 HTTP)
 */
@Singleton
class DoubaoContactAnalyzerProvider @Inject constructor(
    @ApplicationContext private val context: Context,
) : ContactAnalyzerProvider {
    override fun name(): String = "豆包(字节跳动)"
    override fun providerId(): String = "doubao"
    override fun available(): Boolean = false  // API Key 未填
    override suspend fun analyze(imageBase64: String): AnalyzerResult {
        // Phase 1.5.1:HTTP POST 豆包 API
        //   POST https://ark.cn-beijing.volces.com/api/v3/chat/completions
        //   Authorization: Bearer {DOUBAO_API_KEY}
        //   响应解析性别/年龄/风格/性格
        throw NotImplementedError("Doubao Provider 待 Phase 1.5.1 实装")
    }
}

/**
 * 文心 Provider stub
 */
@Singleton
class WenxinContactAnalyzerProvider @Inject constructor(
    @ApplicationContext private val context: Context,
) : ContactAnalyzerProvider {
    override fun name(): String = "文心一言(百度)"
    override fun providerId(): String = "wenxin"
    override fun available(): Boolean = false
    override suspend fun analyze(imageBase64: String): AnalyzerResult {
        // Phase 1.5.1:HTTP POST 文心 API
        throw NotImplementedError("Wenxin Provider 待 Phase 1.5.1 实装")
    }
}

/**
 * OpenAI Provider stub(跨境,需用户额外勾选合规)
 */
@Singleton
class OpenaiContactAnalyzerProvider @Inject constructor(
    @ApplicationContext private val context: Context,
) : ContactAnalyzerProvider {
    override fun name(): String = "OpenAI(跨境)"
    override fun providerId(): String = "openai"
    override fun available(): Boolean = false
    override suspend fun analyze(imageBase64: String): AnalyzerResult {
        // Phase 1.5.1:HTTP POST OpenAI API(用户需在 Settings 勾选"跨境数据"合规)
        throw NotImplementedError("OpenAI Provider 待 Phase 1.5.1 实装")
    }
}

/**
 * 好友档案分析编排
 *
 * 流程:
 * 1) MLKit 估龄(未成年拒绝 R3)
 * 2) 调用户选定 Provider 分析
 * 3) 返回结果 + 水印("🤖 由 AI 生成 · via {providerId}")
 */
@Singleton
class ContactAnalyzer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val ageGuard: AgeGuard,
    private val manual: ManualContactAnalyzerProvider,
    private val doubao: DoubaoContactAnalyzerProvider,
    private val wenxin: WenxinContactAnalyzerProvider,
    private val openai: OpenaiContactAnalyzerProvider,
) {
    /**
     * 完整分析流程(包含年龄守卫 + AI 分析)
     */
    suspend fun analyze(
        imageHash: String,
        imageBase64: String,
        providerId: String,
    ): AnalysisOutcome {
        // 1. 年龄守卫(法规 R3 兜底)
        when (val ageCheck = ageGuard.check(imageHash)) {
            is AgeCheckResult.R3Violation -> return AnalysisOutcome.R3Violation(ageCheck.detectedAge)
            is AgeCheckResult.NoFaceDetected -> return AnalysisOutcome.NoFaceDetected(ageCheck.reason)
            is AgeCheckResult.TechError -> return AnalysisOutcome.TechError(ageCheck.message)
            is AgeCheckResult.Adult -> Unit  // 通过
        }

        // 2. 调用户选定的 Provider
        val provider: ContactAnalyzerProvider = when (providerId) {
            "manual" -> manual
            "doubao" -> doubao
            "wenxin" -> wenxin
            "openai" -> openai
            else -> manual
        }

        if (!provider.available()) {
            return AnalysisOutcome.ProviderUnavailable(provider.name())
        }

        return try {
            val result = provider.analyze(imageBase64)
            AnalysisOutcome.Success(result, providerId)
        } catch (e: Exception) {
            AnalysisOutcome.TechError(e.message ?: "未知错误")
        }
    }

    /** 列出所有可用 Provider(UI 设置页用) */
    fun allProviders(): List<ContactAnalyzerProvider> = listOf(manual, doubao, wenxin, openai)
}

/**
 * 分析结果(更精细的 sealed class)
 */
sealed class AnalysisOutcome {
    data class Success(
        val result: AnalyzerResult,
        val providerId: String,
    ) : AnalysisOutcome()

    data class R3Violation(val detectedAge: Int) : AnalysisOutcome()
    data class NoFaceDetected(val reason: String) : AnalysisOutcome()
    data class ProviderUnavailable(val providerName: String) : AnalysisOutcome()
    data class TechError(val message: String) : AnalysisOutcome()
}
