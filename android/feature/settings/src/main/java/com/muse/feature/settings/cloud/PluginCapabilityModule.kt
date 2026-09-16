// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PluginCapabilityModule — 为 :core:plugin 控制器提供 Hilt 单例注入
//
// Sprint 27.15 起点:
//   - CloudSyncController:CloudConfig + CloudAuditLog 注入(隐私优先,默认全关)
//   - SelfReflectionService:DecisionLog + ReflectionEngine + AdjustmentPolicy 注入
//
// 选择 Singleton 范围原因:
//   - UI 多处消费 StateFlow,共享同一个 controller 实例避免状态分裂
//   - SelfReflectionService 是 actor-like,有内部状态(lastAdjustmentAt / history)
//   - 全应用只允许一份 config,所有页面看到一致的隐私边界
//
// 反向提供方(若 :core:plugin 升级 Hilt):可移除本文件,由 :core:plugin 自行 @Inject。

package com.muse.feature.settings.cloud

import com.muse.plugin.cloud.CloudAuditLog
import com.muse.plugin.cloud.CloudConfig
import com.muse.plugin.cloud.CloudSyncController
import com.muse.plugin.rsi.AdjustmentPolicy
import com.muse.plugin.rsi.DecisionLog
import com.muse.plugin.rsi.RSIConfig
import com.muse.plugin.rsi.ReflectionEngine
import com.muse.plugin.rsi.SelfReflectionService
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object PluginCapabilityModule {

    /** 默认 CloudConfig:云端关闭,所有 consent 默认 false(RECEIVE_PUSH 默认 true) */
    @Provides
    @Singleton
    fun provideCloudConfig(): CloudConfig = CloudConfig.DEFAULT

    @Provides
    @Singleton
    fun provideCloudAuditLog(): CloudAuditLog = CloudAuditLog.inMemory()

    @Provides
    @Singleton
    fun provideCloudSyncController(
        config: CloudConfig,
        auditLog: CloudAuditLog,
    ): CloudSyncController = CloudSyncController(config, auditLog)

    /** Self-reflection 默认 config:kappa=0.65, variance=0.15, cloudEnabled=false */
    @Provides
    @Singleton
    fun provideRSIConfig(): RSIConfig = RSIConfig()

    @Provides
    @Singleton
    fun provideDecisionLog(): DecisionLog = DecisionLog()

    @Provides
    @Singleton
    fun provideReflectionEngine(log: DecisionLog): ReflectionEngine =
        ReflectionEngine(log)

    @Provides
    @Singleton
    fun provideAdjustmentPolicy(log: DecisionLog): AdjustmentPolicy =
        AdjustmentPolicy(log)

    @Provides
    @Singleton
    fun provideSelfReflectionService(
        log: DecisionLog,
        engine: ReflectionEngine,
        policy: AdjustmentPolicy,
    ): SelfReflectionService = SelfReflectionService(log, engine, policy)
}