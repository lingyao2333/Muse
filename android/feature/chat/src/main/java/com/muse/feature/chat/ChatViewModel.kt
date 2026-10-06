// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ChatViewModel — 对话屏 ViewModel
//
// Phase D 核心业务闭环:
//   sendMessage() 写入 user 消息 → 调 InferenceRouter → 写 assistant 消息
//
// 状态:
//   - personaState: PersonaEngine.observe() (Loading/Active/Error)
//   - sessions: SessionRepository.observeByPersona()
//   - messages: MessageRepository.observeBySession() (按 currentSessionId 切换)
//   - isGenerating / error / input

package com.muse.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muse.inference.InferenceRequest
import com.muse.inference.NetworkStatusMonitor
import com.muse.inference.StreamUpdate
import com.muse.inference.InferenceResponse
import com.muse.inference.InferenceRouter
import com.muse.memory.crypto.BiometricGate
import com.muse.memory.crypto.DatabaseKeyProvider
import com.muse.memory.repo.MessageRepository
import com.muse.memory.repo.SessionRepository
import com.muse.persona.PersonaEngine
import com.muse.persona.PersonaState
import com.muse.protocol.Message
import com.muse.protocol.MessageRole
import com.muse.protocol.Session
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel @Inject constructor(
    private val sessionRepository: SessionRepository,
    private val messageRepository: MessageRepository,
    private val personaEngine: PersonaEngine,
    private val inferenceRouter: InferenceRouter,
    private val keyProvider: DatabaseKeyProvider,
    private val biometricGate: BiometricGate,
    localModelManager: com.muse.local.LocalModelManager,
    private val localProvider: com.muse.local.MuseLocalProvider,
    byoStore: com.muse.local.ByoCloudConfigStore,
    private val networkStatusMonitor: NetworkStatusMonitor,
) : ViewModel() {

    // ---- Persona 状态 ----
    val personaState: StateFlow<PersonaState> = personaEngine.observe()

    // ---- 输入栏模型徽标(Sprint 49:读实际解析到的模型,替代硬编码 "Qwen3.8-27B") ----
    // Sprint 59 C6:云端档启用时徽标追加 "+云端"(供用户一眼看到当前推理档位组合)
    val modelChip: StateFlow<String> = combine(
        localModelManager.activeModelName,
        byoStore.config,
    ) { name, byo ->
        val base = name?.removeSuffix(".gguf")
            ?.replace(Regex("[-_]q4[_k]*_?m$", RegexOption.IGNORE_CASE), "")
            ?.replace(Regex("[-_]instruct$", RegexOption.IGNORE_CASE), "")
            ?: "本地模型"
        if (byo.enabled) "$base · +云端直连" else base
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "本地模型")

    // ---- Sprint 59 C4:流式输出缓冲(非 null 时 ChatScreen 渲染流式气泡) ----
    private val _streamingText = MutableStateFlow<String?>(null)
    val streamingText: StateFlow<String?> = _streamingText.asStateFlow()

    /**
     * Sprint 58:本地档不可用横幅状态
     *
     * - 本地模型未就绪(无模型文件 / 加载失败)且云端直连未启用 → 需要用户介入:
     *   消息会静默落 ORCHESTRATION echo(mock),必须引导去设置页
     * - 本地未就绪但云端已启用 → 云端主力承接,横幅降级为"仅本地缺位"提示(不误导)
     */
    enum class LocalTierBanner { NONE, NEEDS_SETUP, CLOUD_COVERING }

    val localTierBanner: StateFlow<LocalTierBanner> = combine(
        localModelManager.activeModelName,
        localProvider.loadedState,
        byoStore.config,
    ) { active, loaded, byo ->
        val localReady = active != null && loaded
        when {
            localReady -> LocalTierBanner.NONE
            byo.enabled -> LocalTierBanner.CLOUD_COVERING
            else -> LocalTierBanner.NEEDS_SETUP
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LocalTierBanner.NONE)

    // ---- 当前活跃 session id ----
    private val _currentSessionId = MutableStateFlow<String?>(null)
    val currentSessionId: StateFlow<String?> = _currentSessionId.asStateFlow()

    // ---- 当前 persona 的所有 session(侧边栏) ----
    // 按 personaState.flatMapLatest 切换订阅,每次 persona 变就重新订阅其 session 流
    val sessions: StateFlow<List<Session>> = personaState
        .map { (it as? PersonaState.Active)?.persona?.id }
        .flatMapLatest { personaId ->
            if (personaId == null) flowOf(emptyList()) else sessionRepository.observeByPersona(personaId)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // ---- 当前 session 的消息流(随 currentSessionId 切换) ----
    val messages: StateFlow<List<Message>> = _currentSessionId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else messageRepository.observeBySession(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // ---- 输入框 ----
    private val _input = MutableStateFlow("")
    val input: StateFlow<String> = _input.asStateFlow()

    // ---- 生成中标志 ----
    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    // ---- 最近响应元数据(诊断信息:路径 + tokens + 耗时) ----
    private val _lastResponse = MutableStateFlow<InferenceResponse?>(null)
    val lastResponse: StateFlow<InferenceResponse?> = _lastResponse.asStateFlow()

    // ---- 错误 ----
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    init {
        viewModelScope.launch {
            personaEngine.ensureInitialized()
        }
    }

    // ===== 用户事件 =====

    fun onInputChange(text: String) {
        _input.value = text
    }

    fun switchSession(sessionId: String) {
        _currentSessionId.value = sessionId
        _input.value = ""
        _lastResponse.value = null
    }

    /**
     * 删除会话(Sprint 52,硬删除:消息经 FK CASCADE 一并清除)。
     * 删除的是当前会话时置空 currentSessionId,
     * ChatScreen 的 LaunchedEffect(sessions) 会自动切到剩余首个会话,
     * 全部删空后 sendMessage 会自动建新会话。
     */
    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            messageRepository.deleteBySession(sessionId)
            sessionRepository.delete(sessionId)
            if (_currentSessionId.value == sessionId) {
                _currentSessionId.value = null
            }
        }
    }

    fun createNewSession() {
        viewModelScope.launch {
            val persona = (personaState.value as? PersonaState.Active)?.persona ?: return@launch
            val session = sessionRepository.create(
                personaId = persona.id,
                title = "新会话 ${System.currentTimeMillis() / 1000}",
            )
            _currentSessionId.value = session.id
            _input.value = ""
        }
    }

    /**
     * 核心业务链路:
     *   1) 写 user 消息
     *   2) 调 InferenceRouter.route(InferenceRequest)
     *   3) 写 assistant 消息(带 path/tokens/memoryKeys)
     *
     * 若无 currentSession,自动创建一个
     */
    fun sendMessage() {
        val text = _input.value.trim()
        if (text.isEmpty()) return
        val persona = (personaState.value as? PersonaState.Active)?.persona
        if (persona == null) {
            _error.value = "人格引擎未初始化"
            return
        }

        viewModelScope.launch {
            _isGenerating.value = true
            _error.value = null
            try {
                // 0) 确保有 session
                val sessionId = _currentSessionId.value ?: run {
                    val newSession = sessionRepository.create(
                        personaId = persona.id,
                        title = text.take(20).ifEmpty { "新会话" },
                    )
                    _currentSessionId.value = newSession.id
                    newSession.id
                }

                // 1) 写 user 消息
                messageRepository.append(
                    sessionId = sessionId,
                    role = MessageRole.USER,
                    content = text,
                )

                // 2) 调推理(流式:Sprint 59 C4,云端档增量输出;cache/local 单发统一成流事件)
                val request = InferenceRequest(
                    personaType = persona.type,
                    input = text,
                    sessionId = sessionId,
                    requiresTools = false,
                    requiresMemory = true,
                    isOffline = networkStatusMonitor.isOffline(), // Sprint 59.6:真实断网检测(ConnectivityManager),替代 Phase D+ 前的硬编码 false
                )
                _streamingText.value = ""
                var final: InferenceResponse? = null
                inferenceRouter.routeStream(request).collect { ev ->
                    when (ev) {
                        is StreamUpdate.Delta ->
                            _streamingText.value = (_streamingText.value ?: "") + ev.text
                        is StreamUpdate.Completed -> final = ev.response
                    }
                }
                _streamingText.value = null
                // 流全 miss(理论不可达,routeStream 内含编排兜底)→ 防御性回退非流式
                val response = final ?: inferenceRouter.route(request)
                _lastResponse.value = response

                // 3) 写 assistant 消息(含 path + source + tokens + 触发的记忆 keys)
                messageRepository.append(
                    sessionId = sessionId,
                    role = MessageRole.ASSISTANT,
                    content = response.content,
                    tokensUsed = response.tokensUsed,
                    inferencePath = response.path.name,
                    source = response.source,
                    memoryKeys = response.memoryKeysWritten,
                )

                _input.value = ""
            } catch (e: Throwable) {
                _error.value = "发送失败: ${e.message ?: e::class.java.simpleName}"
            } finally {
                _isGenerating.value = false
            }
        }
    }

    fun dismissError() {
        _error.value = null
    }

    // ===== M3.5 加密锁定状态 =====

    /** 加密是否锁定 — 锁定时 ChatScreen 显示 LockedCard,sendMessage 禁用
     *
     * 实现:把 keyProvider.isUnlocked(普通属性)包装成 StateFlow
     *   - 初始值用 isUnlocked
     *   - 用户调 unlock()/lock() 时手动更新
     *   - 不需要监听 AppLifecycle(用户切后台 30s 后会被 observer 锁)
     */
    private val _isLocked = MutableStateFlow(!keyProvider.isUnlocked)
    val isLocked: StateFlow<Boolean> = _isLocked.asStateFlow()

    /** M3.5:当前 crypto mode — UI 用来显示"已启用 BIO"徽章 */
    val cryptoMode = keyProvider.mode

    /** M3.5:BiometricGate 暴露给 UI(BiometricPrompt 需要) */
    val biometricGateProvider: BiometricGate = biometricGate

    /**
     * M3.5: 解锁 — 调 DatabaseKeyProvider.getPassphrase() 触发 ensureUnlocked
     *
     * NOBIO 模式: 同步 ensureUnlocked → isUnlocked = true
     * BIO 模式:  调用方需先 BiometricGate.prompt() 拿到 true 后再调此方法
     *
     * 返回 true = 解锁成功
     */
    suspend fun unlock(): Boolean = runCatching {
        keyProvider.getPassphrase()
        _isLocked.value = !keyProvider.isUnlocked
        true
    }.getOrElse { e ->
        _error.value = "解锁失败: ${e.message ?: e::class.java.simpleName}"
        false
    }

    /**
     * M3.5: 用户主动锁定(锁屏按钮) — 立即清零内存 passphrase
     */
    fun lock() {
        keyProvider.lock()
        _isLocked.value = true
    }
}
