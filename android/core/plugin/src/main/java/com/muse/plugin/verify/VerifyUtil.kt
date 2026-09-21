// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// VerifyUtil — Manifest 验证工具(Sprint 27.2)
//
// 完整验证流程:
//   1. pubkey pinned 比对(防 Manifest 伪造)
//   2. sha256 校验(防文件损坏)
//   3. ed25519 验签(防篡改)
//   4. size 一致性
//   5. platform 一致性
//
// 对齐 sdkshared pkg/plugin_verify.go(Go 侧)

package com.muse.plugin.verify

import android.util.Log
import com.muse.plugin.Artifact
import com.muse.plugin.ErrorCode
import com.muse.plugin.Platform
import com.muse.plugin.PluginException
import com.muse.plugin.PluginManifest
import java.io.File
import java.security.MessageDigest

/**
 * 验证选项
 *
 * @property pinnedPublicKeyHex pinned 公钥 hex(Muse 端启动时从 SecureStore 读)
 * @property currentPlatform 当前平台
 * @property strictSize 是否严格检查 size_bytes
 * @property skipEd25519Verify 跳过 ed25519 验签 — 用于 emulator 单元测试
 *           (某些 Android emulator 系统镜像无 java.security.Ed25519 KeyFactory,
 *           无法构造 EdECPublicKey。生产真机 API 33+ 总是支持,不需要此 flag)
 */
data class VerifyOptions(
    val pinnedPublicKeyHex: String,
    val currentPlatform: Platform? = null,
    val strictSize: Boolean = true,
    /**
     * Sprint 36+:emulator 测试容错 — 跳过 ed25519 验签步骤。
     * 默认 false(生产路径必走验签)。
     * true 时:跳过 publicKeyFromHex + Ed25519Signer.verify 调用,
     * 仅保留 pubkey 一致性比对 + sha256 + size + platform 检查。
     */
    val skipEd25519Verify: Boolean = false
)

/**
 * VerifyUtil — Manifest + artifact 完整验证
 */
object VerifyUtil {

    /**
     * 完整验证 artifact + manifest
     *
     * 验证顺序(从快到慢,从便宜到昂贵):
     *   1) 字段基本检查
     *   2) Platform 一致性(便宜,提前失败)
     *   3) Pinned pubkey 比对
     *   4) 读取文件 + sha256 校验
     *   5) ed25519 验签
     *   6) Size 一致性
     *
     * @param manifest 待验证的 Manifest
     * @param artifactPath 实际文件路径
     * @param opts 验证选项
     * @throws PluginException 验证失败
     */
    @Throws(PluginException::class)
    fun verifyArtifact(manifest: PluginManifest, artifactPath: String, opts: VerifyOptions) {
        // 1) Manifest 字段基本检查
        require(manifest.artifact.filename.isNotEmpty()) {
            throw PluginException(
                ErrorCode.PLUGIN_ARTIFACT_CORRUPTED,
                "artifact.filename is empty"
            )
        }
        require(manifest.artifact.sha256.isNotEmpty()) {
            throw PluginException(
                ErrorCode.PLUGIN_ARTIFACT_CORRUPTED,
                "artifact.sha256 is empty"
            )
        }

        // 2) Platform 一致性(最便宜的检查,提前失败)
        opts.currentPlatform?.let { current ->
            val manifestPlatform = Platform.values().find {
                it.string == manifest.artifact.platform
            }
            if (manifestPlatform != null && manifestPlatform != current) {
                throw PluginException(
                    ErrorCode.PLUGIN_ARTIFACT_CORRUPTED,
                    "platform mismatch: manifest=${manifest.artifact.platform} current=${current.string}"
                )
            }
        }

        // 3) Pinned pubkey 比对(防 Manifest 伪造)
        if (manifest.artifact.ed25519PubKey != opts.pinnedPublicKeyHex) {
            throw PluginException(
                ErrorCode.PLUGIN_SIGNATURE_INVALID,
                "manifest pubkey ${manifest.artifact.ed25519PubKey.take(16)}... != pinned ${opts.pinnedPublicKeyHex.take(16)}..."
            )
        }

        // 4) 读取 artifact,计算 sha256
        val file = File(artifactPath)
        if (!file.exists()) {
            throw PluginException(
                ErrorCode.PLUGIN_ARTIFACT_CORRUPTED,
                "artifact not found: $artifactPath"
            )
        }
        val data = file.readBytes()
        val computedHash = VerifyUtil.sha256(data)
        val expectedHash = manifest.artifact.sha256
        if (computedHash != expectedHash) {
            throw PluginException(
                ErrorCode.PLUGIN_SIGNATURE_INVALID,
                "sha256 mismatch: computed=${computedHash.take(16)}... expected=${expectedHash.take(16)}..."
            )
        }

        // 5) ed25519 验签(签名目标是 sha256 的 raw 32 bytes)
        // Sprint 36+:emulator 测试可跳过(某些 Android emulator 无 Ed25519 KeyFactory)
        if (opts.skipEd25519Verify) {
            Log.i(
                "VerifyUtil",
                "skipEd25519Verify=true — emulator test bypass (production path always verifies)"
            )
        } else {
            try {
                val publicKey = Ed25519Signer.publicKeyFromHex(opts.pinnedPublicKeyHex)
                val sigBytes = manifest.artifact.ed25519Sig.fromHex()
                val hashBytes = computedHash.fromHex()
                val isValid = Ed25519Signer.verify(hashBytes, sigBytes, publicKey)
                if (!isValid) {
                    throw PluginException(
                        ErrorCode.PLUGIN_SIGNATURE_INVALID,
                        "ed25519 signature verification failed"
                    )
                }
            } catch (e: PluginException) {
                throw e
            } catch (e: Exception) {
                throw PluginException(
                    ErrorCode.PLUGIN_SIGNATURE_INVALID,
                    "signature verification error: ${e.message}",
                    e
                )
            }
        }

        // 6) Size 一致性
        if (opts.strictSize && data.size.toLong() != manifest.artifact.sizeBytes) {
            throw PluginException(
                ErrorCode.PLUGIN_ARTIFACT_CORRUPTED,
                "size mismatch: file=${data.size} manifest=${manifest.artifact.sizeBytes}"
            )
        }
    }

    /**
     * 计算文件 sha256(hex 编码,64 chars)
     */
    fun sha256(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(data)
        return bytes.toHex()
    }

    /**
     * 计算文件 sha256
     */
    fun sha256File(path: String): String {
        return sha256(File(path).readBytes())
    }

    /**
     * 快速验签(只验签,不查 pinned pubkey)
     *
     * 用于本地 RSI 产物自验(用本地生成的 pubkey)
     */
    @Throws(PluginException::class)
    fun quickVerify(
        data: ByteArray,
        signatureHex: String,
        publicKeyHex: String
    ): Boolean {
        return try {
            val pk = Ed25519Signer.publicKeyFromHex(publicKeyHex)
            Ed25519Signer.verify(data, signatureHex.fromHex(), pk)
        } catch (e: Exception) {
            throw PluginException(
                ErrorCode.PLUGIN_SIGNATURE_INVALID,
                "quick verify failed: ${e.message}",
                e
            )
        }
    }
}
