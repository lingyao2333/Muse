// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// NetworkStatusMonitor — InferenceRequest.isOffline 的真实数据源(Sprint 59.6)
//
// 此前 ChatViewModel 硬编码 isOffline=false(TODO Phase D+),断网强制 OFFLINE
// 的路由规则形同虚设。本类接 ConnectivityManager 给出真实探测。

package com.muse.inference

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 网络状态探针 — 仅回答"设备当前是否没有可用互联网路径"。
 *
 * 语义约定(fail-open):
 * 探测本身失败(拿不到 ConnectivityManager 服务等)一律按"在线"处理。
 * 误判在线的代价只是 remote 档多试一次后自然回落 local;
 * 误判离线会把云端档静默关掉,代价更高,故向在线侧倾斜。
 */
interface NetworkStatusMonitor {
    fun isOffline(): Boolean
}

@Singleton
class ConnectivityNetworkStatusMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
) : NetworkStatusMonitor {

    override fun isOffline(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return true
        val caps = cm.getNetworkCapabilities(network) ?: return true
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
