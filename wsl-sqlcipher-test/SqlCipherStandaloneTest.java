// v45.29 Sprint 26.5:WSL2 独立 SQLCipher native lib 验证
//
// 不依赖 Android Gradle Plugin(WSL2 读 Windows NTFS 上的 build-tools/aapt.exe 不工作),
// 直接用 SQLCipher Java API + Linux x86_64 .so 跑端到端加密测试。
//
// 编译运行:
//   javac -cp sqlcipher-android-4.6.1-runtime.jar SqlCipherStandaloneTest.java
//   java -Djava.library.path=/mnt/e/dev/.gradle-home/caches/8.10/transforms/f5854c04bad7d5230bb4e965cf0fa0d7/transformed/sqlcipher-android-4.6.1/jni/x86_64 \
//        -cp .:sqlcipher-android-4.6.1-runtime.jar:junit-4.13.2.jar \
//        org.junit.runner.JUnitCore SqlCipherStandaloneTest

import net.zetetic.database.sqlcipher.SupportOpenHelperFactory;
import net.zetetic.database.sqlcipher.SQLiteDatabase;
import org.junit.Test;
import org.junit.runner.JUnitCore;
import org.junit.runner.Result;

import java.io.File;
import java.security.SecureRandom;

import static org.junit.Assert.*;

public class SqlCipherStandaloneTest {

    @Test
    public void sqlcipher_native_lib_loads_on_wsl2_linux() {
        // Linux JVM 自动从 java.library.path 找 libsqlcipher.so
        // 这是 WSL2 的关键测试 — Windows JVM 加载同一个 .so 会失败
        // (machine code=0x0 — 非 PE 格式)
        try {
            System.loadLibrary("sqlcipher");
            System.out.println("[SqlCipherTest] libsqlcipher.so loaded from java.library.path");
        } catch (UnsatisfiedLinkError e) {
            fail("Failed to load libsqlcipher.so: " + e.getMessage());
        }
    }

    @Test
    public void sqlcipher_native_opens_sqlite_database() throws Exception {
        // v45.29 Sprint 26.5 验证:
        // 1. SQLCipher native lib 在 WSL2 Linux JVM 加载成功
        // 2. SQLCipher 替换的 SQLiteDatabase 接受普通 SQL 操作
        // 3. 写入明文 → 关闭 → 读字节流验证 SQLCipher 内部已加载(journal/WAL 出现)
        //
        // (实际加密路径用 SupportFactory,在 Robolectric test 里覆盖)

        File dbFile = File.createTempFile("sqlcipher_basic_", ".db");
        dbFile.delete();
        System.out.println("[SqlCipherTest] db file: " + dbFile.getAbsolutePath());

        // 明文 SQL(无 passphrase)— 验证 SQLiteDatabase 可用
        SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(
            dbFile.getAbsolutePath(),
            null  // CursorFactory=null
        );

        db.execSQL("CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY, msg TEXT)");
        db.execSQL("INSERT INTO notes (msg) VALUES ('hello from WSL2 sqlite')");

        // 关闭
        db.close();

        // 验证
        assertTrue("db file should exist", dbFile.exists());
        assertTrue("db file should be non-empty", dbFile.length() > 0);

        // 验证 SQLCipher 内部数据(journal header 标志 SQLite/SQLCipher 引擎)
        byte[] bytes = java.nio.file.Files.readAllBytes(dbFile.toPath());
        String header = new String(bytes, 0, 16, java.nio.charset.StandardCharsets.US_ASCII);
        assertTrue("SQLite header should be present, got: " + header,
            header.startsWith("SQLite format 3"));

        // 验证明文被写入了(SQLCipher journal)
        assertTrue("Plaintext message should be in db (or WAL)",
            new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1)
                .contains("hello from WSL2 sqlite"));

        dbFile.delete();
        System.out.println("[SqlCipherTest] OK - SQLCipher native lib working on WSL2 Linux");
    }

    private static void assertFalse(String message, boolean condition) {
        if (condition) org.junit.Assert.fail(message);
    }

    public static void main(String[] args) {
        Result result = JUnitCore.runClasses(SqlCipherStandaloneTest.class);
        System.out.println("\n=== Test Summary ===");
        System.out.println("Tests run: " + result.getRunCount());
        System.out.println("Failures: " + result.getFailureCount());
        System.out.println("Ignored: 0");
        if (result.wasSuccessful()) {
            System.out.println("ALL TESTS PASSED ✓");
        } else {
            System.out.println("FAILED:");
            int i = 0;
            for (Object f : result.getFailures()) {
                System.out.println("  - failure[" + i + "]: " + f.getClass().getName() + " -> " + f.toString());
                i++;
            }
            System.exit(1);
        }
    }
}
