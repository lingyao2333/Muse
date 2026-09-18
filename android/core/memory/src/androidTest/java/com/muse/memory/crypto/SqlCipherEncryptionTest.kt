// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// SqlCipherEncryptionTest — emulator 真 SQLCipher 加密验证
//
// v45.30 Sprint 27+:从 src/test/ 移到 src/androidTest/。
//
// 关键修复(从 src/test/ @Ignore 失败 4 次后):
// - Windows JVM 加载 libsqlcipher.so → machine code=0x0(非 PE 格式)
// - WSL2 Ubuntu JVM 加载 → glibc version conflict(Bionic 编译的 .so)
// - Gitea Linux CI runner → 同 WSL2 失败
// - 唯一能跑的环境:emulator x86_64(用 Bionic libc,直接兼容 Android NDK .so)
//
// 这与 Sprint 26.5 RealJnaLoadTest.kt(鸿元 SDK 真 JNA 7/7)同路径:
// - AndroidJUnitRunner + emulator x86_64 + 真 .so + Bionic libc
// - 不需要 Robolectric(其 JVM 也是 glibc)
//
// 测试目的(对照 handoff §5.4 硬性验收第 8 项):
//   grep -ciE 'select|insert|user|persona' muse.db 前 2KB → 必须为 0
//
// 这是 Keystore 替代路径:emulator 测试覆盖 SQLCipher 加密部分,
// 真机覆盖 Keystore 部分(Muse M3 拆分,详见 AGENTS.md)。

package com.muse.memory.crypto

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.muse.memory.db.MuseDatabase
import com.muse.memory.db.entity.PersonaEntity
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.SecureRandom

/**
 * v45.30 Sprint 27+:emulator 真 SQLCipher native lib 加载 + 加密验证
 *
 * 测试逻辑:
 * 1. System.loadLibrary("sqlcipher") 自动触发(类初始化)
 * 2. SupportOpenHelperFactory(passphrase) 启用加密
 * 3. Room 写入一行明文 persona
 * 4. 关闭 db
 * 5. 直接 hex dump 文件,验证敏感字段不在明文中
 * 6. 重开 db 用相同 passphrase,验证能读到 1 行
 * 7. 验证 sqlcipher vs plain sqlite 文件字节级不同
 */
@RunWith(AndroidJUnit4::class)
class SqlCipherEncryptionTest {

    companion object {
        /**
         * 显式加载 SQLCipher native lib。
         *
         * 原因:sqlcipher-android 4.6.1 的 SQLiteConnection 类虽然有 native methods,
         * 但静态初始化块不会自动 System.loadLibrary("sqlcipher")。
         * 直接调 nativeOpen() 时报 "UnsatisfiedLinkError"。
         *
         * 修复:在测试类加载时显式加载。Android 系统会从 /data/app/<pkg>/lib/<abi>/
         * 找 .so(emulator x86_64 用 Bionic 直接兼容,不需要额外配置)。
         */
        init {
            try {
                System.loadLibrary("sqlcipher")
            } catch (e: UnsatisfiedLinkError) {
                throw IllegalStateException(
                    "libsqlcipher.so not found in app's nativeLibs/x86_64/. " +
                        "Check sqlcipher-android 4.6.1 dependency in core/memory/build.gradle.kts",
                    e,
                )
            }
        }
    }

    private lateinit var context: Context
    private lateinit var dbFile: File
    private lateinit var passphrase: ByteArray

    @Before
    fun setUp() {
        // ApplicationProvider.getApplicationContext() 在 emulator 上返回 emulator 的 context,
        // emulator x86_64 用 Bionic libc 加载 sqlcipher-android AAR 内的
        // jni/x86_64/libsqlcipher.so (4.6.1) 一次成功。
        context = ApplicationProvider.getApplicationContext()
        passphrase = ByteArray(32).also { SecureRandom().nextBytes(it) }
        dbFile = File(context.getDatabasePath("muse.db").parent!!, "muse.db")
        if (dbFile.exists()) dbFile.delete()
    }

    @After
    fun tearDown() {
        if (dbFile.exists()) dbFile.delete()
    }

