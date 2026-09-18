// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PersonaEngine — 灵犀人格切换引擎
//
// 设计要点(详见 .harness/docs/persona-protocol.md §3.1):
//   1. MASTER 唯一,不可删除/重命名(由 Persona.init 校验)
//   2. 禁止静默漂移:人格切换必须显式 confirmed=true
//   3. PRIVATE 强制禁云:即使 cloudPath 启用,PRIVATE 也走 fast_path
//   4. 切换 = 上下文切换,不是状态切换(共享记忆 + 切换偏好)
//
// 状态管理:StateFlow + Repository 同步(用户决策)
//   - StateFlow 立即广播 UI 状态(Compose 关心"切换瞬间")
//   - Repository 持久化(异步,不阻塞 UI)
//
// 用法(ViewModel):
//   viewModelScope.launch {
//       personaEngine.ensureInitialized()
//       personaEngine.observe().collect { state -> ... }
//       val result = personaEngine.switchTo(PersonaType.WORK, confirmed = true)
//   }

package com.muse.persona

import android.util.Log
import com.muse.memory.repo.PersonaRepository
import com.muse.protocol.Persona
import com.muse.protocol.PersonaType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 人格切换引擎
 */
@Singleton
class PersonaEngine @Inject constructor(
    private val personaRepository: PersonaRepository,
    /** M4.5-C: PRIVATE persona 真 X25519 keypair 生成 + 私钥持久化 */
    private val personaKeyStore: PersonaKeyStore,
) {

    private val _state = MutableStateFlow<PersonaState>(PersonaState.Loading)
    /** 观察当前人格状态(Loading → Active | Error) */
    fun observe(): StateFlow<PersonaState> = _state.asStateFlow()

    /** 当前活跃人格快照(可能为 null 当 Loading) */
    suspend fun active(): Persona? = (_state.value as? PersonaState.Active)?.persona

    /**
     * 启动时调一次:确保 MASTER 已存在 + 加载为活跃人格
     *
     * Phase C 实现:首次启动用 MASTER,后续启动回放"上次活跃 persona"(Phase D 加 DataStore 持久化)
     * 当前简化:总是用 MASTER(避免 Phase C 引入 DataStore 复杂度)
     */
    suspend fun ensureInitialized(): Result<Persona> {
        return runCatching {
            // 1. 确保默认 MASTER 存在
            personaRepository.ensureDefaultMaster()

            // 2. 读取 MASTER 作为初始活跃 persona
            val master = personaRepository.getByType(PersonaType.MASTER)
                ?: throw IllegalStateException("MASTER 人格初始化失败(ensureDefaultMaster 已执行)")

            _state.value = PersonaState.Active(master)
            master
        }.onFailure { e ->
            _state.value = PersonaState.Error("初始化失败: ${e.message ?: e::class.java.simpleName}")
        }
    }

    /**
     * 切换人格
     *
     * @param target 目标人格
     * @param confirmed 是否显式确认;默认 false — 调用方必须传入 true 才能切换
     * @param cloudEnabled 云端路径是否启用(M4 muse-cloud 同步开启时为 true)
     * @return Result.success(Persona) 或 Result.failure(throwable)
     *
     * 异常:
     *   - IllegalArgumentException:confirmed=false(禁止静默漂移)
     *   - IllegalStateException:目标人格不存在(MASTER/LIFE 等从未创建)
     *   - IllegalStateException:PRIVATE + cloudEnabled(PRIVATE 强制禁云)
     */
    suspend fun switchTo(
        target: PersonaType,
        confirmed: Boolean = false,
        cloudEnabled: Boolean = false,
    ): Result<Persona> {
        if (!confirmed) {
            return Result.failure(
                IllegalArgumentException("人格切换必须用户确认(confirmed=true)。禁止静默漂移(SPEC §5)。")
            )
        }

        if (target == PersonaType.PRIVATE && cloudEnabled) {
            return Result.failure(
                IllegalStateException("PRIVATE 人格强制禁云;关闭 cloud_path 后再切换")
            )
        }

        return runCatching {
            val current = active() ?: throw IllegalStateException("引擎未初始化,请先调 ensureInitialized()")

            // 同一类型切换视为幂等:不更新数据库,直接返回
            if (current.type == target) {
                return@runCatching current
            }

            // 从 DB 读取目标 persona(可能不存在:LIFE/PRIVATE 默认未创建)
            val targetPersona = personaRepository.getByType(target)
                ?: throw IllegalStateException("目标人格 ${target.name} 不存在;首次切换需先创建")

            // 更新 updatedAt 并写回
            val updated = targetPersona.copy(updatedAt = System.currentTimeMillis())
            personaRepository.upsert(updated)

            _state.value = PersonaState.Active(updated)
            updated
        }.onFailure { e ->
            // 保留前一个状态,不覆盖为 Error(切换失败 ≠ 引擎崩溃)
            // 调用方通过 Result.failure 自己处理 UI 反馈
        }
    }

    /**
     * 创建一个新人格(子人格 WORK/LIFE/PRIVATE)
     *
     * 注意:MASTER 不可通过此方法创建(由 ensureInitialized 内部处理)
     *
     * M4.5-C:PRIVATE 人格现在配真 X25519 keypair(经 PersonaKeyStore 加密落盘)
     * 而非 32 字节 0 占位。WORK/LIFE 仍不需要公钥(共享 MASTER 信封)。
     *
     * @return 创建后的 Persona;若类型已存在则返回已有实例(幂等)
     */
    suspend fun createPersona(type: PersonaType, name: String? = null): Result<Persona> {
        if (type == PersonaType.MASTER) {
            return Result.failure(IllegalArgumentException("MASTER 人格不可手动创建"))
        }

        return runCatching {
            personaRepository.getByType(type) ?: run {
                val now = System.currentTimeMillis()
                val defaultName = name ?: when (type) {
                    PersonaType.WORK -> "Work"
                    PersonaType.LIFE -> "Life"
                    PersonaType.PRIVATE -> "Private"
                    PersonaType.MASTER -> "Master"  // 不会到这里
                }
                val personaId = "persona-${type.name}"
                // PRIVATE 必须配真 X25519 公钥(SPEC §5);M4.5-C 起取代原 32B 0 占位
                val publicKey = if (type == PersonaType.PRIVATE) {
                    val (pk, _) = personaKeyStore.getOrCreate(personaId)
                    Log.i(TAG, "PRIVATE persona $personaId generated X25519 keypair")
                    pk
                } else {
                    null
                }
                personaRepository.upsert(
                    Persona(
                        id = personaId,
                        type = type,
                        name = defaultName,
                        createdAt = now,
                        updatedAt = now,
                        allowSilentDrift = false,
                        publicKeyX25519 = publicKey,
                    )
                )
                personaRepository.getByType(type)!!
            }
        }
    }

    companion object {
        private const val TAG = "PersonaEngine"
    }
}
