// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemoryCrypto — I 步(2026-09-10):MemoryItem 加密层
//
// 关键决策(I.2):接 DatabaseKeyManager 而非占位 IKM
//   - M3 DatabaseKeyManager 持有 32B 随机 SQLCipher 主密钥(由 AndroidKeystore 派生保护)
//   - I.2 用这个真随机作为 HKDF IKM,从 memoryKey 派生 per-namespace DEK
//   - 进程启动:provideIkm(...) 喂 32B 真随机(SQLCipher 主密钥)→ 缓存到 @Volatile
//   - DatabaseKeyManager.lock() 后:加密/解密用 cachedIkm(仍是相同随机,只是切到 wrapper 后)
//     — DatabaseKeyManager 不重置 32B,只清 unlockedPassphrase。加密仍在 IKM 缓存。
//   - 锁屏期间读写:仍能解密(因为 IKM 缓存),新写入仍能加密
//   - 进程被杀 → MemoryCrypto.ikm 重置为占位 → 旧数据需要重建 wrap 才能解密
//     **为了不丢旧数据**:`encryptIfNeeded` / `decryptIfNeeded` 失败时 fall back 到 old 占位 IKM
//     这样旧 v1. 密文(用占位 IKM)也能读到(只新数据用 IKM2 + v2. 标记)
//
// 记忆 4.2(2026-12-23):PRIVATE 独立密钥
//   - PRIVATE 人格记忆不再用共享 IKM,改用独立 32B 密钥(PrivateMemoryKeyProvider 存
//     SecureFileStore,由 AndroidKeystore 保护),HKDF info = "muse-memory-private-v1"
//   - 新密文前缀 v3.;v1/v2 旧数据仍可回读
//   - 即使共享 IKM 泄漏,PRIVATE 记忆也无法解密(横向隔离)
//
// 设计目标:
//   - **透明加密/解密**:MemoryRepository.store/retrieve 不感知,内部通过 MemoryCrypto 包装
//   - **namespace 路由**:敏感 namespace 加密,公共 namespace 明文
//     - 加密:`persona:*:user.*` + `persona:*:rel.*` + `persona:PRIVATE:*` (全部)
//     - 明文:`persona:*:general.*` + `system:*`
//   - **per-namespace key 派生**:用 namespace 名作 salt 派生不同 DEK(横向隔离)
//   - **真 master key 复用**:与 M3 DatabaseKeyManager 同源(AndroidKeystore 派生)
//
// 安全考虑:
//   - value 字段加密后,emulator `adb shell run-as com.muse cat databases/muse.db`
//     看不到敏感内容
//   - DEK 派生:IKM(由 AndroidKeystore 保护) → HKDF-SHA256(salt=memoryKey, info="muse-memory-v1")
//   - 同 persona 不同 namespace 用不同 DEK(横向隔离)
//
// 设计取舍:
//   - **Room schema 不动**:MemoryItemEntity.value 字段保持 String,内容可能是 v1./v2./v3. base64(密文)或明文
//   - **不动 MemoryDao**:MemoryRepository 层做加密/解密,DAO 看到的是密文/明文
//   - **v1/v2/v3 兼容性**:v1(占位 IKM)/ v2(共享真 IKM)/ v3(PRIVATE 独立 IKM)

package com.muse.memory.crypto

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * I 步:MemoryItem 透明加密层(真 IKM 派生)
 */
@Singleton
class MemoryCrypto @Inject constructor() {

    companion object {
        /** v1 旧版本(I.1 占位 IKM) */
        private const val CIPHER_VERSION_V1 = "v1."
        /** v2 新版本(I.2 共享真 IKM) */
        private const val CIPHER_VERSION_V2 = "v2."
        /** v3 PRIVATE 独立密钥(记忆 4.2) */
        private const val CIPHER_VERSION_V3 = "v3."

        /** v1 占位 IKM(backward compat for I.1 期间加密的数据) */
        private val PLACEHOLDER_IKM = ByteArray(32) { (it + 1).toByte() }

        /** 加密 namespace 列表 */
        private val SENSITIVE_NAMESPACES = listOf("user", "rel")

        /** GCM nonce 长度 */
        private const val GCM_NONCE_LEN = 12

        /** HKDF info(共享密钥) */
        private const val HKDF_INFO = "muse-memory-v1"

        /** HKDF info(PRIVATE 独立密钥) */
        private const val HKDF_INFO_PRIVATE = "muse-memory-private-v1"

        /** PRIVATE 人格类型前缀 */
        private const val PRIVATE_PREFIX = "persona:PRIVATE:"
    }

    /**
     * I.2:进程内 IKM 缓存(v2 用)
     *
     * 通过 [provideIkm] 在 App 启动后立即设置。
     * Default = null,encrypt 失败时 fallback 到 v1 占位(避免崩溃,只是数据走错密钥)。
     */
    @Volatile
    private var ikm: ByteArray? = null

    /**
     * 记忆 4.2:PRIVATE 人格独立 IKM(v3 用)
     * 由 [PrivateMemoryKeyProvider] 启动时从 SecureFileStore 加载并注入。
     */
    @Volatile
    private var privateIkm: ByteArray? = null

    /**
     * I.2:喂入 32B 真随机 IKM(由 DatabaseKeyManager 持有)
     *
     * 调用方:MuseApp.onCreate() 或 MemoryCrypto init
     */
    fun provideIkm(key: ByteArray) {
        require(key.size == 32) { "IKM must be 32B, got ${key.size}" }
        ikm = key.copyOf()
    }

