// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Mnemonic — BIP39 标准助记词生成 / 校验 / seed 派生
//
// 用途:M4.5-B 跨设备恢复(SPEC §6 加密方案 → Recovery Phrase)
// 互通:Trezor / Ledger / MetaMask 等所有 BIP39 钱包的 12/24 词
//
// 流程(BIP39 spec):
//   1. 生成 128/256 bit 熵(对应 12/24 词)
//   2. 熵 → SHA256 → 取前 (entropyLen / 32) 位作为 checksum
//   3. 熵 + checksum → 分 11 bit 一组 → 在 wordlist 中查找
//   4. seed = PBKDF2-HMAC-SHA512(mnemonic_norm, "mnemonic" + passphrase, 2048 iter, 64B)
//
// 词表:assets/bip39-english.txt(2048 词) + bip39-chinese-simplified.txt
//      通过 Context.assets.open() 加载

package com.muse.crypto

import android.content.Context
import com.muse.crypto.wordlist.MnemonicWordlist
import kotlinx.serialization.Serializable
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 12-word BIP39 助记词(SPEC §11 加密方案)
 */
@Serializable
data class MnemonicPhrase(
    /** 12 词,空格分隔,小写(EN)/UTF-8 字符(中文) */
    val words: List<String>,
    val wordlist: MnemonicWordlist,
) {
    /** "word1 word2 ... word12" */
    fun asString(): String = words.joinToString(" ")

    companion object {
        /** 12-word → 128 bit entropy → 4 bit checksum = 132 bits / 11 = 12 words */
        const val DEFAULT_WORD_COUNT = 12
        const val DEFAULT_ENTROPY_BITS = 128
    }
}

/**
 * BIP39 助记词生成器(非 Hilt,纯类)。
 * 持有词表缓存;services 按需 `new Mnemonic(context)`。
 */
class Mnemonic(private val context: Context) {
    private val wordlistCache = mutableMapOf<MnemonicWordlist, List<String>>()

    /**
     * 生成新 12 词助记词(128 bit entropy + SHA256 checksum)。
     *
     * @param wordlist 词表(English 默认)
     * @return 12 词 + 词表类型
     */
    fun generate(wordlist: MnemonicWordlist = MnemonicWordlist.ENGLISH): MnemonicPhrase {
        val entropyBytes = MnemonicPhrase.DEFAULT_ENTROPY_BITS / 8  // 16
        val entropy = ByteArray(entropyBytes).also { java.security.SecureRandom().nextBytes(it) }
        return fromEntropy(entropy, wordlist)
    }

    /**
     * 从 raw entropy 生成助记词(测试用)。
     */
    fun fromEntropy(entropy: ByteArray, wordlist: MnemonicWordlist = MnemonicWordlist.ENGLISH): MnemonicPhrase {
        val words = loadWordlist(wordlist)
        require(entropy.size in 16..32 && entropy.size % 4 == 0) {
            "entropy must be 16/20/24/28/32 bytes (128/160/192/224/256 bits), got ${entropy.size}"
        }
        val checksumBits = entropy.size / 4  // 128/32 = 4 bits for 128-bit entropy
        val hash = sha256(entropy)
        val checksum = hash[0].toInt() ushr (8 - checksumBits) and ((1 shl checksumBits) - 1)

        // entropy bits + checksum bits → split into 11-bit groups
        val totalBits = entropy.size * 8 + checksumBits
        require(totalBits % 11 == 0) { "invalid entropy+checksum length: $totalBits bits" }
        val wordCount = totalBits / 11  // 12 for 128-bit

        val result = ArrayList<String>(wordCount)
        var acc = 0
        var accBits = 0
        for (b in entropy) {
            acc = (acc shl 8) or (b.toInt() and 0xFF)
            accBits += 8
            while (accBits >= 11) {
                accBits -= 11
                val idx = (acc shr accBits) and 0x7FF
                result.add(words[idx])
                acc = acc and ((1 shl accBits) - 1)
            }
        }
        // append checksum
        acc = (acc shl checksumBits) or checksum
        accBits += checksumBits
        require(accBits == 11) { "remaining bits after entropy: $accBits (expected 11)" }
        val idx = acc and 0x7FF
        result.add(words[idx])

        check(result.size == wordCount) {
            "generated ${result.size} words, expected $wordCount"
        }
        return MnemonicPhrase(result, wordlist)
    }