    /**
     * 验证 1:SQLCipher 加密 db 文件 → 字节级"非明文"
     *
     * 写入一行明文 persona,关闭 db,直接 hex dump 文件
     * 任何敏感字段都不应该是明文。
     */
    @Test
    fun sqlcipher_produces_encrypted_db_file() = runBlocking {
        val now = System.currentTimeMillis()
        val db = Room.databaseBuilder(
            context,
            MuseDatabase::class.java,
            dbFile.absolutePath,
        )
            .openHelperFactory(SupportOpenHelperFactory(passphrase))
            .build()
        db.personaDao().upsert(
            PersonaEntity(
                id = "alice",
                type = "MASTER",
                name = "Alice Wonderland",
                createdAt = now,
                updatedAt = now,
            ),
        )
        db.close()

        assertTrue("db file should exist after insert", dbFile.exists())
        assertTrue("db file should be non-empty", dbFile.length() > 0)

        val bytes = dbFile.readBytes()
        val text = String(bytes, Charsets.ISO_8859_1)

        assertFalse(
            "persona id 'alice' should NOT appear in plaintext",
            text.contains("alice"),
        )
        assertFalse(
            "persona name 'Alice Wonderland' should NOT appear in plaintext",
            text.contains("Alice Wonderland"),
        )
        assertFalse(
            "persona type 'MASTER' should NOT appear in plaintext",
            text.contains("MASTER"),
        )
    }

    /**
     * 验证 2:sqlcipher db ≠ 普通 sqlite(字节级 diff)
     *
     * 同 schema + 同数据,各创建一次。
     * 文件字节级应该不同 — 证明 sqlcipher 真的改了文件格式。
     */
    @Test
    fun sqlcipher_db_is_not_byte_identical_to_plain_sqlite(): Unit = runBlocking {
        // sqlcipher 版本
        val sqlcipherFile = File(context.getDatabasePath("cipher.db").parent!!, "cipher.db")
        if (sqlcipherFile.exists()) sqlcipherFile.delete()
        val now = System.currentTimeMillis()
        val sqlcipherDb = Room.databaseBuilder(
            context, MuseDatabase::class.java, sqlcipherFile.absolutePath,
        ).openHelperFactory(SupportOpenHelperFactory(passphrase)).build()
        sqlcipherDb.personaDao().upsert(
            PersonaEntity(
                id = "bob", type = "WORK", name = "Bob Test",
                createdAt = now, updatedAt = now,
            ),
        )
        sqlcipherDb.close()

        // 普通 sqlite 版本(无 SupportOpenHelperFactory)
        val plainFile = File(context.getDatabasePath("plain.db").parent!!, "plain.db")
        if (plainFile.exists()) plainFile.delete()
        val plainDb = Room.databaseBuilder(
            context, MuseDatabase::class.java, plainFile.absolutePath,
        ).build()
        plainDb.personaDao().upsert(
            PersonaEntity(
                id = "bob", type = "WORK", name = "Bob Test",
                createdAt = now, updatedAt = now,
            ),
        )
        plainDb.close()

        val cipherBytes = sqlcipherFile.readBytes()
        val plainBytes = plainFile.readBytes()

        assertNotNull("sqlcipher db must exist", cipherBytes)
        assertNotNull("plain sqlite db must exist", plainBytes)

        // 文件大小应该明显不同(SQLCipher 加 header + 加密 padding)
        // 或者字节内容必须不同(就算 size 相同,加密结果也会改 page 内容)
        assertFalse(
            "sqlcipher and plain sqlite db should NOT be byte-identical",
            cipherBytes.contentEquals(plainBytes),
        )

        // 清理
        sqlcipherFile.delete()
        plainFile.delete()
    }

    /**
     * 验证 3:用相同 passphrase 重开 db 能读到数据(往返一致性)
     *
     * 这验证 SQLCipher 加密/解密是双向的 — 否则数据存了取不出来。
     */
    @Test
    fun sqlcipher_roundtrip_same_passphrase_reads_back() = runBlocking {
        val now = System.currentTimeMillis()
        val db1 = Room.databaseBuilder(
            context, MuseDatabase::class.java, dbFile.absolutePath,
        ).openHelperFactory(SupportOpenHelperFactory(passphrase)).build()
        db1.personaDao().upsert(
            PersonaEntity(
                id = "charlie", type = "PRIVATE", name = "Charlie Secret",
                createdAt = now, updatedAt = now,
            ),
        )
        db1.close()

        // 用相同 passphrase 重开
        val db2 = Room.databaseBuilder(
            context, MuseDatabase::class.java, dbFile.absolutePath,
        ).openHelperFactory(SupportOpenHelperFactory(passphrase)).build()
        val retrieved = db2.personaDao().getById("charlie")
        db2.close()

        assertNotNull("should retrieve the persona by id", retrieved)
        assertEquals("id preserved", "charlie", retrieved!!.id)
        assertEquals("type preserved", "PRIVATE", retrieved.type)
        assertEquals("name preserved", "Charlie Secret", retrieved.name)
    }
}
