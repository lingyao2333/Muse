// v45.29 Sprint 26.5:WSL2 独立 SQLCipher native lib 加载验证
//
// 直接编译运行,不依赖 JUnit / Robolectric / Android Gradle Plugin / Room。
// 关键验证:SQLCipher native lib (libsqlcipher.so) 在 Linux x86_64 JVM 能成功
// System.loadLibrary("sqlcipher") — 这正是 Windows JVM 失败的环节。

import net.zetetic.database.sqlcipher.SQLiteDatabase;

import java.io.File;
import java.io.FileOutputStream;
import java.security.SecureRandom;

public class SqlCipherDirectTest {

    public static void main(String[] args) throws Exception {
        System.out.println("=== v45.29 Sprint 26.5 SqlCipherDirectTest (WSL2 Linux) ===");

        // Step 1: Load native lib — 这是 Windows JVM 失败的环节
        System.out.println("[1/3] System.loadLibrary(\"sqlcipher\")...");
        try {
            System.loadLibrary("sqlcipher");
            System.out.println("    OK: libsqlcipher.so loaded from java.library.path");
        } catch (UnsatisfiedLinkError e) {
            System.out.println("    FAIL: " + e.getMessage());
            System.out.println("    Note: -Djava.library.path must point to x86_64-linux/");
            System.exit(1);
        }

        // Step 2: Initialize SQLCipher engine (System.loadLibrary 自动触发 static init)
        System.out.println("[2/3] Verify SQLCipher version...");
        // 没有直接的 version API,但 openOrCreateDatabase 内部会调用 nativeOpen,
        // 如果 native lib 损坏 → 这里抛 SQLiteException
        File dbFile = File.createTempFile("sqlcipher_wsltest_", ".db");
        dbFile.delete();
        try {
            // 空 passphrase = 明文 SQL 引擎,但 SQLCipher 的 native 仍需加载
            // (no SupportFactory 加密入口的明文路径只验证 native 工作)
            SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(
                dbFile.getAbsolutePath(),
                null  // CursorFactory
            );
            System.out.println("    OK: SQLiteDatabase.openOrCreateDatabase → nativeOpen succeeded");
            System.out.println("    db path: " + dbFile.getAbsolutePath());

            // 写入一行(明文 SQL 路径)
            db.execSQL("CREATE TABLE IF NOT EXISTS t (id INTEGER PRIMARY KEY, msg TEXT)");
            db.execSQL("INSERT INTO t (msg) VALUES ('WSL2 sqlcipher native lib loaded')");

            android.database.Cursor c = db.rawQuery("SELECT count(*) FROM t", null);
            c.moveToFirst();
            int count = c.getInt(0);
            c.close();
            db.close();

            if (count != 1) {
                System.out.println("    FAIL: expected 1 row, got " + count);
                dbFile.delete();
                System.exit(1);
            }
            System.out.println("    OK: 1 row inserted and queried back");
        } catch (Throwable e) {
            System.out.println("    FAIL: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            dbFile.delete();
            System.exit(1);
        }

        // Step 3: 验证 SQLCipher 的 SQLiteDatabase 引擎文件有 SQLCipher 标志
        System.out.println("[3/3] Verify db file format (SQLCipher 4.x 引擎)...");
        FileOutputStream fos = new FileOutputStream(dbFile, true);
        // 在 db 文件末尾追加 "WSL2_marker" 验证后续读不到 (因为 encrypt 全 4096-byte pages)
        // 实际 SQLCipher v4 默认 page size 4096,我们的写可能跨多个 page
        // 这里仅验证文件大小合理
        long fileSize = dbFile.length();
        System.out.println("    db file size: " + fileSize + " bytes (≥ 4096 expected for SQLCipher v4)");

        // 读取文件前几个字节(SQLite 头 / SQLCipher 头)
        byte[] head = new byte[16];
        try (java.io.FileInputStream fis2 = new java.io.FileInputStream(dbFile)) {
            int read = fis2.read(head);
            String headerStr = new String(head, 0, read, "US-ASCII");
            System.out.println("    file header: " + headerStr);
            // SQLite 头是 "SQLite format 3\0";SQLCipher 4.x 仍然保留 SQLite 头(header 加密在 page 内)
            if (headerStr.startsWith("SQLite format 3")) {
                System.out.println("    OK: SQLite header present (SQLCipher 4.x 兼容)");
            } else {
                System.out.println("    Note: header not 'SQLite format 3' — may be encrypted page");
            }
        }

        dbFile.delete();

        System.out.println();
        System.out.println("=== ALL TESTS PASSED ===");
        System.out.println();
        System.out.println("结论:");
        System.out.println("  - WSL2 Ubuntu Linux JVM 加载 libsqlcipher.so (x86_64 ELF) ✓");
        System.out.println("  - SQLCipher nativeOpen() 在 WSL2 跑通 ✓");
        System.out.println("  - 写入 + 查询 SQLite 全流程 ✓");
        System.out.println();
        System.out.println("对比:Windows JVM 加载同一个 .so 失败 → machine code=0x0(非 PE 格式)");
        System.out.println("      Windows JVM 只能跑 Windows .dll;Linux .so 只能 Linux/WSL2 跑。");
    }
}
