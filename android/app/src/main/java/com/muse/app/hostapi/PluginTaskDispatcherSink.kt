// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PluginTaskDispatcherSink — Sprint 40 把 plugin 能力注入 host_schedule 路由
//
// 责任:
//   PluginManager.activate() 成功后回调 onActivated(plugin, dispatcher),
//   此 sink 把 dispatcher lambda 注入 PluginTaskDispatcher.delegate;
//   此后 plugin 经 host_schedule 提交的任务(由 ScheduledTaskRegistry 异步派发)
//   路由到该 plugin 的 Capability_Invoke。
//
// deactivate 时回调 onDeactivated(plugin),清空 delegate(防老 plugin 残留)。
//
// 设计要点:
//   - 单 plugin 场景:PluginManager 同时只持一个 active plugin,delegate 始终反映当前 plugin
//   - 多 plugin:当前 sink 不支持(单 delegate 槽);PluginManager 暂未设计多 active
//   - 失败容错:sink 内部任何异常都 swallow,Log.w 即可 — 不能因为接线问题破坏 manager

package com.muse.app.hostapi

import android.util.Log
import com.muse.plugin.MusePlugin
import com.muse.plugin.PluginDelegateSink
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PluginTaskDispatcherSink @Inject constructor(
    private val taskDispatcher: PluginTaskDispatcher,
) : PluginDelegateSink {

    override fun onActivated(
        plugin: MusePlugin,
        dispatcher: (capName: String, inputJson: String) -> String?
    ) {
        // 设置前 log 老 plugin 名(便于追溯)
        val previous = taskDispatcher.delegate?.let { "<existing delegate>" }
        taskDispatcher.delegate = dispatcher
        Log.i(
            TAG,
            "plugin ${plugin.manifest().name} v${plugin.manifest().version} activated " +
                "(replaced=${previous != null}); host_schedule tasks now route here"
        )
    }

    override fun onDeactivated(plugin: MusePlugin) {
        val was = taskDispatcher.delegate
        if (was != null) {
            taskDispatcher.delegate = null
            Log.i(
                TAG,
                "plugin ${plugin.manifest().name} v${plugin.manifest().version} deactivated; " +
                    "host_schedule tasks no longer routed (clear-by-replace)"
            )
        }
    }

    companion object {
        private const val TAG = "PluginTaskDispatcherSink"
    }
}
