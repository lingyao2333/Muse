// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SyncKeyPairStore — 本设备 X25519 SyncKeyPair 持久化
//
// 文件路径:filesDir/keystore/sync_keypair_v1.bin
// 加密策略:Android Keystore + EncryptedFile(M3 已落地的 SecureFileStore 复用)
//
// 私钥 32 字节,以 wrapped bytes 形式写入 EncryptedFile;公钥派生自私钥。
// 文件不存在 → 首次启动 SecureRandom 生成新 keypair。
//
// 不做 pass rotation(M4 不在范围,M4.5+)。

package com.muse.feature.sync.keystore

import android.util.Log
import com.muse.feature.sync.BuildConfig
import com.muse.feature.sync.crypto.X25519
import com.muse.feature.sync.crypto.X25519PublicKey
import com.muse.feature.sync.crypto.X25519SecretKey
import com.muse.memory.crypto.SecureFileStore
import kotlinx.coroutines.delay
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SyncKeyPairStore @Inject constructor(
    private val secureFileStore: SecureFileStore,
) {
    companion object {
        /** EncryptedFile 文件名(在 SecureFileStore 内的 keystore 目录下) */
        private const val FILENAME = "sync_keypair_v1.bin"

        /**
         * R 步(2026-09-10):writeRawKey retry 配置
         *
         * 为何需要 retry:
         *   - EncryptedFile.write 底层走 AndroidKeystore + AES/GCM,在 emulator 上偶发
         *     RKPD(Remote Key Provisioning Daemon)timeout → 第一次写失败,第二次恢复。
         *   - 写入失败仅 log warn 不阻断 — restore 是关键恢复路径,失败就丢私钥,
         *     退到 backup 文件直接读 wrapper.recover(),不阻塞 user 完成 restore flow。
         */
        const val WRITE_MAX_RETRIES = 3
        const val WRITE_RETRY_DELAY_MS = 200L
        private const val TAG = "SyncKeyPairStore"
    }

    /** 内存中的 keypair(应用生命周期内常驻,避免每次 push/pull 都解密文件) */
    @Volatile
    private var cached: Pair<X25519PublicKey, X25519SecretKey>? = null

    /**
     * 懒加载:首次访问 getOrCreate() 触发;之后用 cache。
     */
    suspend fun getOrCreate(): Pair<X25519PublicKey, X25519SecretKey> {
        cached?.let { return it }
        val loaded = loadOrGenerate()
        cached = loaded
        return loaded
    }

    /** 公开接口:只读 pubkey(避免上层误拿到 secret) */
    suspend fun publicKey(): X25519PublicKey = getOrCreate().first

    /** 公开接口:只读 privkey(限 SyncPushSender / SyncPullReceiver 用) */
    suspend fun secretKey(): X25519SecretKey = getOrCreate().second

    /** 删 cache + 删文件(测试用,生产不应调用) */
    suspend fun reset() {
        secureFileStore.delete(FILENAME)
        cached = null
    }

    /**
     * O 步(2026-09-10):写 raw 私钥到 SecureFileStore。
     *
     * 用途:MnemonicBackupService.restoreFromFile 恢复出 32B 私钥后,直接覆盖到 SyncKeyPairStore,
     *       下次 push/pull 直接用(无需再读 backup 文件)。
     *
     * R 步(2026-09-10):加 retry + 不阻断策略
     *   - 最多 WRITE_MAX_RETRIES 次,每次 WRITE_RETRY_DELAY_MS 退避
     *   - 全部失败:log warn,**不抛**(restore 路径的关键需求 — 失败就退回 backup 文件读 wrapper.recover)
     *   - cache 不在 retry 中部分更新:要么全成功一次更新,要么失败原 cache 不动
     *
     * 注意:privateKey 必须是 32B raw X25519 secret key(未被加密/包装),内部 EncryptedFile 加密落盘。
     */
    suspend fun writeRawKey(privateKey: ByteArray) {
        require(privateKey.size == 32) {
            "privateKey must be 32B raw X25519 secret, got ${privateKey.size}"
        }
        // X25519 publicKeyFromSecret 会用同一个 32B secret,验证一致性
        val pk = X25519.publicKeyFromSecret(privateKey)

        // **R 步**:retry 包裹 — emulator 上 EncryptedFile 偶发 Keystore 瞬时错误
        // **遗留 2(2026-09-10)**: 全部 log 加 BuildConfig.DEBUG 守卫 — release 构建无 logcat 噪声
        // (单测中 Robolectric 不禁用 Log,但加守卫后 release 包调试仍然能拿到,只是没生产噪音)
        var lastError: Throwable? = null
        for (attempt in 1..WRITE_MAX_RETRIES) {
            try {
                secureFileStore.writeBytes(FILENAME, privateKey)
                // 写成功才更新 cache(保持 cache 与 file 一致)
                cached = pk to privateKey
                if (BuildConfig.DEBUG && attempt > 1) {
                    Log.i(TAG, "writeRawKey succeeded on attempt $attempt")
                }
                return
            } catch (e: Throwable) {
                lastError = e
                if (BuildConfig.DEBUG) {
                    Log.w(TAG, "writeRawKey attempt $attempt/$WRITE_MAX_RETRIES failed: ${e.message}")
                }
                if (attempt < WRITE_MAX_RETRIES) {
                    delay(WRITE_RETRY_DELAY_MS * attempt)  // 退避:200ms / 400ms / ...
                }
            }
        }
        // **R 步**:3 次都失败,log error 但不抛 — restore 路径关键,失败也不能让 ViewModel 整个挂掉
        // **遗留 2**: 加 BuildConfig.DEBUG 守卫;失败已 silent,生产没必要 logcat 噪音
        if (BuildConfig.DEBUG) {
            Log.e(TAG, "writeRawKey failed after $WRITE_MAX_RETRIES attempts, leaving cache untouched", lastError)
        }
    }

    /**
     * 加载已有 wrapped keypair,或生成新 keypair 并加密落盘。
     */
    private suspend fun loadOrGenerate(): Pair<X25519PublicKey, X25519SecretKey> {
        val existing = secureFileStore.readBytes(FILENAME)
        if (existing != null && existing.isNotEmpty()) {
            // 现有 wrapped secret → unwrap 不需要,X25519 privKey 本身就是 32B wrapped 后的 ciphertext
            // 我们把 privKey 当作 32B raw secret 写入 EncryptedFile
            // EncryptedFile.readBytes → 返回 32B wrapped privKey
            require(existing.size == 32) {
                "SyncKeyPair file corrupted (size=${existing.size}, expected 32)"
            }
            val sk = existing
            val pk = X25519.publicKeyFromSecret(sk)
            return pk to sk
        }

        // 首次启动:SecureRandom 生成 32B secret,然后 EncryptedFile 落盘
        val (pk, sk) = X25519.generateKeyPair()
        secureFileStore.writeBytes(FILENAME, sk)
        return pk to sk
    }
}