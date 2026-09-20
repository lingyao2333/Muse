// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PluginManager — Plugin 生命周期 + Capability 路由(Sprint 27.7 前置)
//
// 责任:
//   - 持有当前 active Plugin 实例
//   - 提供 Capability 路由(<T : Capability>(cls))
//   - 触发完整加载流程(verify → swap → sandbox → activate)
//   - 处理 rollback

package com.muse.plugin

import android.util.Log

/**
 * PluginManager — Plugin 实例管理 + Capability 路由
 *
 * 用法:
 * ```
 * val manager = PluginManager(loader)
 * manager.activate(manifest, artifactPath, hostApi)
 *
 * val inf = manager.capability<InferenceCapability>()
 * val resp = inf?.infer(req)
 * ```
 */
class PluginManager(private val loader: com.muse.plugin.loader.PluginLoader) {

    private var current: MusePlugin? = null
    private val capabilities = mutableMapOf<String, Capability>()

/**
     * 激活指定 manifest
     *
     * @param manifest Plugin 元数据(含 capability 声明 + artifact 路径)
     * @param artifactPath artifact 文件路径(原始 download 或 user_imports 路径)
     * @param hostApi HostAPI 反向调用(可选,部分 capability 需要)
     * @param source Plugin 来源(BUILTIN = SDK 自身 entry;EXTERNAL = 运行时 dlopen)
     *               Sprint 28.2 新增参数,默认 BUILTIN 保持向后兼容
     */
    suspend fun activate(
        manifest: PluginManifest,
        artifactPath: String,
        hostApi: HostAPI? = null,
        source: PluginSource = PluginSource.BUILTIN
    ) {
        val result = when (loader) {
            is com.muse.plugin.loader.AndroidPluginLoader -> {
                // Sprint 28.2:AndroidPluginLoader 配置 defaultSource 在初始化阶段,
                // 不在 loadFullFlow 时改。这里 source 参数只 log,不动 loader 配置。
                if (source == PluginSource.EXTERNAL) {
                    Log.i(TAG, "PluginManager.activate with EXTERNAL source — " +
                        "AndroidPluginLoader.defaultSource must be EXTERNAL at construction time. " +
                        "Got defaultSource=${loader.getDefaultSource()} — caller responsibility to align.")
                }
                loader.loadFullFlow(manifest, artifactPath, hostApi)
            }
            else -> {
                // 通用 5 阶段
                loader.verify(manifest, artifactPath, com.muse.plugin.verify.VerifyOptions(
                    pinnedPublicKeyHex = ""
                ))
                val finalPath = loader.swap(manifest, artifactPath)
                if (!loader.sandboxTest(manifest, finalPath)) {
                    throw com.muse.plugin.loader.LoaderException("sandbox test failed")
                }
                val plugin = loader.activate(manifest, finalPath)
                com.muse.plugin.loader.LoadResult(
                    plugin = plugin,
                    manifest = manifest,
                    finalPath = finalPath,
                    stage = com.muse.plugin.loader.LoadStage.Activated
                )
            }
        }

        // 替换当前 plugin
        current?.shutdown()
        current = result.plugin
        capabilities.clear()

        // 注册 capability 路由
        @Suppress("UNCHECKED_CAST")
        manifest.capabilities.forEach { name ->
            // 通过 manifest 字符串名查找 capability
            val cap = findCapabilityByName(name)
            if (cap != null) {
                capabilities[name] = cap
            }
        }
        Log.i(TAG, "PluginManager activated ${manifest.name} v${manifest.version} via $source, " +
                "${capabilities.size} capabilities registered")
    }

    /**
     * 获取 Capability 实例(按 Class)
     */
    @Suppress("UNCHECKED_CAST")
    fun <T : Capability> capability(cls: Class<T>): T? {
        // 按 class simpleName 匹配 manifest.capabilities 中的 key
        val targetName = cls.simpleName
        // 兼容映射:
        //   InferenceCapability → "infer"
        //   MemoryCapability → "memory_store" / "memory_retrieve" / "memory_evolve"
        //   DecideCapability → "decide"
        //   KappaCapability → "kappa_compute"
        //   RSIv1Capability → "rsil1_iterate"
        //   InferenceStreamCapability → "infer_stream"
        //   LoRATrainingCapability → "lora_train"  (Sprint 27.11)
        //   LoRAApplyCapability → "lora_apply"     (Sprint 27.11)
        val key = when (cls.simpleName) {
            "InferenceCapability" -> "infer"
            "InferenceStreamCapability" -> "infer_stream"
            "MemoryCapability" -> "memory_store"  // 任意 memory_* 都路由到同一实例
            "DecideCapability" -> "decide"
            "KappaCapability" -> "kappa_compute"
            "RSIv1Capability" -> "rsil1_iterate"
            "LoRATrainingCapability" -> "lora_train"
            "LoRAApplyCapability" -> "lora_apply"
            else -> cls.simpleName
        }
        return capabilities[key] as? T
    }

    /**
     * 便捷方法:reified 类型获取
     */
    inline fun <reified T : Capability> capability(): T? = capability(T::class.java)

    /**
     * 获取当前 plugin
     */
    fun current(): MusePlugin? = current

    /**
     * 卸载当前 plugin
     */
    fun deactivate() {
        current?.let { loader.deactivate(it) }
        current = null
        capabilities.clear()
    }

    /**
     * 按 manifest capability 名查找 instance
     */
    private fun findCapabilityByName(name: String): Capability? {
        val plugin = current ?: return null
        // 映射到 Class
        val cls: Class<out Capability>? = when (name) {
            "infer" -> InferenceCapability::class.java
            "infer_stream" -> InferenceStreamCapability::class.java
            "memory_store", "memory_retrieve", "memory_evolve" -> MemoryCapability::class.java
            "decide" -> DecideCapability::class.java
            "kappa_compute" -> KappaCapability::class.java
            "rsil1_iterate" -> RSIv1Capability::class.java
            "lora_train" -> LoRATrainingCapability::class.java
            "lora_apply" -> LoRAApplyCapability::class.java
            else -> null
        }
        return cls?.let { plugin.capability(it) }
    }

    companion object {
        private const val TAG = "PluginManager"
    }
}
