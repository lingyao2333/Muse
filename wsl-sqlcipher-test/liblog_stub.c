// Stub for liblog (Android logging library) on Linux/WSL2
// Provides __android_log_print symbol that libsqlcipher.so expects
#include <stdarg.h>
#include <stdio.h>

int __android_log_print(int prio, const char* tag, const char* fmt, ...) {
    // Stub: just write to stderr for visibility
    va_list args;
    va_start(args, fmt);
    fprintf(stderr, "[liblog-stub][%d][%s] ", prio, tag ? tag : "?");
    vfprintf(stderr, fmt, args);
    fprintf(stderr, "\n");
    va_end(args);
    return 0;
}
