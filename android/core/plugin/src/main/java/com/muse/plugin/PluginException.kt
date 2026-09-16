// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// 错误模型 + 版本兼容工具
// Sprint 27.1:对齐 sdkshared/error.go

package com.muse.plugin

/**
 * 错误码(对齐 sdkshared ErrorCode)
 *
 * Plugin 加载、Capability 调用、RSI 流程中的错误都用此表示
 */
enum class ErrorCode(val code: String, val retryable: Boolean = false) {
    /** Plugin 版本与 Muse 不兼容 */
    PLUGIN_VERSION_MISMATCH("PLUGIN_VERSION_MISMATCH"),

    /** 签名验证失败(可能是供应链攻击,严重告警) */
    PLUGIN_SIGNATURE_INVALID("PLUGIN_SIGNATURE_INVALID"),

    /** artifact 文件损坏(下载中断、磁盘错误等) */
    PLUGIN_ARTIFACT_CORRUPTED("PLUGIN_ARTIFACT_CORRUPTED"),

    /** Plugin 不支持请求的 Capability */
    CAPABILITY_UNAVAILABLE("CAPABILITY_UNAVAILABLE"),

    /** 推理超时 */
    INFERENCE_TIMEOUT("INFERENCE_TIMEOUT", retryable = true),

    /** 记忆存储配额超限 */
    MEMORY_QUOTA_EXCEEDED("MEMORY_QUOTA_EXCEEDED"),

    /** RSI Promoter 拒绝(决策不通过) */
    RSI_PROMOTER_REJECTED("RSI_PROMOTER_REJECTED"),

    /** 沙箱 smoke test 失败 */
    SANDBOX_TEST_FAIL("SANDBOX_TEST_FAIL"),

    /** 内部错误 */
    INTERNAL_ERROR("INTERNAL_ERROR", retryable = true),

    /** 用户主动取消 */
    USER_CANCELLED("USER_CANCELLED"),

    /** Capability 抛出的异常 */
    CAPABILITY_EXCEPTION("CAPABILITY_EXCEPTION", retryable = true);
}

/**
 * Plugin 异常(Muse 端捕获并降级)
 */
class PluginException(
    val errorCode: ErrorCode,
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause) {
    val retryable: Boolean get() = errorCode.retryable

    override fun toString(): String =
        "PluginException(code=${errorCode.code}, retryable=$retryable, message=$message)"
}

/**
 * 版本兼容检查
 *
 * 严格 semver 比较:Major.Minor 强对齐,Patch 不影响兼容
 */
object VersionMatcher {
    /**
     * 检查 Plugin Manifest 是否与 Muse 版本兼容
     *
     * @param museVersion 当前 Muse 版本(如 "1.0.0")
     * @param manifest Plugin Manifest
     * @return true 表示兼容,可以加载
     */
    fun isCompatible(museVersion: String, manifest: PluginManifest): Boolean {
        val (mMaj, mMin, mPat) = parseSemver(museVersion)
        val (minMaj, minMin, minPat) = parseSemver(manifest.minHostVersion)
        if (mMaj < minMaj) return false
        if (mMaj == minMaj && mMin < minMin) return false
        if (mMaj == minMaj && mMin == minMin && mPat < minPat) return false

        manifest.maxHostVersion?.let { max ->
            val (maxMaj, maxMin, maxPat) = parseSemver(max)
            if (mMaj > maxMaj) return false
            if (mMaj == maxMaj && mMin > maxMin) return false
            if (mMaj == maxMaj && mMin == maxMin && mPat > maxPat) return false
        }
        return true
    }

    /**
     * 检查是否需要更新(本地版本 < 最新版本)
     */
    fun needsUpdate(localVersion: String, remoteVersion: String): Boolean {
        val (lMaj, lMin, lPat) = parseSemver(localVersion)
        val (rMaj, rMin, rPat) = parseSemver(remoteVersion)
        if (lMaj != rMaj) return lMaj < rMaj
        if (lMin != rMin) return lMin < rMin
        return lPat < rPat
    }

    private val SEMVER_REGEX = Regex("""^(\d+)\.(\d+)\.(\d+)(?:-[a-zA-Z0-9.-]+)?$""")

    private fun parseSemver(v: String): Triple<Int, Int, Int> {
        val match = SEMVER_REGEX.matchEntire(v.removeSuffix("-SNAPSHOT"))
            ?: throw IllegalArgumentException("invalid semver: $v")
        return Triple(
            match.groupValues[1].toInt(),
            match.groupValues[2].toInt(),
            match.groupValues[3].toInt()
        )
    }
}