    /**
     * 从助记词恢复 entropy(BIP39 校验流程:反查 wordlist + 重组 bit + 校验 checksum)。
     */
    fun toEntropy(phrase: MnemonicPhrase): ByteArray {
        val words = loadWordlist(phrase.wordlist)
        val wordToIdx = words.withIndex().associate { (i, w) -> w to i }

        val tokenCount = phrase.words.size
        require(tokenCount in 12..24 && (tokenCount - 12) % 3 == 0) {
            "word count must be 12/15/18/21/24, got $tokenCount"
        }

        // 重组 bit stream
        val bitStream = StringBuilder(tokenCount * 11)
        for (w in phrase.words) {
            val idx = wordToIdx[w]
                ?: throw IllegalArgumentException("word '$w' not in ${phrase.wordlist} wordlist")
            val binary = Integer.toBinaryString(idx).padStart(11, '0')
            bitStream.append(binary)
        }

        val checksumBits = tokenCount / 3  // 12-word → 4 checksum bits
        val entropyBits = bitStream.length - checksumBits
        require(entropyBits % 8 == 0) { "entropy bits not aligned: $entropyBits" }
        val entropyLen = entropyBits / 8
        require(entropyLen in 16..32) { "entropy length $entropyLen out of range" }

        // bytes from bitstream
        val entropy = ByteArray(entropyLen)
        for (i in 0 until entropyLen) {
            val byteStr = bitStream.substring(i * 8, i * 8 + 8)
            entropy[i] = byteStr.toInt(2).toByte()
        }
        // checksum from last `checksumBits` bits
        val expectedChecksum = bitStream.substring(entropyBits).toInt(2)
        val hash = sha256(entropy)
        val actualChecksum = hash[0].toInt() ushr (8 - checksumBits) and ((1 shl checksumBits) - 1)
        require(expectedChecksum == actualChecksum) {
            "BIP39 checksum mismatch (got=$expectedChecksum want=$actualChecksum)"
        }
        return entropy
    }

    /**
     * PBKDF2-HMAC-SHA512(mnemonic, salt="mnemonic"+passphrase, 2048, 64B) 派生 seed。
     *
     * 标准 BIP39 seed 派生 — 任何 BIP39 钱包(Trezor/Ledger/...)用相同输入都得到相同 seed。
     */
    fun toSeed(phrase: MnemonicPhrase, passphrase: CharArray = charArrayOf()): ByteArray {
        val salt = ("mnemonic" + passphrase.concatToString()).toByteArray()
        // 规范化 mnemonic:NFKD + 单词间单个空格
        val normalizedMnemonic = phrase.words.joinToString(" ").normalizeNFKD()
        val spec = PBEKeySpec(normalizedMnemonic.toCharArray(), salt, 2048, 512)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512")
        val key = factory.generateSecret(spec)
        spec.clearPassword()
        passphrase.fill('\u0000')
        return key.encoded
    }

    /**
     * 加载词表(2048 词),缓存到内存。
     *
     * 优先从 Android assets 加载(生产路径),fallback 到 classpath(单元测试 + JVM 路径)。
     */
    private fun loadWordlist(wordlist: MnemonicWordlist): List<String> {
        wordlistCache[wordlist]?.let { return it }
        val filename = when (wordlist) {
            MnemonicWordlist.ENGLISH -> "bip39-english.txt"
            MnemonicWordlist.CHINESE_SIMPLIFIED -> "bip39-chinese-simplified.txt"
        }
        // 路径 1:Android assets(生产)
        val words: List<String> = try {
            context.assets.open(filename).bufferedReader().use { reader ->
                reader.readLines().filter { it.isNotBlank() }
            }
        } catch (e: Exception) {
            // 路径 2:classpath(单元测试 / Robolectric assets 不可用时)
            val classpathStream = Mnemonic::class.java.classLoader!!.getResourceAsStream(filename)
                ?: error("BIP39 wordlist not found in assets or classpath: $filename")
            classpathStream.bufferedReader().use { reader ->
                reader.readLines().filter { it.isNotBlank() }
            }
        }
        require(words.size == 2048) { "$filename has ${words.size} words, expected 2048" }
        wordlistCache[wordlist] = words
        return words
    }

    private fun sha256(data: ByteArray): ByteArray =
        java.security.MessageDigest.getInstance("SHA-256").digest(data)

    /** NFKD 规范化 — Kotlin 标准库无 NFKD,用 Normalizer 转 ASCII/Unicode 等价形式 */
    private fun String.normalizeNFKD(): String =
        java.text.Normalizer.normalize(this, java.text.Normalizer.Form.NFKD)
}
