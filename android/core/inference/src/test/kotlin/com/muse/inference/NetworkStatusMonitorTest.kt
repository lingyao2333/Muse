// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// NetworkStatusMonitorTest — Sprint 59.6 断网检测语义验证
//
// 覆盖 fail-open 约定:探测失败按在线;activeNetwork 缺失 / 无 INTERNET
// capability 按离线。

package com.muse.inference

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkStatusMonitorTest {

    private val cm: ConnectivityManager = mockk()
    private val context: Context = mockk {
        every { getSystemService(Context.CONNECTIVITY_SERVICE) } returns cm
    }

    private val monitor = ConnectivityNetworkStatusMonitor(context)

    @Test
    fun `no active network means offline`() {
        every { cm.activeNetwork } returns null
        assertTrue(monitor.isOffline())
    }

    @Test
    fun `network without internet capability means offline`() {
        val network: Network = mockk()
        val caps: NetworkCapabilities = mockk {
            every { hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } returns false
        }
        every { cm.activeNetwork } returns network
        every { cm.getNetworkCapabilities(network) } returns caps
        assertTrue(monitor.isOffline())
    }

    @Test
    fun `network with internet capability means online`() {
        val network: Network = mockk()
        val caps: NetworkCapabilities = mockk {
            every { hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } returns true
        }
        every { cm.activeNetwork } returns network
        every { cm.getNetworkCapabilities(network) } returns caps
        assertFalse(monitor.isOffline())
    }

    @Test
    fun `missing connectivity service fails open to online`() {
        val bareContext: Context = mockk {
            every { getSystemService(Context.CONNECTIVITY_SERVICE) } returns null
        }
        val failOpen = ConnectivityNetworkStatusMonitor(bareContext)
        assertFalse(failOpen.isOffline())
    }
}
