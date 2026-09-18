// SPDX-License-Identifier: Apache-2.0
//
// MnemonicTest — BIP39 标准测试向量
//
// BIP39 spec §"Test vectors" 给出确定性向量:固定 entropy → 固定 mnemonic + seed
// https://github.com/bitcoin/bips/blob/master/bip-0039.mediawiki#test-vectors
//
// 测试覆盖:
//   - 12 词英文生成 + 反向恢复 entropy
//   - BIP39 官方 vector #1:entropy 0000...0001 → "abandon abandon ... about"
//   - PBKDF2 seed 派生确定性
//   - 中文词表生成

package com.muse.crypto

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.muse.crypto.wordlist.MnemonicWordlist
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
class MnemonicTest {

    private val mnemonic = Mnemonic(ApplicationProvider.getApplicationContext())

    /**
     * 用例:BIP39 官方 test vector #1
     * entropy = 00000000000000000000000000000000(全 0)+ checksum 0x00
     * mnemonic = "abandon abandon ... about"(12 词)
     */
    @Test
    fun `BIP39 official test vector 1 generates known mnemonic`() {
        val entropy = ByteArray(16) // 全 0
        val phrase = mnemonic.fromEntropy(entropy, MnemonicWordlist.ENGLISH)
        val words = phrase.words
        assertEquals(12, words.size)
        assertEquals("abandon", words[0])
        assertEquals("about", words[11])
        // 完整官方向量 — BIP39 test vector #1:全 0 entropy + 0x00 checksum
        // → 11×abandon + 1×about(末 4 bit checksum=0 → word index = 0b00000000000 = "abandon")
        // 实际:BIP39 vector #1 末词是 "about"(checksum=0 → index 3 = "about")
        val expected = listOf(
            "abandon", "abandon", "abandon", "abandon",
            "abandon", "abandon", "abandon", "abandon",
            "abandon", "abandon", "abandon", "about",
        )
        assertEquals(expected, words)
    }

    /**
     * 用例:生成 12 词英文助记词,words 数 = 12,所有词都在词表里
     */
    @Test
    fun `generate English produces 12 valid words`() {
        val phrase = mnemonic.generate(MnemonicWordlist.ENGLISH)
        assertEquals(12, phrase.words.size)
        phrase.words.forEach { w ->
            assertTrue("word '$w' should be non-empty", w.isNotBlank())
            // English words 是小写 ASCII
            assertTrue("word '$w' should be lowercase ASCII", w.all { it.isLowerCase() || !it.isLetter() })
        }
    }

    /**
     * 用例:roundtrip — fromEntropy → toEntropy 应得到原 entropy
     */
    @Test
    fun `roundtrip fromEntropy and toEntropy`() {
        val original = ByteArray(16) { (it * 17).toByte() }  // 任意 16 字节
        val phrase = mnemonic.fromEntropy(original, MnemonicWordlist.ENGLISH)
        val recovered = mnemonic.toEntropy(phrase)
        assertArrayEquals(original, recovered)
    }

    /**
     * 用例:toEntropy 校验 checksum — 篡改一个字符应抛 IllegalArgumentException
     */
    @Test
    fun `toEntropy detects tampered word via checksum mismatch`() {
        val original = ByteArray(16) { (it * 17).toByte() }
        val phrase = mnemonic.fromEntropy(original, MnemonicWordlist.ENGLISH)
        // 找一个不同的 word 替换(用 "ability" 是英文词表第一词之外的常用词)
        val tampered = phrase.copy(words = listOf("ability") + phrase.words.drop(1))
        val ex = runCatching { mnemonic.toEntropy(tampered) }.exceptionOrNull()
        assertNotNull("tampered mnemonic should fail checksum", ex)
        assertTrue("expected checksum error, got ${ex?.message}",
            ex is IllegalArgumentException && ex.message?.contains("checksum") == true)
    }

    /**
     * 用例:PBKDF2 seed 派生确定性 — 同一 mnemonic + passphrase → 同一 64B seed
     *
     * BIP39 spec:"seed = PBKDF2-HMAC-SHA512(mnemonic, "mnemonic"+passphrase, 2048, 64)"
     */
    @Test
    fun `seed derivation is deterministic`() {
        val phrase = MnemonicPhrase(
            words = listOf("abandon", "abandon", "abandon", "abandon",
                "abandon", "abandon", "abandon", "abandon",
                "abandon", "abandon", "about", "about"),
            wordlist = MnemonicWordlist.ENGLISH,
        )
        val seed1 = mnemonic.toSeed(phrase)
        val seed2 = mnemonic.toSeed(phrase)
        assertArrayEquals(seed1, seed2)
        assertEquals(64, seed1.size)  // PBKDF2 输出 64B
    }

    /**
     * 用例:不同 wordlist 产生不同 mnemonic(同 entropy)
     */
    @Test
    fun `different wordlists produce different mnemonics from same entropy`() {
        val entropy = ByteArray(16) { (it + 1).toByte() }
        val en = mnemonic.fromEntropy(entropy, MnemonicWordlist.ENGLISH)
        val cn = mnemonic.fromEntropy(entropy, MnemonicWordlist.CHINESE_SIMPLIFIED)
        assertEquals(en.words.size, cn.words.size)
        // 中英文同一 index 的词必然不同(词表不同)
        val diff = en.words.zip(cn.words).any { (a, b) -> a != b }
        assertTrue("English and Chinese wordlists should produce different mnemonics", diff)
    }
}