    /**
     * 记忆 4.2:喂入 PRIVATE 人格独立 32B IKM
     */
    fun providePrivateIkm(key: ByteArray) {
        require(key.size == 32) { "private IKM must be 32B, got ${key.size}" }
        privateIkm = key.copyOf()
    }

    /** 是否为 PRIVATE 人格记忆 key */
    fun isPrivateKey(memoryKey: String): Boolean = memoryKey.startsWith(PRIVATE_PREFIX)

    /**
     * 判定 memoryKey 是否需要加密
     */
    fun shouldEncrypt(memoryKey: String): Boolean {
        if (isPrivateKey(memoryKey)) return true
        val parts = memoryKey.split(":")
        if (parts.size < 3) return false
        if (parts[0] != "persona") return false
        val namespace = parts[2].substringBefore('.', "")
        return namespace in SENSITIVE_NAMESPACES
    }

    /**
     * 加密(若需要)
     */
    fun encryptIfNeeded(memoryKey: String, value: String): String {
        if (!shouldEncrypt(memoryKey)) return value
        if (isPrivateKey(memoryKey)) {
            // 2026-12-24:PRIVATE 必须用独立密钥,缺失时显式失败,禁止静默降级为共享 v2
            val privateKey = checkNotNull(privateIkm) {
                "PRIVATE 独立记忆密钥未就绪,拒绝用共享密钥加密"
            }
            return encryptImpl(memoryKey, value, privateKey, CIPHER_VERSION_V3, HKDF_INFO_PRIVATE)
        }
        val masterKey = ikm ?: PLACEHOLDER_IKM
        val prefix = if (ikm != null) CIPHER_VERSION_V2 else CIPHER_VERSION_V1
        return encryptImpl(memoryKey, value, masterKey, prefix, HKDF_INFO)
    }

    /**
     * 解密(若需要)
     */
    fun decryptIfNeeded(memoryKey: String, stored: String): String {
        return when {
            stored.startsWith(CIPHER_VERSION_V3) -> {
                // 2026-12-24:缺独立密钥时显式失败,不把密文原文当明文回给 UI/prompt
                val privateKey = checkNotNull(privateIkm) {
                    "PRIVATE 独立记忆密钥未就绪,无法解密 v3 记忆"
                }
                decryptImpl(memoryKey, stored.removePrefix(CIPHER_VERSION_V3), privateKey, HKDF_INFO_PRIVATE)
            }
            stored.startsWith(CIPHER_VERSION_V2) -> {
                val masterKey = ikm ?: return stored  // 没 IKM → v2 数据读不到,fallback 原值
                decryptImpl(memoryKey, stored.removePrefix(CIPHER_VERSION_V2), masterKey, HKDF_INFO)
            }
            stored.startsWith(CIPHER_VERSION_V1) -> {
                // v1 旧数据用占位 IKM 解(因为 DatabaseKeyManager 可能产生不同的随机值)
                decryptImpl(memoryKey, stored.removePrefix(CIPHER_VERSION_V1), PLACEHOLDER_IKM, HKDF_INFO)
            }
            else -> stored  // 旧明文 / 未加密 namespace
        }
    }

    private fun encryptImpl(
        memoryKey: String,
        value: String,
        ikm: ByteArray,
        prefix: String,
        info: String,
    ): String {
        val dek = deriveDek(ikm, memoryKey, info)
        val nonce = ByteArray(GCM_NONCE_LEN).also { java.security.SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(dek, "AES"), GCMParameterSpec(128, nonce))
        val ctWithMac = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val combined = nonce + ctWithMac
        return prefix + Base64.getEncoder().encodeToString(combined)
    }

    private fun decryptImpl(
        memoryKey: String,
        encoded: String,
        ikm: ByteArray,
        info: String,
    ): String {
        val combined = Base64.getDecoder().decode(encoded)
        require(combined.size >= GCM_NONCE_LEN) { "encrypted value too short: ${combined.size}" }
        val nonce = combined.copyOfRange(0, GCM_NONCE_LEN)
        val ctWithMac = combined.copyOfRange(GCM_NONCE_LEN, combined.size)
        val dek = deriveDek(ikm, memoryKey, info)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(dek, "AES"), GCMParameterSpec(128, nonce))
        return String(cipher.doFinal(ctWithMac), Charsets.UTF_8)
    }

    /**
     * I.2:从 IKM + namespace 派生 DEK
     *
     * @param ikm 32B master key(I.2 来自 DatabaseKeyManager 或 v1 占位;v3 来自独立密钥)
     */
    private fun deriveDek(ikm: ByteArray, memoryKey: String, info: String): ByteArray =
        HkdfSha256.derive(ikm, memoryKey.toByteArray(Charsets.UTF_8), info.toByteArray(), 32)
}

/** HKDF-SHA256(纯 Java 实现) */
internal object HkdfSha256 {
    fun derive(ikm: ByteArray, salt: ByteArray?, info: ByteArray?, outlen: Int): ByteArray {
        require(outlen > 0) { "outlen must be > 0" }
        val effectiveSalt = salt ?: ByteArray(32)
        val prk = hmacSha256(effectiveSalt, ikm)
        val out = ByteArray(outlen)
        var offset = 0
        var prev = ByteArray(0)
        var counter = 1
        while (offset < outlen) {
            val input = ByteArray(prev.size + (info?.size ?: 0) + 1)
            System.arraycopy(prev, 0, input, 0, prev.size)
            if (info != null) System.arraycopy(info, 0, input, prev.size, info.size)
            input[input.size - 1] = counter.toByte()
            prev = hmacSha256(prk, input)
            val take = minOf(prev.size, outlen - offset)
            System.arraycopy(prev, 0, out, offset, take)
            offset += take
            counter++
        }
        return out
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }
}
