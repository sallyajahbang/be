// Analisis luma ringan (histogram, clipping, ketajaman) untuk overlay.
// Berjalan di frame kecil (<= ~800px) jadi hampir tanpa beban.
#include <jni.h>
#include <cstdint>
#include <cstdlib>

extern "C" JNIEXPORT void JNICALL
Java_com_sally_logcam_camera_NativeAnalyzer_analyze(JNIEnv* env, jobject /*thiz*/,
                                                    jobject buf, jint w, jint h,
                                                    jint rowStride, jint pixStride,
                                                    jintArray histOut, jfloatArray statsOut) {
    const auto* y = static_cast<const uint8_t*>(env->GetDirectBufferAddress(buf));
    if (!y || w < 3 || h < 3) return;

    uint32_t hist[256] = {0};
    uint64_t sum = 0, lap = 0;
    uint32_t hi = 0, lo = 0;

    for (int j = 0; j < h; ++j) {
        const uint8_t* row = y + static_cast<size_t>(j) * rowStride;
        for (int i = 0; i < w; ++i) {
            const uint8_t v = row[i * pixStride];
            hist[v]++;
            sum += v;
            if (v >= 250) hi++;
            if (v <= 5) lo++;
        }
    }

    for (int j = 1; j < h - 1; ++j) {
        const uint8_t* r0 = y + static_cast<size_t>(j - 1) * rowStride;
        const uint8_t* r1 = y + static_cast<size_t>(j) * rowStride;
        const uint8_t* r2 = y + static_cast<size_t>(j + 1) * rowStride;
        for (int i = 1; i < w - 1; ++i) {
            const int c = r1[i * pixStride];
            const int l = 4 * c - r0[i * pixStride] - r2[i * pixStride]
                          - r1[(i - 1) * pixStride] - r1[(i + 1) * pixStride];
            lap += static_cast<uint64_t>(std::abs(l));
        }
    }

    const double total = static_cast<double>(w) * h;
    jint hb[256];
    for (int i = 0; i < 256; ++i) hb[i] = static_cast<jint>(hist[i]);
    env->SetIntArrayRegion(histOut, 0, 256, hb);

    jfloat st[4];
    st[0] = static_cast<jfloat>(100.0 * hi / total);
    st[1] = static_cast<jfloat>(100.0 * lo / total);
    st[2] = static_cast<jfloat>(static_cast<double>(lap) / ((w - 2.0) * (h - 2.0)));
    st[3] = static_cast<jfloat>(static_cast<double>(sum) / total);
    env->SetFloatArrayRegion(statsOut, 0, 4, st);
}
