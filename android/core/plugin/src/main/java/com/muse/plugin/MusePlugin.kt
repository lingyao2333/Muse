// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MusePlugin 顶层接口
// Sprint 27.1:对齐 sdkshared.Plugin(Go 侧契约源头)

package com.muse.plugin

/**
 * MusePlugin 是 Muse 能加载的所有 SDK 实现的统一入口
 *
 * 生命周期:
 *   1. Loader 调用 manifest() 拿元数据
 *   2. Loader 调用 init(host) 注入 HostAPI
 *   3. Loader 调用 capabilities() 拿到能力列表,路由给 Muse 业务层
 *   4. 卸载时调用 shutdown() 释放资源
 *
 * @see com.hongyuan.sdk.sdkshared.Plugin
 */
interface MusePlugin {
    /** 插件元数据(必填) */
    fun manifest(): PluginManifest

    /**
     * 初始化,host API 由 Muse 注入
     * @return true 初始化成功,false Loader 应该拒绝激活
     */
    fun init(host: HostAPI): Boolean

    /** 关闭 */
    fun shutdown()

    /**
     * 获取指定类型的 Capability
     * @return Capability 实例,如果 Plugin 不支持该能力则返回 null
     */
    fun <T : Capability> capability(cls: Class<T>): T?
}

/**
 * 扩展函数:按类型获取 Capability(Kotlin 习惯用法)
 *
 * 用法:
 * ```
 * val inf = plugin.capability<InferenceCapability>() ?: return
 * val resp = inf.infer(req)
 * ```
 */
inline fun <reified T : Capability> MusePlugin.capability(): T? =
    capability(T::class.java)
