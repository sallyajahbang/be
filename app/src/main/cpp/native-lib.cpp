// Native helper untuk Cam2.
//  - writeBuffer : tulis ByteBuffer direct (JPEG dari Image) langsung ke file descriptor,
//                  tanpa menyalin ke ByteArray di heap Java (zero-copy dari sisi JVM).
//  - applyBokeh / renderLiveBokeh : lihat bokeh_core.h.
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
#include "bokeh_core.h"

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
// Bokeh (inti ada di bokeh_core.h, sudah diuji terpisah di host).
// ---------------------------------------------------------------------------------------------

// applyBokeh(bitmap: Bitmap ARGB_8888, alpha: ByteArray(w*h), rect: FloatArray(4), radius: Int): Int
//  - dipakai untuk foto diam (resolusi penuh) setelah jepretan.
extern "C" JNIEXPORT jint JNICALL
Java_com_example_cam2_NativeBridge_applyBokeh(JNIEnv *env, jobject, jobject bitmap, jbyteArray jalpha,
                                              jfloatArray jrect, jint radius) {
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return -EINVAL;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return -EINVAL;   // ARGB_8888 di Java
    const int w = static_cast<int>(info.width);
    const int h = static_cast<int>(info.height);
    if (w <= 0 || h <= 0 || env->GetArrayLength(jalpha) != w * h || env->GetArrayLength(jrect) < 4) {
        return -EINVAL;
    }

    float rect[4];
    env->GetFloatArrayRegion(jrect, 0, 4, rect);

    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return -EINVAL;
    jbyte *alpha = env->GetByteArrayElements(jalpha, nullptr);
    bokeh::applyBokeh(static_cast<uint8_t *>(pixels), info.stride, w, h,
                      reinterpret_cast<const uint8_t *>(alpha), rect, radius);
    env->ReleaseByteArrayElements(jalpha, alpha, JNI_ABORT);
    AndroidBitmap_unlockPixels(env, bitmap);
    return 0;
}

// renderLiveBokeh: YUV_420_888 (analysis stream) -> bitmap RGBA tegak + bokeh, dalam satu panggilan.
//  - dipanggil tiap frame analisis untuk preview live.
//  - bitmap harus berukuran dimensi tegak: (rot 90/270 ? srcH x srcW : srcW x srcH).
//  - alpha: ByteArray(ow*oh) pada orientasi tegak yang sama.
extern "C" JNIEXPORT jint JNICALL
Java_com_example_cam2_NativeBridge_renderLiveBokeh(JNIEnv *env, jobject, jobject bitmap,
                                                   jobject yBuf, jobject uBuf, jobject vBuf,
                                                   jint srcW, jint srcH,
                                                   jint yRowStride, jint yPixStride,
                                                   jint cRowStride, jint cPixStride,
                                                   jint rot, jbyteArray jalpha, jfloatArray jrect,
                                                   jint radius) {
    if (rot != 0 && rot != 90 && rot != 180 && rot != 270) return -EINVAL;
    if (srcW <= 0 || srcH <= 0 || yRowStride <= 0 || yPixStride <= 0 || cRowStride <= 0 || cPixStride <= 0) {
        return -EINVAL;
    }

    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return -EINVAL;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return -EINVAL;
    const bool swap = (rot == 90 || rot == 270);
    const int ow = swap ? srcH : srcW;
    const int oh = swap ? srcW : srcH;
    if (static_cast<int>(info.width) != ow || static_cast<int>(info.height) != oh) return -EINVAL;
    if (env->GetArrayLength(jalpha) != ow * oh || env->GetArrayLength(jrect) < 4) return -EINVAL;

    const auto *y = static_cast<const uint8_t *>(env->GetDirectBufferAddress(yBuf));
    const auto *u = static_cast<const uint8_t *>(env->GetDirectBufferAddress(uBuf));
    const auto *v = static_cast<const uint8_t *>(env->GetDirectBufferAddress(vBuf));
    if (y == nullptr || u == nullptr || v == nullptr) return -EINVAL;

    float rect[4];
    env->GetFloatArrayRegion(jrect, 0, 4, rect);

    bokeh::YuvView src{};
    src.y = y;  src.yCap = static_cast<size_t>(env->GetDirectBufferCapacity(yBuf));
    src.yRowStride = yRowStride;  src.yPixStride = yPixStride;
    src.u = u;  src.uCap = static_cast<size_t>(env->GetDirectBufferCapacity(uBuf));
    src.v = v;  src.vCap = static_cast<size_t>(env->GetDirectBufferCapacity(vBuf));
    src.cRowStride = cRowStride;  src.cPixStride = cPixStride;
    src.w = srcW;  src.h = srcH;

    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return -EINVAL;
    jbyte *alpha = env->GetByteArrayElements(jalpha, nullptr);
    auto *px = static_cast<uint8_t *>(pixels);

    jint rc = 0;
    if (!bokeh::yuvToRgbaUpright(src, rot, px, info.stride)) {
        rc = -EINVAL;
    } else {
        bokeh::applyBokeh(px, info.stride, ow, oh, reinterpret_cast<const uint8_t *>(alpha), rect, radius);
    }

    env->ReleaseByteArrayElements(jalpha, alpha, JNI_ABORT);
    AndroidBitmap_unlockPixels(env, bitmap);
    return rc;
}
