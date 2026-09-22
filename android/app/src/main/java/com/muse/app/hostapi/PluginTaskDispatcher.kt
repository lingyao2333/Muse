// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PluginTaskDispatcher — Sprint 39 host_schedule 任务派发器(生产默认实现)
//
// 责任:把 plugin 提交的 task descriptor JSON 路由到已加载 plugin 的 capability:
//   descriptor 格式(HostAPI.scheduleDelayed 契约):
//     { "cap_name": "infer", "input_json": "{...}", "delay_ms": 1000 }
//
//   1. 解析 cap_name + input_json
//   2. 经 delegate 路由到当前激活 plugin 的 Capability_Invoke round-trip
//   3. delegate 未挂载(无 plugin 加载)时返回失败 JSON — 不抛异常,状态机走 failed
//
// delegate 挂载时机:PluginManager 激活外部 plugin 后调用 setDelegate()
// (Sprint 39 先提供挂载点;PluginManager → dispatcher 自动接线留 Sprint 40)

package com.muse.app.hostapi

import android.util.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PluginTaskDispatcher @Inject constructor() {

    /**
     * 当前激活 plugin 的 capability invoke 入口
     * (capName, inputJson) → outputJson?;null = 调用失败
     *
     * 由 PluginManager 在 plugin activate 成功后挂载;@Volatile 保证跨线程可见
     */
    @Volatile
    var delegate: ((capName: String, inputJson: String) -> String?)? = null

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * 同步执行 descriptor(在 ScheduledTaskRegistry executor 线程上调用)
     *
     * @return plugin 输出 JSON 字符串;失败返回 {"error":"..."} JSON(不抛异常)
     */
    fun dispatch(descriptorJson: String): String {
        val obj = try {
            json.parseToJsonElement(descriptorJson).jsonObject
        } catch (e: Throwable) {
            Log.w(TAG, "dispatch: invalid descriptor JSON: ${e.message}")
            return errorJson("invalid descriptor JSON: ${e.message?.take(60)}")
        }

        val capName = obj["cap_name"]?.jsonPrimitive?.content
            ?: return errorJson("descriptor missing cap_name")
        val inputJson = obj["input_json"]?.jsonPrimitive?.content ?: "{}"

        val d = delegate
        if (d == null) {
            Log.w(TAG, "dispatch: no active plugin dispatcher (cap=$capName)")
            return errorJson("no active plugin dispatcher")
        }

        return try {
            d.invoke(capName, inputJson) ?: errorJson("plugin returned null")
        } catch (e: Throwable) {
            Log.w(TAG, "dispatch: capability $capName failed: ${e.message}", e)
            errorJson("${e.javaClass.simpleName}: ${e.message?.take(60)}")
        }
    }

    private fun errorJson(msg: String): String {
        val escaped = msg
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        return "{\"error\":\"$escaped\"}"
    }

    companion object {
        private const val TAG = "PluginTaskDispatcher"
    }
}
