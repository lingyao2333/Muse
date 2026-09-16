// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// CloudSyncController 测试(Sprint 27.12)
//
// 验证:
//   - 默认隐私安全(全关 + receive_push 默认开)
//   - 颗粒化 toggle 独立
//   - revoke 立即清空
//   - error handling

package com.muse.plugin.cloud

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CloudSyncControllerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var auditLog: CloudAuditLog
    private lateinit var controller: CloudSyncController

    @Before
    fun setup() {
        auditLog = CloudAuditLog(tempFolder.newFile("audit.jsonl"))
        controller = CloudSyncController(CloudConfig.DEFAULT, auditLog)
    }

    // ===== 默认状态 =====

    @Test
    fun `default state has cloud disabled`() = runBlocking {
        val state = controller.state.value
        assertFalse("cloud should be disabled by default", state.cloudEnabled)
        assertEquals("", state.endpoint)
        assertTrue("RECEIVE_PUSH should default enabled", state.consents[DataType.RECEIVE_PUSH] == true)
        // 所有 upload 类型默认关
        for (dt in DataType.ALL_UPLOAD_TYPES) {
            assertFalse("$dt should default disabled", state.consents[dt] == true)
        }
    }

    @Test
    fun `default state has no revocation`() = runBlocking {
        val state = controller.state.value
        assertFalse("not revoked by default", state.revoked)
        assertNull("no error by default", state.errorMessage)
    }

    // ===== Enable Cloud =====

    @Test
    fun `enableCloud updates state with endpoint`() = runBlocking {
        val result = controller.enableCloud("https://cloud.muse.app")
        assertTrue(result is CloudSyncResult.Success)

        val state = controller.state.value
        assertTrue("cloud should be enabled", state.cloudEnabled)
        assertEquals("https://cloud.muse.app", state.endpoint)
    }

    @Test
    fun `enableCloud is audit logged`() = runBlocking {
        controller.enableCloud("https://test.com")
        val entries = auditLog.entries()
        assertTrue("enable should be audited", entries.any { it.action == "enable_cloud" })
    }

    // ===== 颗粒化 toggle =====

    @Test
    fun `toggleConsent for upload type updates state independently`() = runBlocking {
        controller.enableCloud("https://test.com")

        // 启用 kappa_upload
        var result = controller.toggleConsent(DataType.KAPPA_UPLOAD, true)
        assertTrue(result is CloudSyncResult.Success)
        assertTrue(controller.state.value.consents[DataType.KAPPA_UPLOAD] == true)
        // 其他 upload 类型不应受影响
        assertFalse(controller.state.value.consents[DataType.LORA_UPLOAD] == true)
        assertFalse(controller.state.value.consents[DataType.MEMORY_BACKUP] == true)

        // 启用 lora_upload
        result = controller.toggleConsent(DataType.LORA_UPLOAD, true)
        assertTrue(controller.state.value.consents[DataType.LORA_UPLOAD] == true)
        // kappa 仍然 enabled
        assertTrue(controller.state.value.consents[DataType.KAPPA_UPLOAD] == true)
    }

    @Test
    fun `toggleConsent is denied when cloud disabled`() = runBlocking {
        // cloud 没启用,toggle 应该被拒
        val result = controller.toggleConsent(DataType.KAPPA_UPLOAD, true)
        assertTrue("toggle should be denied when cloud disabled", result is CloudSyncResult.Denied)
        assertFalse(controller.state.value.consents[DataType.KAPPA_UPLOAD] == true)
    }

    @Test
    fun `toggleConsent false disables consent`() = runBlocking {
        controller.enableCloud("https://test.com")
        controller.toggleConsent(DataType.KAPPA_UPLOAD, true)
        assertTrue(controller.state.value.consents[DataType.KAPPA_UPLOAD] == true)

        // 关闭
        controller.toggleConsent(DataType.KAPPA_UPLOAD, false)
        assertFalse(controller.state.value.consents[DataType.KAPPA_UPLOAD] == true)
    }

    // ===== Disable / Revoke =====

    @Test
    fun `disableCloud clears all consents and sets revoked`() = runBlocking {
        controller.enableCloud("https://test.com")
        controller.toggleConsent(DataType.KAPPA_UPLOAD, true)
        controller.toggleConsent(DataType.LORA_UPLOAD, true)
        assertTrue(controller.state.value.cloudEnabled)

        controller.disableCloud()
        val state = controller.state.value
        assertFalse("cloud should be off", state.cloudEnabled)
        assertTrue("should be revoked", state.revoked)
        // 所有 consent 清空
        for (dt in DataType.ALL_TYPES) {
            assertFalse("$dt should be off after disable", state.consents[dt] == true)
        }
    }

    @Test
    fun `disableCloud is audit logged as disable_cloud`() = runBlocking {
        controller.enableCloud("https://test.com")
        controller.disableCloud()
        val entries = auditLog.entries()
        assertTrue("disable should be audited", entries.any { it.action == "disable_cloud" })
    }

    @Test
    fun `revoke is immediate and irrevocable (config perspective)`() = runBlocking {
        controller.enableCloud("https://test.com")
        controller.toggleConsent(DataType.KAPPA_UPLOAD, true)

        controller.revoke()
        val state = controller.state.value
        assertTrue("revoked flag should be set", state.revoked)
        assertFalse("all consents should be off after revoke",
            state.consents[DataType.KAPPA_UPLOAD] == true)
    }

    // ===== StateFlow 反应性 =====

    @Test
    fun `state flow emits updates`() = runBlocking {
        val initial = controller.state.value
        controller.enableCloud("https://test.com")
        val updated = controller.state.value

        assertFalse("initial should have cloud off", initial.cloudEnabled)
        assertTrue("updated should have cloud on", updated.cloudEnabled)
    }

    @Test
    fun `audit log size tracking via state`() = runBlocking {
        controller.enableCloud("https://test.com")
        controller.toggleConsent(DataType.KAPPA_UPLOAD, true)
        controller.toggleConsent(DataType.LORA_UPLOAD, true)

        val auditEntries = auditLog.entries()
        // 至少 3 个:enable_cloud + 2x enable_consent
        assertTrue("expected at least 3 audit entries", auditEntries.size >= 3)
    }

    // ===== UI 集成准备(给 :feature:settings 用)=====

    @Test
    fun `controller exposes all DataType states for UI rendering`() = runBlocking {
        controller.enableCloud("https://test.com")
        controller.toggleConsent(DataType.KAPPA_UPLOAD, true)

        val state = controller.state.value
        // UI 需要知道 6 个 DataType 的状态
        for (dt in DataType.ALL_TYPES) {
            val enabled = state.consents[dt]
            assertNotNull("$dt should be in state map", enabled)
        }
    }

    @Test
    fun `active upload consents list is computed from state`() = runBlocking {
        controller.enableCloud("https://test.com")
        controller.toggleConsent(DataType.KAPPA_UPLOAD, true)
        controller.toggleConsent(DataType.LORA_UPLOAD, true)

        val activeList = controller.state.value.activeUploadConsents
        assertEquals(2, activeList.size)
        assertTrue(activeList.contains(DataType.KAPPA_UPLOAD))
        assertTrue(activeList.contains(DataType.LORA_UPLOAD))
    }

    @Test
    fun `clearError removes error message`() = runBlocking {
        controller.clearError()
        assertNull(controller.state.value.errorMessage)
    }

    @Test
    fun `restoreConfig replaces config and emits state`() = runBlocking {
        val savedConfig = CloudConfig.DEFAULT
            .enableCloud("https://saved.com")
            .enableConsent(DataType.KAPPA_UPLOAD)

        controller.restoreConfig(savedConfig)
        val state = controller.state.value
        assertTrue("should restore enabled", state.cloudEnabled)
        assertEquals("https://saved.com", state.endpoint)
        assertTrue(state.consents[DataType.KAPPA_UPLOAD] == true)
    }
}
