// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PluginDelegateSink — Sprint 40 Plugin SPI HostAPI 接线契约
//
// 背景:
//   PluginManager 在 :core:plugin 模块,不知道 :app/PluginTaskDispatcher 存在;
//   但 :app 需要在 plugin activate 成功后,把 plugin 的 capability 路由入口
//   (capName, inputJson) -> outputJson? 注入 PluginTaskDispatcher,
//   这样 host_schedule 的 plugin 任务可以路由到该 plugin。
//
// 解法:
//   PluginManager 持有一个可选的 sink(:core:plugin 定义接口,零依赖),
//   activate/deactivate 成功后回调 sink.onActivated / onDeactivated。
//   :app 提供 PluginTaskDispatcherSink 实现,注入 PluginTaskDispatcher delegate。
//
// 模块边界:
//   - :core:plugin 只依赖自己(MusePlugin / Capability / HostAPI)
//   - :app 实现 sink,依赖 :core:plugin(单向,符合依赖方向)

package com.muse.plugin

/**
 * Plugin 生命周期回调 sink
 *
 * PluginManager 在 activate 成功后回调 onActivated,在 deactivate 时回调 onDeactivated。
 * 实现方负责把"当前 active plugin"翻译成下游需要的形态(此处是 PluginTaskDispatcher 的 delegate)。
 *
 * 线程安全:实现方需保证回调可在任意线程触发(plugin 加载在 IO 线程)。
 */
interface PluginDelegateSink {
    /**
     * Plugin 激活成功后回调
     *
     * @param plugin 已激活 plugin 实例
     * @param dispatcher 把 cap_name + input_json 路由到 plugin 的 lambda
     *                   (capName, inputJson) -> outputJson?;null 表示该 capability 不支持
     */
    fun onActivated(
        plugin: MusePlugin,
        dispatcher: (capName: String, inputJson: String) -> String?
    )

    /**
     * Plugin 卸载 / 切换时回调,实现方应清空相关路由(防老 plugin 残留)
     */
    fun onDeactivated(plugin: MusePlugin)
}
