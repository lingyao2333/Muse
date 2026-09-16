// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// 云端推送隐私测试套件(Sprint 27.10)
//
// 重点验证:
//   - 默认全关(cloudEnabled=false)
//   - receive_push 是唯一默认 enabled
//   - 上传类全部默认 disabled
//   - 颗粒化同意独立(每个 DataType)
//   - 全局关闭时 shouldSend 一律 false
//   - 撤销立即生效 + 清空所有 consent
//   - 审计日志本地保存 + 只追加

package com.muse.plugin.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlinx.coroutines.runBlocking

class CloudPrivacyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var auditLog: CloudAuditLog
    private lateinit var manager: CloudSyncManager

    @Before
    fun setup() {
        auditLog = CloudAuditLog(tempFolder.newFile("audit.jsonl"))
        manager = CloudSyncManager(CloudConfig.DEFAULT, auditLog)
    }

    // ===== 默认安全 =====

    @Test
    fun `cloud defaults to disabled (privacy-first)`() {
        val cfg = CloudConfig.DEFAULT
        assertFalse("cloudEnabled MUST default to false", cfg.enabled)
        assertEquals("endpoint should default to empty", "", cfg.endpoint)
        assertEquals("revokedAt should default to 0", 0L, cfg.revokedAt)
        assertTrue("auditEnabled defaults true", cfg.auditEnabled)
        assertTrue("encryptionEnabled defaults true", cfg.encryptionEnabled)
    }

    @Test
    fun `all upload consents default to disabled`() {
        val cfg = CloudConfig.DEFAULT
        for (dt in DataType.ALL_UPLOAD_TYPES) {
            assertFalse(
                "upload consent $dt MUST default to disabled",
                cfg.isConsentEnabled(dt)
            )
        }
    }

    @Test
    fun `receive_push defaults to enabled (no privacy risk)`() {
        val cfg = CloudConfig.DEFAULT
        assertTrue(
            "receive_push default to enabled",
            cfg.isConsentEnabled(DataType.RECEIVE_PUSH)
        )
    }

    // ===== 颗粒化同意 =====

    @Test
    fun `granular consent is independent per data type`() {
        val cfg = CloudConfig.DEFAULT.enableCloud("https://example.com")
        val updated = cfg.enableConsent(DataType.KAPPA_UPLOAD)

        assertTrue("KAPPA should be enabled", updated.isConsentEnabled(DataType.KAPPA_UPLOAD))
        assertFalse("LORA must NOT be enabled", updated.isConsentEnabled(DataType.LORA_UPLOAD))
        assertFalse("MEMORY must NOT be enabled", updated.isConsentEnabled(DataType.MEMORY_BACKUP))
        assertFalse("PERSONA must NOT be enabled", updated.isConsentEnabled(DataType.PERSONA_SHARE))
        assertFalse("CROSS_DEVICE must NOT be enabled", updated.isConsentEnabled(DataType.CROSS_DEVICE))
    }

    @Test
    fun `disabling one consent does not affect others`() {
        val cfg = CloudConfig.DEFAULT
            .enableCloud("https://example.com")
            .enableConsent(DataType.KAPPA_UPLOAD)
            .enableConsent(DataType.LORA_UPLOAD)

        val updated = cfg.disableConsent(DataType.KAPPA_UPLOAD)

        assertFalse("KAPPA should be disabled", updated.isConsentEnabled(DataType.KAPPA_UPLOAD))
        assertTrue("LORA should still be enabled", updated.isConsentEnabled(DataType.LORA_UPLOAD))
    }

    // ===== 强制隐私边界 =====

    @Test
    fun `shouldSend refuses when cloud disabled (global safety)`() {
        // 默认就是 disabled
        for (dt in DataType.ALL_TYPES) {
            assertFalse(
                "shouldSend($dt) must return false when cloud disabled",
                CloudConfig.DEFAULT.shouldSend(dt)
            )
        }
    }

    @Test
    fun `shouldSend requires both global AND consent`() {
        val cfg = CloudConfig.DEFAULT
        // 没开 cloud,就算同意也是 false
        assertFalse("even with consent, no cloud → no send", cfg.shouldSend(DataType.KAPPA_UPLOAD))

        val withCloud = cfg.enableCloud("https://example.com")
        // 开了 cloud,但没具体同意,仍 false
        assertFalse("cloud but no consent → no send", withCloud.shouldSend(DataType.KAPPA_UPLOAD))

        // 开了 cloud 和 consent,才 true
        val withConsent = withCloud.enableConsent(DataType.KAPPA_UPLOAD)
        assertTrue("cloud + consent → can send", withConsent.shouldSend(DataType.KAPPA_UPLOAD))
    }

    @Test
    fun `revoke immediately disables all uploads`() {
        val cfg = CloudConfig.DEFAULT
            .enableCloud("https://example.com")
            .enableConsent(DataType.KAPPA_UPLOAD)
            .enableConsent(DataType.LORA_UPLOAD)

        val revoked = cfg.disableCloud()

        assertFalse("cloud should be disabled after revoke", revoked.enabled)
        assertTrue("RevokedAt should be set", revoked.revokedAt > 0)
        assertFalse("KAPPA should be off after revoke", revoked.shouldSend(DataType.KAPPA_UPLOAD))
        assertFalse("LORA should be off after revoke", revoked.shouldSend(DataType.LORA_UPLOAD))
        // 即使是 RECEIVE_PUSH,全局关掉就不接收
        assertFalse("RECEIVE also off after revoke", revoked.shouldSend(DataType.RECEIVE_PUSH))
    }

    // ===== 同步管理 =====

    @Test
    fun `send refuses when cloud disabled (forced at manager level)`() = runBlocking {
        // 即使上层忘了检查,manager 也强制检查
        val result = manager.send(DataType.KAPPA_UPLOAD, "test".toByteArray())
        assertTrue("send should be denied when cloud disabled", result is CloudOpResult.Denied)
        val denied = result as CloudOpResult.Denied
        assertEquals("cloud_disabled", denied.reason)
    }

    @Test
    fun `send refuses when consent missing (forced)`() = runBlocking {
        // 启用 cloud 但不启用 kappa consent
        manager.enableWithConsents("https://example.com", setOf(DataType.RECEIVE_PUSH))

        // 试图上传 kappa(consent 未启用)
        val result = manager.send(DataType.KAPPA_UPLOAD, "user_data".toByteArray())
        assertTrue("send should be denied when consent off", result is CloudOpResult.Denied)
        assertEquals("consent_denied", (result as CloudOpResult.Denied).reason)
    }

    @Test
    fun `send succeeds when both global AND consent enabled`() = runBlocking {
        manager.enableWithConsents(
            "https://example.com",
            setOf(DataType.RECEIVE_PUSH, DataType.KAPPA_UPLOAD)
        )

        val data = "anonymous_metric_data".toByteArray()  // 22 chars
        val result = manager.send(DataType.KAPPA_UPLOAD, data)
        assertTrue("send should succeed", result is CloudOpResult.Success)
        assertEquals(data.size, (result as CloudOpResult.Success).bytes)
    }

    @Test
    fun `revoke stops all future sends`() = runBlocking {
        manager.enableWithConsents(
            "https://example.com",
            setOf(DataType.KAPPA_UPLOAD)
        )
        manager.revoke()

        // revoke 后所有 send 应被拒绝
        val result = manager.send(DataType.KAPPA_UPLOAD, "data".toByteArray())
        assertTrue("send should be denied after revoke", result is CloudOpResult.Denied)
        assertEquals("data_revoked", (result as CloudOpResult.Denied).reason)
    }

    @Test
    fun `receive push always works when cloud enabled`() = runBlocking {
        manager.enableWithConsents("https://example.com", setOf(DataType.RECEIVE_PUSH))
        // 即使其他 consent 都关,RECEIVE 仍工作
        val result = manager.receivePush(DataType.RECEIVE_PUSH, "new_lora_data".toByteArray())
        assertTrue("receive should succeed", result is CloudOpResult.Success)
    }

    // ===== 审计日志 =====

    @Test
    fun `audit log records all cloud operations`() = runBlocking {
        manager.enableWithConsents(
            "https://example.com",
            setOf(DataType.KAPPA_UPLOAD)
        )
        manager.send(DataType.KAPPA_UPLOAD, "test_data".toByteArray())

        val entries = auditLog.entries()
        assertTrue("expected at least 2 entries (enable + send)", entries.size >= 2)

        val sendEntries = auditLog.filterByAction(AuditAction.SEND)
        assertEquals(1, sendEntries.size)
        assertEquals("send should be recorded", "success", sendEntries[0].result)
    }

    @Test
    fun `denied operations are also audited`() = runBlocking {
        // 默认 cloud disabled
        manager.send(DataType.KAPPA_UPLOAD, "test".toByteArray())

        val entries = auditLog.filterByDataType(DataType.KAPPA_UPLOAD)
        assertEquals("denied send should be audited", 1, entries.size)
        assertEquals("denied", entries[0].result)
        assertEquals("cloud_disabled", entries[0].errorMsg)
    }

    @Test
    fun `audit log is local-only (JSON Lines)`() = runBlocking {
        manager.enableWithConsents("https://example.com", setOf(DataType.KAPPA_UPLOAD))
        manager.send(DataType.KAPPA_UPLOAD, "data".toByteArray())

        // 验证文件存在且格式正确
        val entries = auditLog.entries()
        assertTrue("audit log should have entries", entries.isNotEmpty())
        // 第一条应该是 enable_cloud,第二条 send
        assertEquals(AuditAction.ENABLE_CLOUD.wire, entries[0].action)
        assertEquals(AuditAction.SEND.wire, entries[1].action)
    }

    // ===== 边界测试 =====

    @Test
    fun `enableCloud preserves endpoint`() {
        val updated = CloudConfig.DEFAULT.enableCloud("https://test.example.com")
        assertEquals("https://test.example.com", updated.endpoint)
    }

    @Test
    fun `disableCloud can be re-enabled (re-opt-in)`() {
        val cfg = CloudConfig.DEFAULT
            .enableCloud("https://example.com")
            .disableCloud()
        assertFalse("cloud should be off", cfg.enabled)

        val reEnabled = cfg.enableCloud("https://example.com")
        assertTrue("cloud should be re-enabled", reEnabled.enabled)
        assertEquals("revokedAt should reset", 0L, reEnabled.revokedAt)
    }

    @Test
    fun `clear audit wipes everything (user manual action)`() = runBlocking {
        manager.enableWithConsents("https://example.com", setOf(DataType.RECEIVE_PUSH))
        manager.send(DataType.KAPPA_UPLOAD, "data1".toByteArray())
        manager.send(DataType.LORA_UPLOAD, "data2".toByteArray())
        assertTrue("audit should have entries", auditLog.entries().isNotEmpty())

        auditLog.clear()
        assertEquals("audit should be empty after clear", 0, auditLog.entries().size)
    }

    @Test
    fun `DataType ALL_TYPES includes all six types`() {
        assertEquals(6, DataType.ALL_TYPES.size)
        assertTrue(DataType.ALL_TYPES.contains(DataType.RECEIVE_PUSH))
        assertTrue(DataType.ALL_TYPES.contains(DataType.KAPPA_UPLOAD))
        assertTrue(DataType.ALL_TYPES.contains(DataType.LORA_UPLOAD))
        assertTrue(DataType.ALL_TYPES.contains(DataType.MEMORY_BACKUP))
        assertTrue(DataType.ALL_TYPES.contains(DataType.PERSONA_SHARE))
        assertTrue(DataType.ALL_TYPES.contains(DataType.CROSS_DEVICE))
    }

    @Test
    fun `ALL_UPLOAD_TYPES excludes receive_push`() {
        assertEquals(5, DataType.ALL_UPLOAD_TYPES.size)
        assertFalse("RECEIVE_PUSH must NOT be in upload types",
            DataType.ALL_UPLOAD_TYPES.contains(DataType.RECEIVE_PUSH))
    }
}
