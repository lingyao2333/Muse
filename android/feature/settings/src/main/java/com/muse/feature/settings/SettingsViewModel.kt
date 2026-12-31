// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SettingsViewModel — 设置屏 ViewModel(Phase D + M3.5 实装)
//
// 当前实装:
//   - 基座 SDK version(从 HongyuanSDK.version() 调取)
//   - 当前激活 persona 名
//   - 当前 persona 记忆数
//   - 所有人格列表(只读)
//   - M3.5:生物认证开关(Switch)+ BiometricGate.prompt + DatabaseKeyProvider.setMode()
//
// 未来扩展(M4+): muse-cloud 同步开关 / Keystore passphrase 重置 / 模型权重下载

package com.muse.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.feature.settings.rsi.RSISchedulerService
import com.muse.feature.settings.rsi.RsiState
import com.muse.memory.crypto.BiometricGate
import com.muse.memory.crypto.DatabaseKeyProvider
import com.muse.memory.crypto.PassphraseKeyWrapper
import com.muse.memory.repo.MemoryRepository
import com.muse.memory.repo.PersonaRepository
import com.muse.persona.PersonaEngine
import com.muse.persona.PersonaState
import com.muse.protocol.Persona
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import javax.inject.Inject

internal val Context.settingsDataStore by preferencesDataStore(name = "settings_prefs")

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val personaEngine: PersonaEngine,
    private val personaRepository: PersonaRepository,
    private val memoryRepository: MemoryRepository,
    private val keyProvider: DatabaseKeyProvider,
    private val biometricGate: BiometricGate,
    private val rsiScheduler: RSISchedulerService,
    private val autoScheduler: com.muse.feature.settings.rsi.RSIAutoScheduler,
) : ViewModel() {

    val personaState: StateFlow<PersonaState> = personaEngine.observe()

    val activePersona: StateFlow<Persona?> = personaState
        .map { (it as? PersonaState.Active)?.persona }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val personas: StateFlow<List<Persona>> = personaRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * 当前激活 persona 的记忆数
     * null = 引擎未初始化或无激活 persona
     */
    val memoryCount: StateFlow<Int?> = activePersona
        .map { p ->
            if (p == null) null
            else withContext(Dispatchers.IO) { memoryRepository.count(p.id) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _sdkVersion = MutableStateFlow<String?>(null)
    val sdkVersion: StateFlow<String?> = _sdkVersion.asStateFlow()

    // M3.5: 加密状态
    val cryptoMode: StateFlow<PassphraseKeyWrapper.Mode> = keyProvider.mode
    val biometricCapability: BiometricGate.Capability = biometricGate.canAuthenticate()
    /** M3.5: 暴露给 UI 直接调 prompt()(Composable 内没有 ViewModel scope 来 await) */
    val biometricGateProvider: BiometricGate = biometricGate

    /** UI 一次性事件(bio 提示成功 / 失败 / 设备不支持等) */
    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 4)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    /** Sprint 27 P0-1:触发鸿元 Scheduler RSI cycle (UI 按"立即 RSI"按钮) */
    // Sprint 59.2:状态迁移到 RSIAutoScheduler(手动/自动共用);VM 只读委托
    val rsiState: StateFlow<RsiState> = autoScheduler.state

    /**
     * Sprint 52:RSI 调度是否开启(DataStore 持久化)。
     * UI 从"立即触发"按钮改为"是否开启"开关 —— 开关关闭时手动触发不可用,
     * 未来自动调度也以此为准。
     */
    private val _rsiEnabled = MutableStateFlow(false)
    val rsiEnabled: StateFlow<Boolean> = _rsiEnabled.asStateFlow()

    init {
        viewModelScope.launch {
            _rsiEnabled.value = context.settingsDataStore.data
                .first()[booleanPreferencesKey("rsi_enabled")] ?: false
        }
    }

    fun setRsiEnabled(on: Boolean) {
        _rsiEnabled.value = on
        viewModelScope.launch {
            context.settingsDataStore.edit { it[booleanPreferencesKey("rsi_enabled")] = on }
        }
    }

    fun triggerRsiOnDemand() {
        if (!_rsiEnabled.value) return                  // Sprint 53:调度闸门,关闭时不出手
        viewModelScope.launch { autoScheduler.triggerManual() }
    }

    fun resetRsiState() {
        autoScheduler.resetState()
    }

    /** Sprint 27 P0-1 RSI 触发状态机 */

    sealed interface Event {
        object BioEnabled : Event
        object BioDisabled : Event
        object BioNotVerified : Event
        data class BioUnavailable(val capability: BiometricGate.Capability) : Event
        data class SetModeFailed(val message: String) : Event
        data class RsiTriggered(val ok: Boolean, val status: String) : Event
        /** 2026-12-24:清空全部本地记忆结果 */
        data class MemoriesCleared(val count: Int) : Event
        data class ClearFailed(val message: String) : Event
    }

    /**
     * 2026-12-24:清空全部本地记忆(所有人格 + system,含人格画像)
     * 调用方必须先经过 UI 二次确认
     */
    fun clearAllMemories() {
        viewModelScope.launch {
            runCatching { memoryRepository.clearAllMemories() }
                .onSuccess { n -> _events.tryEmit(Event.MemoriesCleared(n)) }
                .onFailure { e -> _events.tryEmit(Event.ClearFailed(e.message ?: "unknown")) }
        }
    }

    init {
        viewModelScope.launch {
            personaEngine.ensureInitialized()
            runCatching {
                _sdkVersion.value = withContext(Dispatchers.IO) {
                    com.hongyuan.sdk.HongyuanSDK("hongyuan-sdk").version()
                }
            }
        }
    }

    /**
     * M3.5: 切换生物认证开关
     *
     * UI 层在调用此方法前需要先拿到 FragmentActivity 并调 BiometricGate.prompt() →
     * 拿到 success 后再调此方法(避免 BIO mode 切换时 cipher.init 抛 UserNotAuthenticated)。
     *
     * @param bioEnabled true = 切换到 BIO(strict); false = 切回 NOBIO
     * @param bioVerified BiometricGate.prompt() 的结果(true = 用户已通过 bio 验证)
     */
    fun setBiometricEnabled(bioEnabled: Boolean, bioVerified: Boolean) {
        viewModelScope.launch {
            val targetMode =
                if (bioEnabled) PassphraseKeyWrapper.Mode.BIO else PassphraseKeyWrapper.Mode.NOBIO

            if (bioEnabled && !bioVerified) {
                _events.tryEmit(Event.BioNotVerified)
                return@launch
            }
            if (bioEnabled && biometricCapability != BiometricGate.Capability.AVAILABLE) {
                _events.tryEmit(Event.BioUnavailable(biometricCapability))
                return@launch
            }

            runCatching {
                keyProvider.setMode(targetMode)
                _events.tryEmit(
                    if (bioEnabled) Event.BioEnabled else Event.BioDisabled,
                )
            }.onFailure { e ->
                _events.tryEmit(Event.SetModeFailed(e.message ?: "unknown"))
            }
        }
    }
}
