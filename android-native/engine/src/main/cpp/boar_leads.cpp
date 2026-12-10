// int8 dot products for the lead scan (team.sopa.boar.engine.rag.LeadScan, BOAR-159): the question rounded to int8
// against every lead vector of a pack (about a million rows of 384 for the Encyclopedia packs). On arm64, NEON, with the
// dot-product instructions (sdot) when the CPU has them; elsewhere a plain loop the compiler vectorizes.
#include <jni.h>
#include <cstdint>
#include <thread>
#include <vector>

#if defined(__aarch64__)
#include <arm_neon.h>
#include <sys/auxv.h>
#ifndef HWCAP_ASIMDDP
#define HWCAP_ASIMDDP (1 << 20)
#endif
#endif

namespace {

void dots_plain(const int8_t * rows, int first, int count, int dims, const int8_t * q, int32_t * out) {
    for (int r = first; r < first + count; r++) {
        const int8_t * v = rows + (size_t) r * dims;
        int32_t s = 0;
        for (int d = 0; d < dims; d++) s += (int32_t) q[d] * v[d];
        out[r] = s;
    }
}

#if defined(__aarch64__)
void dots_neon(const int8_t * rows, int first, int count, int dims, const int8_t * q, int32_t * out) {
    const int body = dims & ~15;
    for (int r = first; r < first + count; r++) {
        const int8_t * v = rows + (size_t) r * dims;
        int32x4_t acc = vdupq_n_s32(0);
        for (int d = 0; d < body; d += 16) {
            int8x16_t a = vld1q_s8(q + d), b = vld1q_s8(v + d);
            acc = vpadalq_s16(acc, vmull_s8(vget_low_s8(a), vget_low_s8(b)));
            acc = vpadalq_s16(acc, vmull_high_s8(a, b));
        }
        int32_t s = vaddvq_s32(acc);
        for (int d = body; d < dims; d++) s += (int32_t) q[d] * v[d];
        out[r] = s;
    }
}

__attribute__((target("dotprod")))
void dots_sdot(const int8_t * rows, int first, int count, int dims, const int8_t * q, int32_t * out) {
    const int body = dims & ~15;
    for (int r = first; r < first + count; r++) {
        const int8_t * v = rows + (size_t) r * dims;
        int32x4_t acc = vdupq_n_s32(0);
        for (int d = 0; d < body; d += 16) acc = vdotq_s32(acc, vld1q_s8(q + d), vld1q_s8(v + d));
        int32_t s = vaddvq_s32(acc);
        for (int d = body; d < dims; d++) s += (int32_t) q[d] * v[d];
        out[r] = s;
    }
}
#endif

using Kernel = void (*)(const int8_t *, int, int, int, const int8_t *, int32_t *);

Kernel kernel() {
#if defined(__aarch64__)
    static const Kernel k = (getauxval(AT_HWCAP) & HWCAP_ASIMDDP) ? dots_sdot : dots_neon;
    return k;
#else
    return dots_plain;
#endif
}

/** Rows split over up to 4 threads (a big pack: one thread per performance core); small ones on this thread. */
void dots(const int8_t * rows, int n, int dims, const int8_t * q, int32_t * out) {
    Kernel k = kernel();
    const int threads = n >= 65536 ? 4 : 1;
    if (threads == 1) { k(rows, 0, n, dims, q, out); return; }
    std::vector<std::thread> pool;
    const int per = (n + threads - 1) / threads;
    for (int t = 1; t < threads; t++) {
        int first = t * per, count = first >= n ? 0 : (first + per > n ? n - first : per);
        if (count <= 0) continue;
        // A thread that can't start (low resources): its rows run here, so no exception crosses JNI.
        try { pool.emplace_back(k, rows, first, count, dims, q, out); }
        catch (...) { k(rows, first, count, dims, q, out); }
    }
    k(rows, 0, per < n ? per : n, dims, q, out);
    for (auto & th : pool) th.join();
}

}  // namespace

extern "C" JNIEXPORT jboolean JNICALL Java_team_sopa_boar_engine_db_SqliteNative_leadDots(
        JNIEnv * env, jobject, jobject mapped, jbyteArray array, jint n, jint dims, jbyteArray jq, jintArray jout) {
    if (n <= 0 || dims <= 0 || !jq || !jout) return JNI_FALSE;
    if (env->GetArrayLength(jq) < dims || env->GetArrayLength(jout) < n) return JNI_FALSE;
    std::vector<int8_t> q;
    try { q.resize((size_t) dims); } catch (...) { return JNI_FALSE; }
    env->GetByteArrayRegion(jq, 0, dims, reinterpret_cast<jbyte *>(q.data()));
    const int8_t * rows = nullptr;
    void * critical = nullptr;
    if (mapped) {
        rows = static_cast<const int8_t *>(env->GetDirectBufferAddress(mapped));
        if (!rows || env->GetDirectBufferCapacity(mapped) < (jlong) n * dims) return JNI_FALSE;
    } else if (array) {
        if ((jlong) env->GetArrayLength(array) < (jlong) n * dims) return JNI_FALSE;
        critical = env->GetPrimitiveArrayCritical(array, nullptr);
        if (!critical) return JNI_FALSE;
        rows = static_cast<const int8_t *>(critical);
    } else {
        return JNI_FALSE;
    }
    // No C++ exception may cross JNI: out of memory here gives false, and the caller scans in Kotlin instead.
    bool ok = true;
    std::vector<int32_t> out;
    try {
        out.resize((size_t) n);
        dots(rows, n, dims, q.data(), out.data());
    } catch (...) {
        ok = false;
    }
    if (critical) env->ReleasePrimitiveArrayCritical(array, critical, JNI_ABORT);
    if (!ok) return JNI_FALSE;
    env->SetIntArrayRegion(jout, 0, n, out.data());
    return JNI_TRUE;
}
