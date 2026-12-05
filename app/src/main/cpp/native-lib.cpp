// Native helper untuk Cam2.
//  - writeBuffer : tulis ByteBuffer direct (JPEG dari Image) langsung ke file descriptor,
//                  tanpa menyalin ke ByteArray di heap Java (zero-copy dari sisi JVM).
//  - analyzeLuma : analisis bidang Y (YUV_420_888): rata-rata luma, ketajaman (gradien),
//                  clipping highlight/shadow. Jalur NEON di arm64, fallback skalar.
//  - info        : ABI, dukungan NEON, jumlah CPU.

#include <jni.h>
#include <android/log.h>
#include <unistd.h>
#include <errno.h>
#include <stdint.h>
#include <stdio.h>
#include <chrono>
#include <algorithm>
#include <vector>
#include <android/bitmap.h>

#if defined(__aarch64__)
#include <arm_neon.h>
#endif

#define LOG_TAG "Cam2Native"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)


// ---------------------------------------------------------------------------------------------
// writeBuffer(buf: ByteBuffer, size: Int, fd: Int): Int  -> jumlah byte tertulis, atau -errno
// ---------------------------------------------------------------------------------------------
extern "C" JNIEXPORT jint JNICALL
Java_com_example_cam2_NativeBridge_writeBuffer(JNIEnv *env, jobject, jobject buf, jint size, jint fd) {
    const auto *p = static_cast<const uint8_t *>(env->GetDirectBufferAddress(buf));
    if (p == nullptr) return -EINVAL;
    const jlong cap = env->GetDirectBufferCapacity(buf);
    if (size < 0 || size > cap) return -EINVAL;

    jint total = 0;
    while (total < size) {
        const ssize_t n = write(fd, p + total, static_cast<size_t>(size - total));
        if (n < 0) {
            if (errno == EINTR) continue;
            LOGE("write() gagal: errno=%d", errno);
            return -errno;
        }
        total += static_cast<jint>(n);
    }
    return total;
}

// ---------------------------------------------------------------------------------------------
// Analisis satu baris Y.
// ---------------------------------------------------------------------------------------------
struct RowStats {
    uint64_t sum = 0;   // jumlah luma
    uint64_t grad = 0;  // jumlah |p[x+1]-p[x]|
    uint32_t hi = 0;    // piksel >= 250
    uint32_t lo = 0;    // piksel <= 5
};

static inline void rowScalar(const uint8_t *row, int w, int pixelStride, int from, RowStats &s) {
    for (int x = from; x < w; ++x) {
        const int v = row[x * pixelStride];
        s.sum += v;
        s.hi += (v >= 250);
        s.lo += (v <= 5);
        if (x + 1 < w) {
            const int d = row[(x + 1) * pixelStride] - v;
            s.grad += (d < 0 ? -d : d);
        }
    }
}

#if defined(__aarch64__)
static inline void rowNeon(const uint8_t *row, int w, RowStats &s) {
    uint32x4_t vsum = vdupq_n_u32(0);
    uint32x4_t vgrad = vdupq_n_u32(0);
    uint8x16_t vhi = vdupq_n_u8(0);
    uint8x16_t vlo = vdupq_n_u8(0);
    const uint8x16_t hiThr = vdupq_n_u8(250);
    const uint8x16_t loThr = vdupq_n_u8(5);

    int x = 0;
    // butuh row[x+16] untuk tetangga -> x + 17 <= w
    for (; x + 17 <= w; x += 16) {
        const uint8x16_t a = vld1q_u8(row + x);
        const uint8x16_t b = vld1q_u8(row + x + 1);
        vsum = vpadalq_u16(vsum, vpaddlq_u8(a));
        vgrad = vpadalq_u16(vgrad, vpaddlq_u8(vabdq_u8(a, b)));
        // mask 0xFF == -1 -> dikurangkan = +1 per lane (maks 40 iterasi/baris, tidak overflow u8)
        vhi = vsubq_u8(vhi, vcgeq_u8(a, hiThr));
        vlo = vsubq_u8(vlo, vcleq_u8(a, loThr));
    }
    s.sum += vaddvq_u32(vsum);
    s.grad += vaddvq_u32(vgrad);
    s.hi += vaddlvq_u8(vhi);
    s.lo += vaddlvq_u8(vlo);
    rowScalar(row, w, 1, x, s);
}
#endif

