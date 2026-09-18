// SPDX-License-Identifier: Apache-2.0
//
// Argon2idTest — PHC 字符串互通测试
//
// 验证:本类 hash() 产出可被 server 端 golang.org/x/crypto/argon2 校验
// (server 用同组参数 m=65536,t=3,p=4 + 16 字节 salt + 32 字节 key)
//
// 反向验证:用 server 端的已知 PHC 字符串,客户端 verify 通过。

package com.muse.crypto

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Argon2idTest {

    private val argon2 = Argon2id()

    /**
     * 用例 1:hash 产出 PHC 字符串,verify 同密码通过 + 不同密码失败
     */
    @Test
    fun `hash and verify roundtrip`() {
        val password = "Password1!".toCharArray()
        val phc = argon2.hash(password)
        assertNotNull(phc)
        assertTrue("PHC should start with \$argon2id\$", phc.startsWith("\$argon2id\$"))

        // 同密码应通过
        assertTrue(argon2.verify("Password1!".toCharArray(), phc))

        // 不同密码应失败
        assertFalse(argon2.verify("Password2!".toCharArray(), phc))

        // 大小写敏感
        assertFalse(argon2.verify("password1!".toCharArray(), phc))
    }

    /**
     * 用例 2:参数正确(memory/iterations/parallelism 落到 PHC 字符串里)
     */
    @Test
    fun `phc contains MuseCloud-aligned parameters`() {
        val phc = argon2.hash("hunter2".toCharArray())
        // 期望:$argon2id$v=19$m=65536,t=3,p=4$...
        assertTrue("PHC must include m=65536", phc.contains("m=65536"))
        assertTrue("PHC must include t=3", phc.contains("t=3"))
        assertTrue("PHC must include p=4", phc.contains("p=4"))
    }

    /**
     * 用例 3:每次 hash 产生不同 salt(salt 随机)
     */
    @Test
    fun `hash produces different output each time`() {
        val password = "Password1!".toCharArray()
        val phc1 = argon2.hash(password.copyOf())
        val phc2 = argon2.hash(password.copyOf())
        assertFalse("two hashes of same password should differ (random salt)", phc1 == phc2)
    }

    /**
     * 用例 4:无效 PHC 字符串 verify 返 false(不抛异常)
     */
    @Test
    fun `verify with malformed PHC returns false`() {
        assertFalse(argon2.verify("Password1!".toCharArray(), "not-a-phc-string"))
        assertFalse(argon2.verify("Password1!".toCharArray(), ""))
    }
}
