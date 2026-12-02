// Desktop stand-in for the NDK's <android/log.h>: boar_jni.cpp logs through __android_log_print, which on the
// desktop goes to stderr (debug lines only when BOAR_DESKTOP_VERBOSE is set). Used by the host build only.
#pragma once
#include <cstdarg>
#include <cstdio>
#include <cstdlib>

enum { ANDROID_LOG_DEBUG = 3, ANDROID_LOG_INFO = 4, ANDROID_LOG_WARN = 5, ANDROID_LOG_ERROR = 6 };

static inline int __android_log_print(int prio, const char * tag, const char * fmt, ...) {
    static const bool verbose = std::getenv("BOAR_DESKTOP_VERBOSE") != nullptr;
    if (prio < ANDROID_LOG_INFO && !verbose) return 0;
    std::fprintf(stderr, "[%s] ", tag);
    va_list ap;
    va_start(ap, fmt);
    int n = std::vfprintf(stderr, fmt, ap);
    va_end(ap);
    std::fputc('\n', stderr);
    return n;
}
