// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// CloudSyncViewModelTest — Robolectric + 真实 CloudSyncController
//
// 覆盖:
//   1. 初始 uiState 是默认(cloudEnabled=false, 6 个 DataType 默认值)
//   2. enableCloud 失败(空 endpoint) → Error 事件
//   3. enableCloud 成功 → controller.state 更新 + Message 事件
//   4. disableCloud → state.cloudEnabled=false
//   5. toggleConsent 需要 cloudEnabled=true,否则 Denied
//   6. revoke → 全部清空
//
// 不使用 Hilt(测试内手动构造 ViewModel + 真实 CloudSyncController),保证快速跑通

package com.muse.feature.settings.cloud

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import com.muse.plugin.cloud.CloudAuditLog
import com.muse.plugin.cloud.CloudConfig
import com.muse.plugin.cloud.CloudSyncController
import com.muse.plugin.cloud.DataType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CloudSyncViewModelTest {

    @get:Rule
    val rule = InstantTaskExecutorRule()

    private val dispatcher = StandardTestDispatcher()

    private lateinit var controller: CloudSyncController
    private lateinit var viewModel: CloudSyncViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        controller = CloudSyncController(
            config = CloudConfig.DEFAULT,
            auditLog = CloudAuditLog.inMemory(),
        )
        viewModel = CloudSyncViewModel(controller)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun testInitialStateCloudDisabled() {
        val state = viewModel.uiState.value
        assertFalse(state.cloudEnabled)
        assertEquals(0, state.auditLogSize)
    }

    @Test
    fun testEnableCloudEmptyEndpoint() = runTest(dispatcher) {
        viewModel.enableCloud()
        advanceUntilIdle()
        val event = viewModel.events.first()
        assertTrue(event is CloudSyncEvent.Error)
    }

    @Test
    fun testEnableCloudSuccess() = runTest(dispatcher) {
        viewModel.updateEndpointDraft("https://sync.muse.app/v1")
        viewModel.enableCloud()
        advanceUntilIdle()
        val newState = controller.state.value
        assertTrue(newState.cloudEnabled)
        assertEquals("https://sync.muse.app/v1", newState.endpoint)
        val event = viewModel.events.first()
        assertTrue(event is CloudSyncEvent.Message)
    }

    @Test
    fun testDisableCloudAfterEnable() = runTest(dispatcher) {
        viewModel.updateEndpointDraft("https://x")
        viewModel.enableCloud()
        advanceUntilIdle()
        viewModel.disableCloud()
        advanceUntilIdle()
        assertFalse(controller.state.value.cloudEnabled)
    }

    @Test
    fun testToggleConsentRequiresCloudEnabled() = runTest(dispatcher) {
        // 云端未启用,直接 toggle 应该 Denied
        viewModel.toggleConsent(DataType.KAPPA_UPLOAD, true)
        advanceUntilIdle()
        val event = viewModel.events.first()
        assertTrue(event is CloudSyncEvent.Error)
        // CloudSyncController 在云端关闭时 toggle 返回 Denied;ViewModel 转成 Error
    }

    @Test
    fun testToggleConsentAfterEnable() = runTest(dispatcher) {
        viewModel.updateEndpointDraft("https://x")
        viewModel.enableCloud()
        advanceUntilIdle()
        viewModel.toggleConsent(DataType.KAPPA_UPLOAD, true)
        advanceUntilIdle()
        val state = controller.state.value
        assertTrue(state.consents[DataType.KAPPA_UPLOAD] == true)
    }

    @Test
    fun testRevokeAfterEnable() = runTest(dispatcher) {
        viewModel.updateEndpointDraft("https://x")
        viewModel.enableCloud()
        advanceUntilIdle()
        viewModel.toggleConsent(DataType.LORA_UPLOAD, true)
        advanceUntilIdle()
        viewModel.revoke()
        advanceUntilIdle()
        val state = controller.state.value
        assertFalse(state.cloudEnabled)
        // revoke 后所有 consent 被清空
        assertEquals(false, state.consents[DataType.LORA_UPLOAD])
    }

    @Test
    fun testAllTypesInitialized() {
        val state = viewModel.uiState.value
        assertEquals(DataType.ALL_TYPES.size, state.consents.size)
        // RECEIVE_PUSH 默认 true
        assertEquals(true, state.consents[DataType.RECEIVE_PUSH])
        // 其他 upload 类型默认 false
        DataType.ALL_UPLOAD_TYPES.forEach {
            assertEquals(false, state.consents[it])
        }
    }

    @Test
    fun testEndpointDraftPersistence() = runTest(dispatcher) {
        viewModel.updateEndpointDraft("https://a")
        viewModel.updateEndpointDraft("https://b")
        advanceUntilIdle()
        assertEquals("https://b", viewModel.endpointDraft.value)
        // controller.state.value.endpoint 还是空(还没 enable)
        assertEquals("", controller.state.value.endpoint)
    }
}