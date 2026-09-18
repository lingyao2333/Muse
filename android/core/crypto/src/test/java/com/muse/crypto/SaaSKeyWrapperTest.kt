// SPDX-License-Identifier: Apache-2.0
//
// SaaSKeyWrapperTest — DEK 派生 + AES-GCM 包裹/解开 roundtrip

package com.muse.crypto

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.muse.crypto.wordlist.MnemonicWordlist
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
class SaaSKeyWrapperTest {

    private val mnemonic = Mnemonic(ApplicationProvider.getApplicationContext())
    private val wrapper = SaaSKeyWrapper(ApplicationProvider.getApplicationContext())

    /**
     * 用例:roundtrip — mnemonic → DEK → wrap(privKey) → unwrap → 原 privKey
     */
    @Test
    fun `wrap and unwrap roundtrip with mnemonic DEK`() {
        val phrase = mnemonic.generate(MnemonicWordlist.ENGLISH)
        // 模拟 SyncKeyPair 私钥 = 32B 随机
        val privKey = ByteArray(32) { (it + 7).toByte() }

        val wrapped = wrapper.recover(phrase, wrapper.wrap(wrapper.deriveDek(phrase), privKey))
        assertArrayEquals("unwrapped privKey must match original", privKey, wrapped)
    }

    /**
     * 用例:DEK 派生确定性 — 同一 mnemonic 多次 deriveDek 应得同一 DEK
     */
    @Test
    fun `deriveDek is deterministic for same mnemonic`() {
        val phrase = mnemonic.generate(MnemonicWordlist.ENGLISH)
        val dek1 = wrapper.deriveDek(phrase)
        val dek2 = wrapper.deriveDek(phrase)
        assertArrayEquals(dek1, dek2)
        assertEquals(32, dek1.size)
    }

    /**
     * 用例:DEK 跨 mnemonic 不同 — 两个不同 mnemonic → 不同 DEK
     */
    @Test
    fun `different mnemonics produce different DEKs`() {
        val a = mnemonic.generate(MnemonicWordlist.ENGLISH)
        val b = mnemonic.generate(MnemonicWordlist.ENGLISH)
        assertNotEquals(a.words, b.words)  // 极小概率相同词,这里确保 generate 真随机
        val dekA = wrapper.deriveDek(a)
        val dekB = wrapper.deriveDek(b)
        assertNotEquals(dekA.toList(), dekB.toList())
    }

    /**
     * 用例:passphrase 影响 DEK — 同一 mnemonic,空 passphrase vs "extra" 应得不同 DEK
     */
    @Test
    fun `passphrase changes DEK derivation`() {
        val phrase = mnemonic.generate(MnemonicWordlist.ENGLISH)
        val dekNoPass = wrapper.deriveDek(phrase)
        val dekWithPass = wrapper.deriveDek(phrase, "extra".toCharArray())
        assertNotEquals(dekNoPass.toList(), dekWithPass.toList())
    }

    /**
     * 用例:wrap 每次产生不同 nonce(随机 12B)
     */
    @Test
    fun `wrap uses random nonce each call`() {
        val phrase = mnemonic.generate(MnemonicWordlist.ENGLISH)
        val dek = wrapper.deriveDek(phrase)
        val privKey = ByteArray(32) { it.toByte() }
        val w1 = wrapper.wrap(dek, privKey)
        val w2 = wrapper.wrap(dek, privKey)
        assertEquals(privKey.size + 12 + 16, w1.size)  // 32 + 12 nonce + 16 mac
        assertNotEquals("ciphertext portion must differ (random nonce)", w1.toList(), w2.toList())
        // 前 12B 是 nonce,通常会不同
        val nonce1 = w1.copyOfRange(0, 12)
        val nonce2 = w2.copyOfRange(0, 12)
        assertNotEquals(nonce1.toList(), nonce2.toList())
    }

    /**
     * 用例:篡改 wrapped 数据(改 1 字节)→ unwrap 抛 AEADBadTagException(GCM MAC 校验)
     */
    @Test(expected = javax.crypto.AEADBadTagException::class)
    fun `unwrap rejects tampered ciphertext`() {
        val phrase = mnemonic.generate(MnemonicWordlist.ENGLISH)
        val dek = wrapper.deriveDek(phrase)
        val privKey = ByteArray(32) { 0xAB.toByte() }
        val wrapped = wrapper.wrap(dek, privKey)
        // 翻转 ciphertext 最后一字节(避开 nonce 区,在 MAC 之前)
        val tampered = wrapped.copyOf()
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 0xFF).toByte()
        wrapper.unwrap(dek, tampered)
    }

    /**
     * 用例:recover(整体路径) — 用 backup 文件 + mnemonic 恢复 privKey
     */
    @Test
    fun `recover restores privKey from wrapped backup`() {
        val phrase = mnemonic.generate(MnemonicWordlist.ENGLISH)
        val privKey = ByteArray(32) { (it * 11 + 3).toByte() }
        val dek = wrapper.deriveDek(phrase)
        val wrapped = wrapper.wrap(dek, privKey)
        // 模拟换设备场景:用户输入 mnemonic + wrapped 文件
        val restored = wrapper.recover(phrase, wrapped)
        assertArrayEquals(privKey, restored)
    }
}