// ---------------------------------------------------------------------------------------------
// analyzeLuma(buf, w, h, rowStride, pixelStride, out: FloatArray(5)): Int (0 = ok)
// out = [meanLuma 0..255, sharpness (mean |dx|), clipHigh %, clipLow %, waktu ms]
// Setiap baris ke-2 disampel.
// ---------------------------------------------------------------------------------------------
extern "C" JNIEXPORT jint JNICALL
Java_com_example_cam2_NativeBridge_analyzeLuma(JNIEnv *env, jobject, jobject buf, jint w, jint h,
                                               jint rowStride, jint pixelStride, jfloatArray out) {
    const auto t0 = std::chrono::steady_clock::now();

    const auto *base = static_cast<const uint8_t *>(env->GetDirectBufferAddress(buf));
    if (base == nullptr || w <= 1 || h <= 0 || rowStride <= 0 || pixelStride <= 0) return -EINVAL;
    if (env->GetArrayLength(out) < 5) return -EINVAL;
    const jlong cap = env->GetDirectBufferCapacity(buf);

    RowStats s;
    uint64_t rows = 0;
    for (int y = 0; y < h; y += 2) {
        const jlong lastByte = static_cast<jlong>(y) * rowStride + static_cast<jlong>(w - 1) * pixelStride;
        if (lastByte >= cap) break;  // proteksi bila buffer lebih pendek dari yang diklaim
        const uint8_t *row = base + static_cast<size_t>(y) * rowStride;
#if defined(__aarch64__)
        if (pixelStride == 1) {
            rowNeon(row, w, s);
        } else {
            rowScalar(row, w, pixelStride, 0, s);
        }
#else
        rowScalar(row, w, pixelStride, 0, s);
#endif
        ++rows;
    }
    if (rows == 0) return -EINVAL;

    const double n = static_cast<double>(rows) * w;
    const auto t1 = std::chrono::steady_clock::now();
    const float res[5] = {
            static_cast<float>(s.sum / n),
            static_cast<float>(s.grad / n),
            static_cast<float>(100.0 * s.hi / n),
            static_cast<float>(100.0 * s.lo / n),
            static_cast<float>(std::chrono::duration<double, std::milli>(t1 - t0).count()),
    };
    env->SetFloatArrayRegion(out, 0, 5, res);
    return 0;
}

// ---------------------------------------------------------------------------------------------
// info(): String
// ---------------------------------------------------------------------------------------------
extern "C" JNIEXPORT jstring JNICALL
Java_com_example_cam2_NativeBridge_info(JNIEnv *env, jobject) {
#if defined(__aarch64__)
    const char *abi = "arm64-v8a";
    const int neon = 1;
#elif defined(__x86_64__)
    const char *abi = "x86_64";
    const int neon = 0;
#else
    const char *abi = "other";
    const int neon = 0;
#endif
    char tmp[96];
    snprintf(tmp, sizeof(tmp), "%s neon=%d cpus=%ld", abi, neon, sysconf(_SC_NPROCESSORS_ONLN));
    return env->NewStringUTF(tmp);
}

// ---------------------------------------------------------------------------------------------
// Bokeh: blur latar pada bitmap ARGB_8888 (in-place).
//  1. Turunkan ke 1/4 resolusi (rata-rata blok).
//  2. 3x box blur separable dengan running sum (pendekatan Gaussian, cepat).
//  3. Upsample bilinear dan komposit: piksel dengan mask != 0 (objek) dibiarkan tajam.
// ---------------------------------------------------------------------------------------------
namespace {

// Blur horizontal, running sum per kanal, tepi di-clamp.
void boxBlurH(const int32_t *in, int32_t *out, int w, int h, int r) {
    const int d = 2 * r + 1;
    for (int y = 0; y < h; ++y) {
        const int32_t *row = in + static_cast<size_t>(y) * w * 4;
        int32_t *orow = out + static_cast<size_t>(y) * w * 4;
        int32_t s[4] = {0, 0, 0, 0};
        for (int k = -r; k <= r; ++k) {
            const int x = std::clamp(k, 0, w - 1);
            for (int c = 0; c < 4; ++c) s[c] += row[x * 4 + c];
        }
        for (int x = 0; x < w; ++x) {
            for (int c = 0; c < 4; ++c) orow[x * 4 + c] = s[c] / d;
            const int add = std::min(x + r + 1, w - 1);
            const int rem = std::max(x - r, 0);
            for (int c = 0; c < 4; ++c) s[c] += row[add * 4 + c] - row[rem * 4 + c];
        }
    }
}

// Blur vertikal, running sum per kolom.
void boxBlurV(const int32_t *in, int32_t *out, int w, int h, int r) {
    const int d = 2 * r + 1;
    for (int x = 0; x < w; ++x) {
        int32_t s[4] = {0, 0, 0, 0};
        for (int k = -r; k <= r; ++k) {
            const int y = std::clamp(k, 0, h - 1);
            for (int c = 0; c < 4; ++c) s[c] += in[(static_cast<size_t>(y) * w + x) * 4 + c];
        }
        for (int y = 0; y < h; ++y) {
            for (int c = 0; c < 4; ++c) out[(static_cast<size_t>(y) * w + x) * 4 + c] = s[c] / d;
            const int add = std::min(y + r + 1, h - 1);
            const int rem = std::max(y - r, 0);
            for (int c = 0; c < 4; ++c) {
                s[c] += in[(static_cast<size_t>(add) * w + x) * 4 + c]
                        - in[(static_cast<size_t>(rem) * w + x) * 4 + c];
            }
        }
    }
}

}  // namespace

