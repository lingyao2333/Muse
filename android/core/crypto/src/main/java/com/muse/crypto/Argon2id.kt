// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Argon2id — 标准 PHC 字符串 hash/verify 包装
//
// 用途:M4.5-B 用户密码登录/注册(SPEC §6 AuthSecret)
// 互通:MuseCloud server 用 $argon2id$v=19$m=...,t=...,p=...$<salt>$<hash> 格式,
// 本类产出的 PHC 字符串可直接被 server verify。
//
// 参数(对齐 MuseCloud config/settings.yml 默认):
//   - memory      = 65536 KiB(64 MiB)
//   - iterations  = 3
//   - parallelism = 4
//   - saltLength  = 16 bytes(随机生成,每次 hash 不同)
//   - keyLength   = 32 bytes
//
// 性能:emulator x86_64 单次 hash ≈100-200ms(用户登录可接受)。
//
// 依赖:de.mkammerer:argon2-jvm 2.11(标准 Argon2 reference impl)。

package com.muse.crypto

import de.mkammerer.argon2.Argon2Factory
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class Argon2id @Inject constructor() {

    /** MuseCloud 互通参数(SPEC §11 / MuseCloud settings.yml Argon2id 节) */
    data class Params(
        val memoryKiB: Int = 65536,
        val iterations: Int = 3,
        val parallelism: Int = 4,
        val saltLength: Int = 16,
        val keyLength: Int = 32,
    )

    private val argon2 = Argon2Factory.create(Argon2Factory.Argon2Types.ARGON2id)
    private val params = Params()

    /**
     * 计算密码的 Argon2id PHC 字符串 hash。
     *
     * @param password 用户密码(明文)
     * @return PHC 字符串,例:`$argon2id$v=19$m=65536,t=3,p=4$<salt-b64>$<hash-b64>`
     */
    fun hash(password: CharArray): String {
        require(password.isNotEmpty()) { "password must not be empty" }
        // argon2-jvm 2.11:hash(iterations, memoryKiB, parallelism, password)
        return argon2.hash(params.iterations, params.memoryKiB, params.parallelism, password)
            .also { password.fill('\u0000') }  // best-effort wipe
    }

    /**
     * 验证密码与 PHC 字符串是否匹配。
     *
     * @param password 用户输入的密码
     * @param phc      注册时返回的 PHC 字符串(或 server 返回的)
     * @return true = 匹配;false = 不匹配
     */
    fun verify(password: CharArray, phc: String): Boolean {
        if (password.isEmpty() || phc.isBlank()) return false
        return try {
            argon2.verify(phc, password)
        } catch (e: Exception) {
            // 格式错误的 PHC 字符串(被篡改 / 旧版 hash / native lib 解析失败)→ 不通过
            false
        } finally {
            password.fill('\u0000')
        }
    }

    /**
     * 当前 Argon2id 参数(给 UI 展示用,例如 Settings 页面显示 KDF 配置)。
     */
    fun params(): Params = params
}
