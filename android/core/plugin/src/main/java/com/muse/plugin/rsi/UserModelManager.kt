// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// UserModelManager — 用户主动导入模型的管理器(Sprint 27.9)
//
// 责任:
//   - 导入文件(Safari/UIDocumentPicker/AirDrop/URL/Share)
//   - 验证(sha256 + 可选签名)
//   - 复制到 user_imports/<dir>
//   - 持久化 UserModelIndex
//   - 提供 activate / deactivate / delete API

package com.muse.plugin.rsi

import android.content.Context
import android.util.Log
import com.muse.plugin.ErrorCode
import com.muse.plugin.Platform
import com.muse.plugin.PluginException
import com.muse.plugin.PluginManifest
import com.muse.plugin.Artifact as PluginArtifact
import com.muse.plugin.loader.PluginLoader
import com.muse.plugin.verify.VerifyUtil
import com.muse.plugin.verify.VerifyOptions
import com.muse.plugin.verify.PinnedPublicKeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * UserModelManager — 用户导入模型管理器
 */
class UserModelManager(
    private val context: Context? = null,
    private val loader: PluginLoader? = null,
    private val pinnedKeyStore: PinnedPublicKeyStore? = null,
    private val userImportsDirOverride: File? = null
) {
    private val userImportsDir: File = (userImportsDirOverride
        ?: context?.filesDir?.let { File(it, "user_imports") })
        ?.apply { mkdirs() }
        ?: throw IllegalStateException("either context or userImportsDirOverride required")

    private val indexFile: File = File(userImportsDir, "index.json")
    private val mutex = Mutex()
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private var index: UserModelIndex = loadIndex()

    /**
     * 列出所有导入的模型
     */
    suspend fun list(): List<UserModel> = mutex.withLock { index.models }

    /**
     * 列出当前激活的模型
     */
    suspend fun getActive(): UserModel? = mutex.withLock {
        index.models.firstOrNull { it.activated }
    }

    /**
     * 记忆 4.2:按人格作用域列出模型(绑定该人格或全局未绑定)
     */
    suspend fun listForPersona(personaId: String): List<UserModel> = mutex.withLock {
        index.models.filter { it.personaId == null || it.personaId == personaId }
    }

    /**
     * 记忆 4.2:把用户导入模型绑定到人格作用域
     *
     * 2026-12-24:已绑定其他人格时拒绝改绑(返回 false),防跨人格串用
     */
    suspend fun bindToPersona(modelId: String, personaId: String): Boolean = mutex.withLock {
        val existing = index.models.firstOrNull { it.id == modelId } ?: return@withLock false
        if (existing.personaId != null && existing.personaId != personaId) {
            Log.w(TAG, "model $modelId already bound to ${existing.personaId}, reject rebind to $personaId")
            return@withLock false
        }
        val newModels = index.models.map {
            if (it.id == modelId) it.copy(personaId = personaId) else it
        }
        index = index.copy(models = newModels)
        saveIndex()
        true
    }

    /**
     * 导入一个文件
     *
     * @param sourceFile 源文件(可以是任意位置)
     * @param source 来源类型
     * @param platform 模型平台(默认根据 extension 推断)
     * @return 导入的 UserModel
     */
    suspend fun importFile(
        sourceFile: File,
        source: ImportSource,
        platform: Platform? = null
    ): UserModel = withContext(Dispatchers.IO) {
        require(sourceFile.exists()) { "source file not found: ${sourceFile.absolutePath}" }

        val sha256 = VerifyUtil.sha256File(sourceFile.absolutePath)
        val detectedPlatform = platform ?: inferPlatform(sourceFile)
        val ext = sourceFile.extension
        val timestamp = System.currentTimeMillis()
        val id = sha256.take(16) + "-" + timestamp.toString(16)

        // 1) 复制到 user_imports/<id>.<ext>
        val targetName = "${id}.${ext}"
        val targetFile = File(userImportsDir, targetName)
        sourceFile.copyTo(targetFile, overwrite = true)

        // 2) 计算 κ(默认 0.0,用户首次使用后填充)
        val model = UserModel(
            id = id,
            displayName = sourceFile.nameWithoutExtension,
            filePath = targetFile.absolutePath,
            sizeBytes = targetFile.length(),
            sha256 = sha256,
            source = source.wire,
            platform = detectedPlatform.string,
            importedAt = System.nanoTime()
        )

        // 3) 添加到 index
        mutex.withLock {
            // 同 sha256 已存在 → 不重复
            if (index.models.any { it.sha256 == sha256 }) {
                Log.w(TAG, "model with sha256 already imported, skip")
                targetFile.delete()
                throw PluginException(
                    ErrorCode.PLUGIN_ARTIFACT_CORRUPTED,
                    "duplicate model (sha256 already exists)"
                )
            }
            index = index.copy(models = index.models + model)
            saveIndex()
        }

        Log.i(TAG, "imported model: ${model.displayName} (${model.sizeBytes} bytes, sha256=${sha256.take(8)}...)")
        model
    }

    /**
     * 激活指定模型(替换当前激活)
     */
    suspend fun activate(modelId: String): UserModel {
        val l = requireNotNull(loader) { "loader required for activate" }
        val ks = requireNotNull(pinnedKeyStore) { "pinnedKeyStore required for activate" }

        return mutex.withLock {
            val model = index.models.firstOrNull { it.id == modelId }
                ?: throw PluginException(ErrorCode.PLUGIN_ARTIFACT_CORRUPTED, "model not found: $modelId")
            if (model.activated) return model  // 已激活

            // 1) 构造 Manifest
            val keyPair = ks.getOrCreateLocalKeyPair()
            val pubKeyHex = com.muse.plugin.verify.Ed25519Signer.publicKeyToHex(keyPair.public)
            val sigBytes = com.muse.plugin.verify.Ed25519Signer.sign(
                model.sha256.fromHex(),
                keyPair.private
            )

            // sanitize plugin name to match regex ^[a-z][a-z0-9-]{2,32}$
            val sanitizedName = sanitizePluginName(model.displayName)

            val manifest = PluginManifest(
                name = sanitizedName,
                version = "1.0.0",
                minHostVersion = "1.0.0",
                gitCommit = model.id.take(8),
                buildTime = java.time.Instant.now().toString(),
                artifact = PluginArtifact(
                    filename = "${model.id}.${model.extension}",
                    sha256 = model.sha256,
                    ed25519Sig = sigBytes.toHex(),
                    ed25519PubKey = pubKeyHex,
                    sizeBytes = model.sizeBytes,
                    platform = model.platform
                ),
                capabilities = listOf("infer")
            )

            // 2) PluginLoader 流程
            val finalPath = l.swap(manifest, model.filePath)
            l.verify(manifest, finalPath, VerifyOptions(
                pinnedPublicKeyHex = pubKeyHex,
                currentPlatform = Platform.values().firstOrNull { it.string == model.platform }
            ))
            l.activate(manifest, finalPath)

            // 3) 更新 activated 状态
            val updated = index.models.map {
                if (it.id == modelId) it.copy(
                    activated = true,
                    lastActivatedAt = System.nanoTime()
                ) else it.copy(activated = false)
            }
            index = index.copy(models = updated)
            saveIndex()

            Log.i(TAG, "activated model: ${model.displayName}")
            updated.first { it.id == modelId }
        }
    }

    /**
     * 停用当前激活的模型(回退到内置默认)
     */
    suspend fun deactivate(modelId: String): Boolean = mutex.withLock {
        val updated = index.models.map {
            if (it.id == modelId) it.copy(activated = false) else it
        }
        index = index.copy(models = updated)
        saveIndex()
        true
    }

    /**
     * 删除模型(从磁盘 + index)
     */
    suspend fun delete(modelId: String): Boolean = mutex.withLock {
        val model = index.models.firstOrNull { it.id == modelId } ?: return@withLock false
        val file = File(model.filePath)
        if (file.exists()) file.delete()
        index = index.copy(models = index.models.filter { it.id != modelId })
        saveIndex()
        true
    }

    /**
     * 更新 κ 度量(本地 RSI 训练后)
     */
    suspend fun updateKappa(modelId: String, kappa: Double): Boolean = mutex.withLock {
        var updated = false
        val newModels = index.models.map {
            if (it.id == modelId) {
                updated = true
                it.copy(
                    kappa = kappa.coerceIn(0.0, 1.0),
                    trainingCount = it.trainingCount + 1
                )
            } else it
        }
        if (updated) {
            index = index.copy(models = newModels)
            saveIndex()
        }
        updated
    }

    private fun inferPlatform(file: File): Platform {
        return when (file.extension.lowercase()) {
            "mlmodelc", "mlmodel" -> Platform.IOS_ARM64
            "tflite" -> Platform.ANDROID_ARM64
            "onnx" -> Platform.LINUX_AMD64
            else -> Platform.ANDROID_ARM64
        }
    }

    /**
     * 将任意 displayName 转为合法 plugin name(^[a-z][a-z0-9-]{2,32}$)
     */
    private fun sanitizePluginName(name: String): String {
        // 1) lowercase
        // 2) 把非 [a-z0-9-] 字符替换为 '-'
        // 3) 截断到 32 chars
        val sanitized = name.lowercase()
            .map { if (it in 'a'..'z' || it in '0'..'9' || it == '-') it else '-' }
            .joinToString("")
            .trim('-')
            .take(32)
            .ifEmpty { "user-imported" }
        // 4) 首字符必须是 a-z
        return if (sanitized[0] in 'a'..'z') sanitized else "user-imported-$sanitized"
    }

    private fun loadIndex(): UserModelIndex {
        if (!indexFile.exists()) return UserModelIndex()
        return try {
            json.decodeFromString<UserModelIndex>(indexFile.readText())
        } catch (e: Exception) {
            Log.w(TAG, "failed to load index.json: ${e.message}")
            UserModelIndex()
        }
    }

    private fun saveIndex() {
        try {
            indexFile.writeText(json.encodeToString(index))
        } catch (e: Exception) {
            Log.e(TAG, "failed to save index.json", e)
        }
    }

    companion object {
        private const val TAG = "UserModelManager"
    }
}

// 扩展函数
private fun String.fromHex(): ByteArray {
    require(length % 2 == 0) { "hex string length must be even" }
    return ByteArray(length / 2) { i ->
        Integer.parseInt(substring(i * 2, i * 2 + 2), 16).toByte()
    }
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