extern "C" JNIEXPORT jint JNICALL
Java_com_example_cam2_NativeBridge_applyBokeh(JNIEnv *env, jobject, jobject bitmap, jbyteArray jmask, jint radius) {
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return -EINVAL;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return -EINVAL;   // ARGB_8888 di Java
    const int w = static_cast<int>(info.width);
    const int h = static_cast<int>(info.height);
    if (w <= 0 || h <= 0 || env->GetArrayLength(jmask) != w * h) return -EINVAL;

    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return -EINVAL;
    jbyte *mask = env->GetByteArrayElements(jmask, nullptr);
    uint8_t *px = static_cast<uint8_t *>(pixels);
    const size_t stride = info.stride;

    constexpr int D = 4;
    const int sw = (w + D - 1) / D;
    const int sh = (h + D - 1) / D;
    std::vector<int32_t> a(static_cast<size_t>(sw) * sh * 4);
    std::vector<int32_t> b(static_cast<size_t>(sw) * sh * 4);

    // 1) downsample: rata-rata blok D x D
    for (int sy = 0; sy < sh; ++sy) {
        for (int sx = 0; sx < sw; ++sx) {
            int32_t acc[4] = {0, 0, 0, 0};
            int n = 0;
            const int yEnd = std::min(sy * D + D, h);
            const int xEnd = std::min(sx * D + D, w);
            for (int y = sy * D; y < yEnd; ++y) {
                const uint8_t *row = px + static_cast<size_t>(y) * stride;
                for (int x = sx * D; x < xEnd; ++x, ++n) {
                    for (int c = 0; c < 4; ++c) acc[c] += row[x * 4 + c];
                }
            }
            for (int c = 0; c < 4; ++c) a[(static_cast<size_t>(sy) * sw + sx) * 4 + c] = acc[c] / n;
        }
    }

    // 2) blur: 3 pass box (mendekati Gaussian), radius di resolusi turun
    const int r = std::max(1, static_cast<int>(radius) / D);
    for (int it = 0; it < 3; ++it) {
        boxBlurH(a.data(), b.data(), sw, sh, r);
        boxBlurV(b.data(), a.data(), sw, sh, r);
    }

    // 3) upsample bilinear + komposit dengan mask
    for (int y = 0; y < h; ++y) {
        uint8_t *row = px + static_cast<size_t>(y) * stride;
        const float fy = std::clamp((y + 0.5f) / D - 0.5f, 0.0f, static_cast<float>(sh - 1));
        const int y0 = static_cast<int>(fy);
        const int y1 = std::min(y0 + 1, sh - 1);
        const float ty = fy - y0;
        for (int x = 0; x < w; ++x) {
            if (mask[static_cast<size_t>(y) * w + x] != 0) continue;   // objek: biarkan tajam
            const float fx = std::clamp((x + 0.5f) / D - 0.5f, 0.0f, static_cast<float>(sw - 1));
            const int x0 = static_cast<int>(fx);
            const int x1 = std::min(x0 + 1, sw - 1);
            const float tx = fx - x0;
            const int32_t *p00 = &a[(static_cast<size_t>(y0) * sw + x0) * 4];
            const int32_t *p01 = &a[(static_cast<size_t>(y0) * sw + x1) * 4];
            const int32_t *p10 = &a[(static_cast<size_t>(y1) * sw + x0) * 4];
            const int32_t *p11 = &a[(static_cast<size_t>(y1) * sw + x1) * 4];
            for (int c = 0; c < 4; ++c) {
                const float top = p00[c] + (p01[c] - p00[c]) * tx;
                const float bot = p10[c] + (p11[c] - p10[c]) * tx;
                row[x * 4 + c] = static_cast<uint8_t>(top + (bot - top) * ty + 0.5f);
            }
        }
    }

    env->ReleaseByteArrayElements(jmask, mask, JNI_ABORT);
    AndroidBitmap_unlockPixels(env, bitmap);
    return 0;
}
